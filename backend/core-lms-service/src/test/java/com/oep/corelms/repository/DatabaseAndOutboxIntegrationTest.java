package com.oep.corelms.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.dto.enrollment.EnrollmentResponse;
import com.oep.corelms.service.EnrollmentService;
import com.oep.corelms.service.NotificationPublisher;
import com.oep.corelms.service.NotificationService;
import com.oep.coremodel.entity.ai.AiDocumentChunk;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseInstructorId;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.notification.Notification;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseInstructorRole;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.CourseVisibility;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.enums.OutboxStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "oep.datasource.routing-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:oeptest;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;INIT=CREATE DOMAIN IF NOT EXISTS jsonb AS VARCHAR(10000)",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
@Import({
        LessonContentReferenceRepository.class,
        EnrollmentService.class,
        NotificationPublisher.class,
        NotificationService.class,
        DatabaseAndOutboxIntegrationTest.JacksonTestConfig.class
})
class DatabaseAndOutboxIntegrationTest {

    static class JacksonTestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }

    @Autowired private EntityManager em;
    @Autowired private UserRepository userRepository;
    @Autowired private CourseRepository courseRepository;
    @Autowired private CourseInstructorRepository courseInstructorRepository;
    @Autowired private CourseModuleRepository moduleRepository;
    @Autowired private LessonRepository lessonRepository;
    @Autowired private LessonContentRepository contentRepository;
    @Autowired private LessonContentReferenceRepository contentReferenceRepository;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private NotificationRepository notificationRepository;

    @Autowired private EnrollmentService enrollmentService;
    @Autowired private NotificationPublisher notificationPublisher;
    @Autowired private NotificationService notificationService;

    private User persistUser(String email, UserRole role) {
        User u = new User();
        u.setEmail(email);
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    @Test
    void lessonContentReferenceRepository_detectsRealDatabaseReferences() {
        User instructor = persistUser("inst-db@vnu.edu.vn", UserRole.INSTRUCTOR);

        Course course = new Course();
        course.setTitle("DB Integration Course");
        course.setVisibility(CourseVisibility.PUBLIC);
        course.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        course.setLearningMode(LearningMode.FREE_NAVIGATION);
        course.setCreatedBy(instructor);
        course = courseRepository.saveAndFlush(course);

        CourseModule module = new CourseModule();
        module.setCourse(course);
        module.setTitle("Module 1");
        module.setPosition(0);
        module.setDefaultModule(true);
        module = moduleRepository.saveAndFlush(module);

        Lesson lesson = new Lesson();
        lesson.setModule(module);
        lesson.setTitle("Lesson 1");
        lesson.setPosition(0);
        lesson.setRequired(true);
        lesson = lessonRepository.saveAndFlush(lesson);

        LessonContent content = new LessonContent();
        content.setLesson(lesson);
        content.setContentType(ContentType.TEXT);
        content.setTitle("Intro Text");
        content.setTextContent("Hello JPA");
        content.setUploadStatus(UploadStatus.AVAILABLE);
        content.setPosition(0);
        content.setCreatedBy(instructor);
        content.setUpdatedBy(instructor);
        content = contentRepository.saveAndFlush(content);

        assertThat(contentReferenceRepository.isReferenced(content.getId())).isFalse();

        AiDocumentChunk chunk = new AiDocumentChunk();
        chunk.setCourse(course);
        chunk.setLesson(lesson);
        chunk.setContent(content);
        chunk.setChunkIndex(0);
        chunk.setChunkText("Hello JPA");
        chunk.setTokenCount(2);
        em.persist(chunk);
        em.flush();

        assertThat(contentReferenceRepository.isReferenced(content.getId())).isTrue();
    }

    @Test
    void enrollmentAndOutboxNotificationFlow_executesAgainstInMemoryDatabase() {
        User owner = persistUser("owner-db@vnu.edu.vn", UserRole.INSTRUCTOR);
        User student1 = persistUser("s1-db@vnu.edu.vn", UserRole.STUDENT);
        User student2 = persistUser("s2-db@vnu.edu.vn", UserRole.STUDENT);

        Course course = new Course();
        course.setTitle("Limited Seat Course");
        course.setCapacity(1);
        course.setVisibility(CourseVisibility.PUBLIC);
        course.setLifecycleStatus(CourseLifecycleStatus.PUBLISHED);
        course.setLearningMode(LearningMode.FREE_NAVIGATION);
        course.setCreatedBy(owner);
        course = courseRepository.saveAndFlush(course);

        CourseInstructor ci = new CourseInstructor();
        ci.setId(new CourseInstructorId(course.getId(), owner.getId()));
        ci.setCourse(course);
        ci.setInstructor(owner);
        ci.setCourseRole(CourseInstructorRole.OWNER);
        ci.setAddedBy(owner);
        courseInstructorRepository.saveAndFlush(ci);

        // Student 1 enrolls -> seat 1/1 taken
        EnrollmentResponse e1 = enrollmentService.enroll(course.getId(), student1.getId());
        assertThat(e1.status()).isEqualTo(EnrollmentStatus.ACTIVE);

        // Student 2 blocked by COURSE_FULL
        final Course savedCourse = course;
        assertThatThrownBy(() -> enrollmentService.enroll(savedCourse.getId(), student2.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.COURSE_FULL);

        // Student 1 withdraws -> seat freed -> Student 1 re-enrolls -> Owner removes -> Re-enroll blocked
        enrollmentService.withdraw(e1.id(), student1.getId());
        EnrollmentResponse reactivated = enrollmentService.enroll(course.getId(), student1.getId());
        assertThat(reactivated.id()).isEqualTo(e1.id());
        assertThat(reactivated.status()).isEqualTo(EnrollmentStatus.ACTIVE);

        enrollmentService.remove(e1.id(), owner.getId());
        assertThatThrownBy(() -> enrollmentService.enroll(savedCourse.getId(), student1.getId()))
                .isInstanceOf(BusinessException.class);

        // Transactional Outbox + Notification persistence & read receipts
        notificationPublisher.publishNotificationEvent(
                "COURSE_PUBLISHED", "COURSE", course.getId(), student1.getId(),
                "Course Live", "Welcome!", "/courses/" + course.getId(), null);

        List<OutboxEvent> outbox = outboxEventRepository.findAll();
        assertThat(outbox).hasSize(1);
        assertThat(outbox.get(0).getStatus()).isEqualTo(OutboxStatus.PENDING);

        Notification n = new Notification();
        n.setUser(student1);
        n.setEventType("COURSE_PUBLISHED");
        n.setTitle("Course Live");
        n.setMessage("Welcome!");
        n.setDedupeKey("COURSE_PUBLISHED:" + course.getId() + ":" + student1.getId());
        n = notificationRepository.saveAndFlush(n);

        assertThat(notificationService.countUnread(student1.getId())).isEqualTo(1L);
        notificationService.markAsRead(n.getId(), student1.getId());
        assertThat(notificationService.countUnread(student1.getId())).isZero();
    }
}
