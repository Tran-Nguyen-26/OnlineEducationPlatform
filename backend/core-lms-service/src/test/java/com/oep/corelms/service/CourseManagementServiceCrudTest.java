package com.oep.corelms.service;

import com.oep.corelms.dto.course.CourseDtos;
import com.oep.corelms.dto.course.LessonContentDtos;
import com.oep.corelms.dto.course.LessonDtos;
import com.oep.corelms.dto.course.ModuleDtos;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LessonContentReferenceRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseInstructorRole;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.CourseVisibility;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CourseManagementServiceCrudTest {

    @Mock private CourseRepository courses;
    @Mock private CourseModuleRepository modules;
    @Mock private LessonRepository lessons;
    @Mock private LessonContentRepository contents;
    @Mock private LessonContentReferenceRepository contentReferences;
    @Mock private CourseInstructorRepository courseInstructors;
    @Mock private UserRepository users;

    private CourseManagementService service;

    @BeforeEach
    void setUp() {
        service = new CourseManagementService(
                courses, modules, lessons, contents, contentReferences, courseInstructors, users);
    }

    private User makeUser(UUID id, UserRole role) {
        User u = new User();
        u.setId(id);
        u.setEmail(role.name().toLowerCase() + "@vnu.edu.vn");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        return u;
    }

    private Course makeCourse(UUID id, User owner, CourseLifecycleStatus status, CourseVisibility visibility) {
        Course c = new Course();
        c.setId(id);
        c.setTitle("Software Testing");
        c.setDescription("QA course");
        c.setCapacity(50);
        c.setVisibility(visibility);
        c.setLifecycleStatus(status);
        c.setLearningMode(LearningMode.FREE_NAVIGATION);
        c.setCreatedBy(owner);
        return c;
    }

    private void mockOwner(UUID courseId, User owner) {
        CourseInstructor ci = new CourseInstructor();
        ci.setInstructor(owner);
        ci.setCourseRole(CourseInstructorRole.OWNER);
        when(courseInstructors.findByIdCourseIdAndIdInstructorId(courseId, owner.getId()))
                .thenReturn(Optional.of(ci));
    }

    @Test
    void createListGetAndUpdateCourse_coverHappyAndValidationCases() {
        UUID studentId = UUID.randomUUID();
        when(users.findById(studentId)).thenReturn(Optional.of(makeUser(studentId, UserRole.STUDENT)));
        CourseDtos.CreateCourseRequest createReq = new CourseDtos.CreateCourseRequest(
                "  Java Testing  ", "Desc", null, 40, null,
                Instant.now(), Instant.now().plus(7, ChronoUnit.DAYS));

        assertThatThrownBy(() -> service.createCourse(studentId, createReq))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INSTRUCTOR_ROLE_REQUIRED);

        UUID instId = UUID.randomUUID();
        User instructor = makeUser(instId, UserRole.INSTRUCTOR);
        when(users.findById(instId)).thenReturn(Optional.of(instructor));

        // Invalid date range
        CourseDtos.CreateCourseRequest badDateReq = new CourseDtos.CreateCourseRequest(
                "Java", "Desc", null, 40, null,
                Instant.now().plus(2, ChronoUnit.DAYS), Instant.now());
        assertThatThrownBy(() -> service.createCourse(instId, badDateReq))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_COURSE_METADATA);

        when(courses.saveAndFlush(any(Course.class))).thenAnswer(inv -> {
            Course c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return c;
        });

        CourseDtos.CourseResponse created = service.createCourse(instId, createReq);
        assertThat(created.title()).isEqualTo("Java Testing");
        assertThat(created.lifecycleStatus()).isEqualTo(CourseLifecycleStatus.DRAFT);
        assertThat(created.visibility()).isEqualTo(CourseVisibility.PUBLIC);

        // Catalog & teaching list
        Course pubCourse = makeCourse(UUID.randomUUID(), instructor, CourseLifecycleStatus.PUBLISHED, CourseVisibility.PUBLIC);
        when(courses.findCatalog(eq(CourseVisibility.PUBLIC), eq(CourseLifecycleStatus.PUBLISHED), eq("java"), eq(PageRequest.of(0, 10))))
                .thenReturn(new PageImpl<>(List.of(pubCourse), PageRequest.of(0, 10), 1));
        assertThat(service.listPublicCourses(1, 10, " java ").items()).hasSize(1);

        assertThatThrownBy(() -> service.listPublicCourses(0, 10, null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        when(courses.findManagedByInstructor(instId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(pubCourse), PageRequest.of(0, 10), 1));
        assertThat(service.listTeachingCourses(instId, 1, 10).items()).hasSize(1);

        // getCourse public vs draft
        when(courses.findById(pubCourse.getId())).thenReturn(Optional.of(pubCourse));
        assertThat(service.getCourse(null, pubCourse.getId()).id()).isEqualTo(pubCourse.getId());

        UUID draftId = UUID.randomUUID();
        Course draft = makeCourse(draftId, instructor, CourseLifecycleStatus.DRAFT, CourseVisibility.PUBLIC);
        when(courses.findById(draftId)).thenReturn(Optional.of(draft));
        assertThatThrownBy(() -> service.getCourse(null, draftId))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        mockOwner(draftId, instructor);
        assertThat(service.getCourse(instId, draftId).id()).isEqualTo(draftId);

        // updateCourse validations & happy path
        assertThatThrownBy(() -> service.updateCourse(instId, draftId,
                new CourseDtos.UpdateCourseRequest(null, null, null, 99, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_COURSE_METADATA);

        assertThatThrownBy(() -> service.updateCourse(instId, draftId,
                new CourseDtos.UpdateCourseRequest(null, null, CourseVisibility.PRIVATE, null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_COURSE_METADATA);

        assertThatThrownBy(() -> service.updateCourse(instId, draftId,
                new CourseDtos.UpdateCourseRequest(null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_COURSE_METADATA);

        CourseDtos.CourseResponse updated = service.updateCourse(instId, draftId,
                new CourseDtos.UpdateCourseRequest(" Updated Title ", "New desc", null, null, LearningMode.SEQUENTIAL, null, null));
        assertThat(updated.title()).isEqualTo("Updated Title");
        assertThat(updated.learningMode()).isEqualTo(LearningMode.SEQUENTIAL);
    }

    @Test
    void moduleLessonAndContentQueriesAndCrud_coverBusinessRules() {
        UUID instId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID moduleId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID contentId = UUID.randomUUID();

        User instructor = makeUser(instId, UserRole.INSTRUCTOR);
        Course draft = makeCourse(courseId, instructor, CourseLifecycleStatus.DRAFT, CourseVisibility.PUBLIC);
        when(users.findById(instId)).thenReturn(Optional.of(instructor));
        when(courses.findById(courseId)).thenReturn(Optional.of(draft));
        when(courses.findByIdForUpdate(courseId)).thenReturn(Optional.of(draft));
        mockOwner(courseId, instructor);

        // Create & update module
        when(modules.findByCourseIdOrderByPositionAsc(courseId)).thenReturn(List.of());
        when(modules.existsByCourseIdAndPosition(courseId, 0)).thenReturn(false);
        when(modules.saveAndFlush(any(CourseModule.class))).thenAnswer(inv -> {
            CourseModule m = inv.getArgument(0);
            if (m.getId() == null) m.setId(moduleId);
            return m;
        });

        ModuleDtos.Response modResp = service.createModule(instId, courseId,
                new ModuleDtos.CreateRequest(" Mod 1 ", "Intro", null, true));
        assertThat(modResp.title()).isEqualTo("Mod 1");
        assertThat(modResp.isDefault()).isTrue();

        CourseModule savedMod = new CourseModule();
        savedMod.setId(moduleId);
        savedMod.setCourse(draft);
        savedMod.setTitle("Mod 1");
        savedMod.setPosition(0);
        savedMod.setDefaultModule(true);

        // Duplicate default module blocked
        when(modules.findByCourseIdOrderByPositionAsc(courseId)).thenReturn(List.of(savedMod));
        when(modules.existsByCourseIdAndPosition(courseId, 1)).thenReturn(false);
        assertThatThrownBy(() -> service.createModule(instId, courseId,
                new ModuleDtos.CreateRequest("Mod 2", "Desc", 1, true)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_MODULE_POSITION);

        when(modules.findByCourseIdOrderByPositionAsc(courseId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(savedMod), PageRequest.of(0, 10), 1));
        assertThat(service.listModules(instId, courseId, 1, 10).items()).hasSize(1);

        when(modules.findByIdAndCourseId(moduleId, courseId)).thenReturn(Optional.of(savedMod));
        assertThat(service.getModule(instId, courseId, moduleId).id()).isEqualTo(moduleId);
        assertThat(service.updateModule(instId, courseId, moduleId,
                new ModuleDtos.UpdateRequest("Mod 1 Renamed", "Updated", false)).title()).isEqualTo("Mod 1 Renamed");

        // Create & update lesson
        when(modules.findByIdAndCourseIdForUpdate(moduleId, courseId)).thenReturn(Optional.of(savedMod));
        when(lessons.findByModuleIdOrderByPositionAsc(moduleId)).thenReturn(List.of());
        when(lessons.existsByModuleIdAndPosition(moduleId, 0)).thenReturn(false);
        when(lessons.saveAndFlush(any(Lesson.class))).thenAnswer(inv -> {
            Lesson l = inv.getArgument(0);
            if (l.getId() == null) l.setId(lessonId);
            return l;
        });

        LessonDtos.Response lesResp = service.createLesson(instId, courseId, moduleId,
                new LessonDtos.CreateRequest(" Lesson 1 ", "Basics", null, null));
        assertThat(lesResp.title()).isEqualTo("Lesson 1");
        assertThat(lesResp.isRequired()).isTrue();

        Lesson savedLesson = new Lesson();
        savedLesson.setId(lessonId);
        savedLesson.setModule(savedMod);
        savedLesson.setTitle("Lesson 1");
        savedLesson.setPosition(0);
        savedLesson.setRequired(true);

        when(lessons.findByModuleIdOrderByPositionAsc(moduleId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(savedLesson), PageRequest.of(0, 10), 1));
        assertThat(service.listLessons(instId, courseId, moduleId, 1, 10).items()).hasSize(1);

        when(lessons.findByIdAndModuleId(lessonId, moduleId)).thenReturn(Optional.of(savedLesson));
        assertThat(service.getLesson(instId, courseId, moduleId, lessonId).id()).isEqualTo(lessonId);
        assertThat(service.updateLesson(instId, courseId, moduleId, lessonId,
                new LessonDtos.UpdateRequest("Lesson 1 Updated", "New", false)).isRequired()).isFalse();

        // List & get lesson content
        LessonContent lc = new LessonContent();
        lc.setId(contentId);
        lc.setLesson(savedLesson);
        lc.setContentType(ContentType.TEXT);
        lc.setTextContent("Hello world");
        lc.setUploadStatus(UploadStatus.AVAILABLE);
        lc.setPosition(0);

        when(contents.findByLessonIdAndUploadStatusOrderByPositionAsc(lessonId, UploadStatus.AVAILABLE, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(lc), PageRequest.of(0, 10), 1));
        LessonContentDtos.PageResponse contentPage = service.listLessonContents(
                instId, courseId, moduleId, lessonId, 1, 10, UploadStatus.AVAILABLE);
        assertThat(contentPage.items()).hasSize(1);

        when(contents.findByIdAndLessonId(contentId, lessonId)).thenReturn(Optional.of(lc));
        assertThat(service.getLessonContent(instId, courseId, moduleId, lessonId, contentId).textContent())
                .isEqualTo("Hello world");
    }
}
