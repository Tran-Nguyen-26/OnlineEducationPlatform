package com.oep.corelms.service;

import com.oep.corelms.dto.flag.ContentFlagResponse;
import com.oep.corelms.dto.flag.CreateContentFlagRequest;
import com.oep.corelms.dto.flag.ResolveContentFlagRequest;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.ContentIssueFlagRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.UserProfileRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.course.ContentIssueFlag;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.ContentFlagStatus;
import com.oep.coremodel.enums.ContentFlagTargetType;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ContentIssueFlagService {

    private final ContentIssueFlagRepository flags;
    private final CourseRepository courses;
    private final LessonRepository lessons;
    private final LessonContentRepository lessonContents;
    private final QuizRepository quizzes;
    private final AssignmentRepository assignments;
    private final UserRepository users;
    private final UserProfileRepository userProfiles;
    private final TeacherAccessService teacherAccess;
    private final EventNotifier eventNotifier;
    private final AuditLogService audit;

    @PersistenceContext
    private EntityManager em;

    @Transactional
    public ContentFlagResponse createFlag(UUID courseId, UUID instructorId, String role, CreateContentFlagRequest req) {
        if (!"INSTRUCTOR".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên mới có thể báo lỗi nội dung khóa học");
        }
        teacherAccess.requireAssignedInstructor(courseId, instructorId);
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        validateTargetBelongsToCourse(courseId, req.targetType(), req.targetId());

        ContentIssueFlag flag = new ContentIssueFlag();
        flag.setCourse(course);
        flag.setTargetType(req.targetType());
        flag.setTargetId(req.targetId());
        flag.setReportedBy(users.getReferenceById(instructorId));
        flag.setCategory(req.category());
        flag.setDescription(req.description().trim());
        flag.setStatus(ContentFlagStatus.OPEN);
        ContentIssueFlag saved = flags.saveAndFlush(flag);

        String reporterName = resolveDisplayName(instructorId);
        for (User admin : users.findByRoleAndAccountStatus(UserRole.ADMIN, AccountStatus.ACTIVE)) {
            eventNotifier.send(
                    admin.getId(),
                    "CONTENT_ISSUE_FLAGGED",
                    "Báo lỗi nội dung mới — " + course.getTitle(),
                    reporterName + " báo lỗi (" + req.category().name() + "): " + truncate(saved.getDescription(), 140),
                    "flag:" + saved.getId() + ":" + admin.getId(),
                    courseId);
        }
        audit.record(instructorId, "FLAG_CONTENT_ISSUE", "CONTENT_ISSUE_FLAG", saved.getId(),
                Map.of("courseId", courseId.toString(),
                        "targetType", req.targetType().name(),
                        "targetId", req.targetId().toString(),
                        "category", req.category().name()));
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<ContentFlagResponse> listForInstructor(UUID courseId, UUID instructorId, String role) {
        if (!"INSTRUCTOR".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên mới có thể xem báo lỗi khóa học");
        }
        teacherAccess.requireAssignedInstructor(courseId, instructorId);
        return flags.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ContentFlagResponse> listForAdmin(UUID courseId, ContentFlagStatus status) {
        return flags.findFiltered(courseId, status).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ContentFlagResponse resolveFlag(UUID flagId, UUID adminId, ResolveContentFlagRequest req) {
        if (req.status() == ContentFlagStatus.OPEN) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Trạng thái xử lý phải là IN_REVIEW, RESOLVED hoặc DISMISSED");
        }
        ContentIssueFlag flag = flags.findById(flagId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Content issue flag not found"));
        if (req.version() != null && !req.version().equals(flag.getVersion())) {
            throw new BusinessException(ErrorCode.STALE_VERSION, "Báo lỗi đã được cập nhật bởi quản trị viên khác, vui lòng tải lại");
        }

        flag.setStatus(req.status());
        flag.setResolutionNote(req.resolutionNote() == null || req.resolutionNote().isBlank()
                ? null
                : req.resolutionNote().trim());
        if (req.status() == ContentFlagStatus.RESOLVED || req.status() == ContentFlagStatus.DISMISSED) {
            flag.setResolvedBy(users.getReferenceById(adminId));
            flag.setResolvedAt(Instant.now());
        } else {
            flag.setResolvedBy(null);
            flag.setResolvedAt(null);
        }
        ContentIssueFlag saved = flags.saveAndFlush(flag);

        UUID reporterId = saved.getReportedBy().getId();
        UUID courseId = saved.getCourse().getId();
        eventNotifier.send(
                reporterId,
                "CONTENT_ISSUE_UPDATED",
                "Cập nhật báo lỗi nội dung — " + saved.getCourse().getTitle(),
                "Trạng thái báo lỗi: " + saved.getStatus().name()
                        + (saved.getResolutionNote() != null ? " — " + truncate(saved.getResolutionNote(), 140) : ""),
                "flag_resolve:" + saved.getId() + ":" + saved.getVersion(),
                courseId);
        audit.record(adminId, "RESOLVE_CONTENT_ISSUE", "CONTENT_ISSUE_FLAG", saved.getId(),
                Map.of("courseId", courseId.toString(),
                        "status", saved.getStatus().name(),
                        "resolutionNote", saved.getResolutionNote() == null ? "" : saved.getResolutionNote()));
        return toResponse(saved);
    }

    private void validateTargetBelongsToCourse(UUID courseId, ContentFlagTargetType targetType, UUID targetId) {
        switch (targetType) {
            case LESSON -> {
                Lesson lesson = lessons.findById(targetId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
                if (!lesson.getModule().getCourse().getId().equals(courseId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Lesson does not belong to this course");
                }
            }
            case LESSON_CONTENT -> {
                LessonContent content = lessonContents.findById(targetId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson content not found"));
                if (!content.getLesson().getModule().getCourse().getId().equals(courseId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Lesson content does not belong to this course");
                }
            }
            case QUIZ -> {
                Quiz quiz = quizzes.findById(targetId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz not found"));
                if (!quiz.getCourse().getId().equals(courseId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Quiz does not belong to this course");
                }
            }
            case ASSIGNMENT -> {
                Assignment assignment = assignments.findById(targetId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Assignment not found"));
                if (!assignment.getCourse().getId().equals(courseId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Assignment does not belong to this course");
                }
            }
            case RUBRIC -> {
                List<UUID> criterionCourseIds = em.createQuery(
                                "select r.assignment.course.id from AssignmentRubricCriterion r where r.id = :id",
                                UUID.class)
                        .setParameter("id", targetId)
                        .getResultList();
                if (criterionCourseIds.isEmpty()) {
                    throw new BusinessException(ErrorCode.NOT_FOUND, "Rubric criterion not found");
                }
                if (!criterionCourseIds.get(0).equals(courseId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Rubric criterion does not belong to this course");
                }
            }
            case QA -> {
                List<UUID> qaCourseIds = em.createQuery(
                                "select m.channel.course.id from Message m where m.id = :id and m.deletedAt is null",
                                UUID.class)
                        .setParameter("id", targetId)
                        .getResultList();
                if (qaCourseIds.isEmpty()) {
                    throw new BusinessException(ErrorCode.NOT_FOUND, "Q&A message not found");
                }
                if (!qaCourseIds.get(0).equals(courseId)) {
                    throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Q&A message does not belong to this course");
                }
            }
        }
    }

    private ContentFlagResponse toResponse(ContentIssueFlag f) {
        User reporter = f.getReportedBy();
        String reporterName = userProfiles.findById(reporter.getId()).map(UserProfile::getFullName).orElse(null);
        return new ContentFlagResponse(
                f.getId(),
                f.getCourse().getId(),
                f.getTargetType(),
                f.getTargetId(),
                reporter.getId(),
                reporter.getEmail(),
                reporterName,
                f.getCategory(),
                f.getDescription(),
                f.getStatus(),
                f.getResolvedBy() == null ? null : f.getResolvedBy().getId(),
                f.getResolvedAt(),
                f.getResolutionNote(),
                f.getVersion(),
                f.getCreatedAt(),
                f.getUpdatedAt());
    }

    private String resolveDisplayName(UUID userId) {
        return userProfiles.findById(userId).map(UserProfile::getFullName)
                .orElseGet(() -> users.findById(userId).map(User::getEmail).orElse("Giảng viên"));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
