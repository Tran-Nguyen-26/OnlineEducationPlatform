package com.oep.corelms.service;

import com.oep.corelms.dto.student.CourseOutlineResponse;
import com.oep.corelms.dto.student.CourseOutlineResponse.OutlineContent;
import com.oep.corelms.dto.student.CourseOutlineResponse.OutlineLesson;
import com.oep.corelms.dto.student.CourseOutlineResponse.OutlineModule;
import com.oep.corelms.dto.student.MyProgressResponse;
import com.oep.corelms.dto.student.ViewUrlResponse;
import com.oep.corelms.repository.AssignmentRepository;
import com.oep.corelms.repository.AssignmentSubmissionRepository;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseModuleRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.LessonCompletionRuleRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonProgressRepository;
import com.oep.corelms.repository.LessonRepository;
import com.oep.corelms.repository.QuizAttemptRepository;
import com.oep.corelms.repository.QuizQuestionRepository;
import com.oep.corelms.repository.QuizRepository;
import com.oep.corelms.repository.QuizResultRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonCompletionRule;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.enums.LessonProgressStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** The full module/lesson/content tree is only readable while the student is actively enrolled. */
@Service
@RequiredArgsConstructor
public class StudentCourseContentService {

    /** Mastery threshold for a lesson's mini-quiz (BRD v1.3, Sequential Mastery). */
    private static final double LESSON_QUIZ_PASS_PERCENT = 70.0;

    private final CourseRepository courses;
    private final CourseModuleRepository modules;
    private final LessonRepository lessons;
    private final LessonContentRepository lessonContents;
    private final LessonProgressRepository lessonProgress;
    private final LessonAccessService lessonAccess;
    private final EnrollmentRepository enrollments;
    private final EnrollmentAccessService enrollmentAccess;
    private final CourseInstructorRepository courseInstructors;
    private final StorageService storageService;
    private final LessonCompletionRuleRepository completionRules;
    private final QuizRepository quizzes;
    private final QuizAttemptRepository quizAttempts;
    private final QuizResultRepository quizResults;
    private final QuizQuestionRepository quizQuestions;
    private final AssignmentRepository assignments;
    private final AssignmentSubmissionRepository assignmentSubmissions;
    private final TuitionPaymentService tuitionPaymentService;
    private final CourseCompletionService courseCompletion;

    @Transactional(readOnly = true)
    public CourseOutlineResponse getOutline(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollmentAccess.requireReadableEnrollment(courseId, studentId);
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        if (course.currentPhase() == com.oep.coremodel.enums.CoursePhase.UPCOMING) {
            throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học chưa bắt đầu"
                    + (course.getStartAt() != null ? " — khai giảng " + course.getStartAt().atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) : ""));
        }

        Map<UUID, LessonProgress> progressByLesson = lessonProgress.findByEnrollmentId(enrollment.getId()).stream()
                .collect(Collectors.toMap(p -> p.getLesson().getId(), p -> p));

        java.util.Set<UUID> readableLessonIds = new java.util.HashSet<>(lessonAccess.readableLessonIds(enrollment));
        List<OutlineModule> moduleDtos = modules.findByCourse_IdOrderByPositionAsc(courseId).stream()
                .map(module -> new OutlineModule(
                        module.getId(),
                        module.getTitle(),
                        module.getDescription(),
                        module.getPosition(),
                        lessons.findByModule_IdOrderByPositionAsc(module.getId()).stream()
                                .map(lesson -> {
                                    boolean locked = !readableLessonIds.contains(lesson.getId());
                                    return toOutlineLesson(lesson, progressByLesson, locked);
                                })
                                .toList()))
                .toList();

        return new CourseOutlineResponse(courseId, course.getTitle(), enrollment.getStatus().name(),
                enrollment.getStatus() != com.oep.coremodel.enums.EnrollmentStatus.ACTIVE || course.currentPhase() == com.oep.coremodel.enums.CoursePhase.ENDED,
                course.getLearningMode().name(), moduleDtos);
    }

    private OutlineLesson toOutlineLesson(Lesson lesson, Map<UUID, LessonProgress> progressByLesson, boolean locked) {
        List<OutlineContent> contentDtos = locked ? List.of() : lessonContents.findByLesson_IdOrderByPositionAsc(lesson.getId()).stream()
                .filter(c -> c.getUploadStatus() == UploadStatus.AVAILABLE)
                .map(c -> new OutlineContent(c.getId(), c.getContentType(), c.getTitle(), c.getTextContent(), c.getExternalUrl(),
                        c.getFileName(), c.getMimeType(), c.getDurationSeconds(), c.getUploadStatus(), c.getTranscodeStatus()))
                .toList();
        LessonProgress progress = progressByLesson.get(lesson.getId());
        LessonProgressStatus status = progress == null ? LessonProgressStatus.NOT_STARTED : progress.getStatus();
        CourseOutlineResponse.CompletionRequirement requirement = completionRules.findByLesson_Id(lesson.getId()).map(rule -> {
            boolean hasVideo = lessonContents.findByLesson_IdOrderByPositionAsc(lesson.getId()).stream().anyMatch(this::isVideo);
            Integer minVideo = hasVideo && rule.getMinVideoPercentage() != null && rule.getMinVideoPercentage().signum() > 0
                    ? rule.getMinVideoPercentage().intValue() : null;
            return new CourseOutlineResponse.CompletionRequirement(rule.getMinimumTimeSeconds(), minVideo, rule.isRequireQuiz(), rule.isRequireAssignment());
        }).orElse(null);
        return new OutlineLesson(lesson.getId(), lesson.getTitle(), lesson.getDescription(), lesson.getPosition(),
                lesson.isRequired(), locked, status, progress == null ? 0 : progress.getWatchedPercent(),
                progress == null ? 0 : progress.getTimeSpentSeconds(), requirement, contentDtos);
    }

    /** Either an actively-enrolled student or an assigned instructor/admin may view the file; others get 403. */
    @Transactional(readOnly = true)
    public ViewUrlResponse getContentViewUrl(UUID contentId, UUID userId, String role) {
        LessonContent content = authorizeContent(contentId, userId, role);
        if (content.getObjectKey() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "This content has no file to view");
        }
        String hls = content.getTranscodeStatus() == com.oep.coremodel.enums.TranscodeStatus.READY
                ? "/api/lesson-contents/" + contentId + "/hls/master.m3u8" : null;
        return new ViewUrlResponse(storageService.mediaViewUrl(content.getObjectKey()), storageService.viewUrlTtlSeconds(), hls);
    }

    /** Serve a small, authorized WebVTT track from the same lesson outline. */
    @Transactional(readOnly = true)
    public String getSubtitleVtt(UUID contentId, UUID userId, String role) {
        LessonContent content = authorizeContent(contentId, userId, role);
        if (content.getUploadStatus() != UploadStatus.AVAILABLE
                || content.getContentType() != com.oep.coremodel.enums.ContentType.FILE
                || content.getObjectKey() == null
                || content.getFileName() == null
                || !content.getFileName().toLowerCase(java.util.Locale.ROOT).endsWith(".vtt")) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "WebVTT subtitle is unavailable");
        }
        Long size = storageService.objectSize(content.getObjectKey());
        if (size == null || size > 5L * 1024 * 1024) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "WebVTT subtitle exceeds 5 MiB");
        }
        String vtt = storageService.readText(content.getObjectKey());
        String header = vtt.startsWith("\uFEFF") ? vtt.substring(1) : vtt;
        if (!header.matches("(?s)^WEBVTT(?:[ \\t][^\\r\\n]*)?\\r?\\n.*")) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Invalid WebVTT subtitle");
        }
        return vtt;
    }

    /** Same access rule as the file view URL, reused by the HLS playlists. */
    @Transactional(readOnly = true)
    public LessonContent authorizeContent(UUID contentId, UUID userId, String role) {
        LessonContent content = lessonContents.findById(contentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Content not found"));
        UUID courseId = content.getLesson().getModule().getCourse().getId();

        if ("INSTRUCTOR".equals(role)) {
            if (!courseInstructors.existsByCourse_IdAndInstructor_Id(courseId, userId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "You are not assigned to this course");
            }
        } else if (!"ADMIN".equals(role)) {
            var course = content.getLesson().getModule().getCourse();
            if (course.getLifecycleStatus() != com.oep.coremodel.enums.CourseLifecycleStatus.PUBLISHED) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "Course is not published");
            }
            if (course.currentPhase() == com.oep.coremodel.enums.CoursePhase.UPCOMING) {
                throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Course has not opened yet");
            }
            requireUnlocked(content.getLesson(), enrollmentAccess.requireReadableEnrollment(courseId, userId));
            if (content.getUploadStatus() != UploadStatus.AVAILABLE) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "Content is unavailable");
            }
        }
        return content;
    }

    /** One row per enrollment (any status), with lesson-completion counts aggregated across all its modules. */
    @Transactional(readOnly = true)
    public List<MyProgressResponse> myProgress(UUID studentId) {
        return enrollments.findByStudentIdOrderByEnrolledAtDesc(studentId).stream()
                .map(this::toProgressResponse)
                .toList();
    }

    private MyProgressResponse toProgressResponse(Enrollment enrollment) {
        UUID courseId = enrollment.getCourse().getId();
        int totalLessons = modules.findByCourse_IdOrderByPositionAsc(courseId).stream()
                .mapToInt(m -> (int) lessons.countByModule_Id(m.getId()))
                .sum();
        long completedLessons = lessonProgress.findByEnrollmentId(enrollment.getId()).stream()
                .filter(p -> p.getStatus() == LessonProgressStatus.COMPLETED)
                .count();
        double percent = totalLessons == 0 ? 0.0 : Math.round(completedLessons * 1000.0 / totalLessons) / 10.0;

        java.math.BigDecimal feeAmount = enrollment.getCourse().getFeeAmount();
        java.math.BigDecimal totalPaid = tuitionPaymentService.totalPaid(enrollment.getId());
        return new MyProgressResponse(enrollment.getId(), courseId, enrollment.getCourse().getTitle(),
                enrollment.getCourse().getSubject().getName(), enrollment.getStatus(), totalLessons,
                (int) completedLessons, percent, feeAmount, totalPaid, tuitionPaymentService.status(feeAmount, totalPaid));
    }

    @Transactional
    public void updateLessonProgress(UUID lessonId, UUID studentId, LessonProgressStatus status) {
        Lesson lesson = lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
        UUID courseId = lesson.getModule().getCourse().getId();
        Enrollment enrollment = enrollmentAccess.requireActiveEnrollment(courseId, studentId);
        enrollmentAccess.requireRunning(lesson.getModule().getCourse());
        requireUnlocked(lesson, enrollment);

        LessonProgress progress = lessonProgress.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId)
                .orElseGet(() -> {
                    LessonProgress p = new LessonProgress();
                    p.setEnrollment(enrollment);
                    p.setLesson(lesson);
                    return p;
                });
        if (progress.getStartedAt() == null) {
            progress.setStartedAt(Instant.now());
        }
        int elapsedSeconds = (int) Duration.between(progress.getStartedAt(), Instant.now()).getSeconds();
        progress.setTimeSpentSeconds(Math.max(progress.getTimeSpentSeconds(), elapsedSeconds));

        if (progress.getStatus() == LessonProgressStatus.COMPLETED && status != LessonProgressStatus.COMPLETED) {
            return; // Completed lessons cannot be downgraded back to IN_PROGRESS/NOT_STARTED (LMS-22)
        }
        if (status == LessonProgressStatus.COMPLETED) {
            completionRules.findByLesson_Id(lessonId).ifPresent(rule -> enforceCompletionRule(rule, enrollment, progress));
            if (progress.getCompletedAt() == null) {
                progress.setCompletedAt(Instant.now());
            }
        }
        progress.setStatus(status);
        progress.setLastAccessedAt(Instant.now());
        lessonProgress.save(progress);
        if (status == LessonProgressStatus.COMPLETED) {
            courseCompletion.tryAutoComplete(courseId, studentId);
        }
    }

    /**
     * minVideoPercentage is enforced against the watched percentage reported by the in-app player
     * (uploaded video or embedded YouTube) — only when the lesson actually contains a video.
     */
    private void enforceCompletionRule(LessonCompletionRule rule, Enrollment enrollment, LessonProgress progress) {
        if (progress.getTimeSpentSeconds() < rule.getMinimumTimeSeconds()) {
            throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET,
                    "Bạn cần dành ít nhất " + rule.getMinimumTimeSeconds() + " giây cho bài học này trước khi đánh dấu hoàn thành");
        }
        UUID lessonId = progress.getLesson().getId();
        if (rule.getMinVideoPercentage() != null && rule.getMinVideoPercentage().signum() > 0
                && lessonContents.findByLesson_IdOrderByPositionAsc(lessonId).stream().anyMatch(this::isVideo)
                && progress.getWatchedPercent() < rule.getMinVideoPercentage().intValue()) {
            throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET,
                    "Bạn cần xem ít nhất " + rule.getMinVideoPercentage().intValue() + "% video của bài học (hiện " + progress.getWatchedPercent() + "%)");
        }
        if (rule.isRequireQuiz()) {
            // BRD (Sequential Mastery): attempting is not enough — the lesson's mini-quiz must be passed (>= 70%).
            for (com.oep.coremodel.entity.quiz.Quiz quiz : quizzes.findByLesson_Id(lessonId)) {
                if (quiz.isLocked()) continue;
                List<com.oep.coremodel.entity.quiz.QuizAttempt> mine =
                        quizAttempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(quiz.getId(), enrollment.getId());
                if (mine.isEmpty()) {
                    throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET, "Bạn cần làm quiz của bài học này trước");
                }
                java.math.BigDecimal max = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId()).stream()
                        .map(com.oep.coremodel.entity.quiz.QuizQuestion::getPoints)
                        .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                double bestPercent = mine.stream()
                        .map(a -> quizResults.findByAttempt_Id(a.getId()).map(com.oep.coremodel.entity.quiz.QuizResult::getFinalScore).orElse(null))
                        .filter(java.util.Objects::nonNull)
                        .mapToDouble(sc -> max.signum() > 0 ? sc.doubleValue() * 100.0 / max.doubleValue() : 0.0)
                        .max().orElse(-1);
                if (bestPercent < LESSON_QUIZ_PASS_PERCENT) {
                    throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET, "Bạn cần đạt tối thiểu "
                            + (int) LESSON_QUIZ_PASS_PERCENT + "% ở quiz của bài học này"
                            + (bestPercent < 0 ? " (bài đang chờ chấm)" : " (cao nhất hiện " + Math.round(bestPercent) + "%)"));
                }
            }
        }
        if (rule.isRequireAssignment()) {
            boolean submitted = assignments.findByLesson_Id(lessonId).stream()
                    .anyMatch(a -> assignmentSubmissions.existsByAssignment_IdAndEnrollment_Id(a.getId(), enrollment.getId()));
            if (!submitted) {
                throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET, "Bạn cần nộp bài tập của bài học này trước");
            }
        }
    }

    private boolean isVideo(LessonContent c) {
        if (c.getUploadStatus() != UploadStatus.AVAILABLE) return false;
        if (c.getContentType() == com.oep.coremodel.enums.ContentType.VIDEO) return true;
        String url = c.getExternalUrl();
        return c.getContentType() == com.oep.coremodel.enums.ContentType.LINK && url != null
                && (url.contains("youtube.com/watch") || url.contains("youtu.be/"));
    }

    /** Player telemetry: keeps the highest percentage seen so seeking back never lowers progress. */
    @Transactional
    public void reportVideoProgress(UUID lessonId, UUID studentId, int percent) {
        Lesson lesson = lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
        Enrollment enrollment = enrollmentAccess.requireActiveEnrollment(lesson.getModule().getCourse().getId(), studentId);
        enrollmentAccess.requireRunning(lesson.getModule().getCourse());
        requireUnlocked(lesson, enrollment);
        LessonProgress progress = lessonProgress.findByEnrollmentIdAndLessonId(enrollment.getId(), lessonId).orElseGet(() -> {
            LessonProgress p = new LessonProgress();
            p.setEnrollment(enrollment);
            p.setLesson(lesson);
            p.setStartedAt(Instant.now());
            return p;
        });
        int clamped = Math.max(0, Math.min(100, percent));
        if (clamped > progress.getWatchedPercent()) {
            progress.setWatchedPercent(clamped);
        }
        progress.setLastAccessedAt(Instant.now());
        if (progress.getStatus() == LessonProgressStatus.NOT_STARTED) {
            progress.setStatus(LessonProgressStatus.IN_PROGRESS);
        }
        lessonProgress.save(progress);
    }

    /** SEQUENTIAL courses: a lesson opens only after every earlier required lesson is COMPLETED (ACTIVE students only). */
    private void requireUnlocked(Lesson lesson, Enrollment enrollment) {
        lessonAccess.requireUnlocked(lesson, enrollment);
    }
}
