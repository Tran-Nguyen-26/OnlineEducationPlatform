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
import com.oep.corelms.repository.VideoHeartbeatLogRepository;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.LearningOutcome;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonCompletionRule;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.enums.BloomLevel;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LessonProgressStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** The full module/lesson/content tree is only readable while the student is actively enrolled (or archived read-only). */
@Slf4j
@Service
public class StudentCourseContentService {

    /** Mastery threshold for a lesson's mini-quiz (BRD v1.3, Sequential Mastery). */
    private static final double LESSON_QUIZ_PASS_PERCENT = 70.0;
    public static final long ARCHIVED_MONTHLY_LIMIT_SECONDS = 54_000L;
    public static final long ARCHIVED_QUOTA_WARNING_SECONDS = 43_200L;
    public static final Duration ARCHIVED_WATCH_TTL = Duration.ofDays(40);
    private static final DateTimeFormatter ARCHIVED_MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");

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
    private final com.oep.corelms.repository.UserRepository users;
    @Nullable private final FastTrackEvaluationService fastTrackEvaluation;
    @Nullable private final StringRedisTemplate redis;
    @Nullable private final VideoHeartbeatLogRepository heartbeatLogs;

    @Autowired
    public StudentCourseContentService(
            CourseRepository courses,
            CourseModuleRepository modules,
            LessonRepository lessons,
            LessonContentRepository lessonContents,
            LessonProgressRepository lessonProgress,
            LessonAccessService lessonAccess,
            EnrollmentRepository enrollments,
            EnrollmentAccessService enrollmentAccess,
            CourseInstructorRepository courseInstructors,
            StorageService storageService,
            LessonCompletionRuleRepository completionRules,
            QuizRepository quizzes,
            QuizAttemptRepository quizAttempts,
            QuizResultRepository quizResults,
            QuizQuestionRepository quizQuestions,
            AssignmentRepository assignments,
            AssignmentSubmissionRepository assignmentSubmissions,
            TuitionPaymentService tuitionPaymentService,
            CourseCompletionService courseCompletion,
            com.oep.corelms.repository.UserRepository users,
            @Nullable FastTrackEvaluationService fastTrackEvaluation,
            @Nullable StringRedisTemplate redis,
            @Nullable VideoHeartbeatLogRepository heartbeatLogs) {
        this.courses = courses;
        this.modules = modules;
        this.lessons = lessons;
        this.lessonContents = lessonContents;
        this.lessonProgress = lessonProgress;
        this.lessonAccess = lessonAccess;
        this.enrollments = enrollments;
        this.enrollmentAccess = enrollmentAccess;
        this.courseInstructors = courseInstructors;
        this.storageService = storageService;
        this.completionRules = completionRules;
        this.quizzes = quizzes;
        this.quizAttempts = quizAttempts;
        this.quizResults = quizResults;
        this.quizQuestions = quizQuestions;
        this.assignments = assignments;
        this.assignmentSubmissions = assignmentSubmissions;
        this.tuitionPaymentService = tuitionPaymentService;
        this.courseCompletion = courseCompletion;
        this.users = users;
        this.fastTrackEvaluation = fastTrackEvaluation;
        this.redis = redis;
        this.heartbeatLogs = heartbeatLogs;
    }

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

        FastTrackEvaluationService.Evaluation fastTrack = fastTrackEvaluation != null
                ? fastTrackEvaluation.evaluate(enrollment)
                : FastTrackEvaluationService.Evaluation.EMPTY;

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
                                    return toOutlineLesson(lesson, progressByLesson, locked, fastTrack);
                                })
                                .toList()))
                .toList();

        Instant now = Instant.now();
        boolean effectivelyArchived = enrollment.isEffectivelyArchived(now);
        boolean readOnly = enrollment.getStatus() != EnrollmentStatus.ACTIVE
                || effectivelyArchived
                || course.currentPhase() == com.oep.coremodel.enums.CoursePhase.ENDED;
        Long monthlyWatched = effectivelyArchived ? readArchivedMonthlyWatchedSeconds(studentId, false) : null;
        return new CourseOutlineResponse(
                courseId,
                enrollment.getId(),
                course.getTitle(),
                enrollment.getStatus().name(),
                readOnly,
                course.getLearningMode().name(),
                moduleDtos,
                enrollment.getAccessExpiresAt(),
                effectivelyArchived,
                monthlyWatched,
                ARCHIVED_MONTHLY_LIMIT_SECONDS);
    }

    private OutlineLesson toOutlineLesson(Lesson lesson,
                                          Map<UUID, LessonProgress> progressByLesson,
                                          boolean locked,
                                          FastTrackEvaluationService.Evaluation fastTrack) {
        List<LessonContent> rawContents = locked ? List.of() : lessonContents.findByLesson_IdOrderByPositionAsc(lesson.getId());
        List<OutlineContent> contentDtos = rawContents.stream()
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
            return new CourseOutlineResponse.CompletionRequirement(
                    rule.getMinimumTimeSeconds(), minVideo, rule.isRequireQuiz(), rule.isRequireAssignment(), rule.isRequireDocRead());
        }).orElse(null);

        LearningOutcome lo = lesson.getLearningOutcome();
        UUID loId = lo != null ? lo.getId() : null;
        String loCode = lo != null ? lo.getCode() : null;
        BloomLevel bloom = lo != null ? lo.getBloomLevel() : null;
        boolean fastTracked = (progress != null && progress.isFastTracked()) || fastTrack.isExempt(lesson.getId());
        return new OutlineLesson(
                lesson.getId(),
                lesson.getTitle(),
                lesson.getDescription(),
                lesson.getPosition(),
                lesson.isRequired(),
                locked,
                status,
                progress == null ? 0 : progress.getWatchedPercent(),
                progress == null ? 0 : progress.getTimeSpentSeconds(),
                requirement,
                contentDtos,
                loId,
                loCode,
                bloom,
                progress == null ? 0 : progress.getWatchedSeconds(),
                progress == null ? null : progress.getDocReadAt(),
                fastTracked);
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
        String subtitleUrl = content.getVttStorageKey() != null && !content.getVttStorageKey().isBlank()
                ? storageService.presignView(content.getVttStorageKey()) : null;
        String email = users.findById(userId).map(com.oep.coremodel.entity.identity.User::getEmail).orElse(null);
        String shortId = userId.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
        String watermarkText = (email != null ? email + " · #" + shortId : "#" + shortId);
        return new ViewUrlResponse(storageService.mediaViewUrl(content.getObjectKey()),
                storageService.viewUrlTtlSeconds(), hls, subtitleUrl, watermarkText);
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

    /** Same access rule as the file view URL, reused by the HLS playlists and heartbeat. */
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
            Enrollment enrollment = enrollmentAccess.requireReadableEnrollment(courseId, userId);
            requireUnlocked(content.getLesson(), enrollment);
            if (content.getUploadStatus() != UploadStatus.AVAILABLE) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "Content is unavailable");
            }
            if (content.getContentType() == ContentType.VIDEO && enrollment.isEffectivelyArchived(Instant.now())) {
                assertArchivedFairUseAllowed(userId);
            }
        }
        return content;
    }

    public static String archivedWatchKey(UUID userId, Instant now) {
        String ym = YearMonth.from(now.atZone(ZoneOffset.UTC)).format(ARCHIVED_MONTH_FORMAT);
        return "archived:watch:" + userId + ":" + ym;
    }

    public long readArchivedMonthlyWatchedSeconds(UUID userId, boolean failClosedIfUnavailable) {
        Instant now = Instant.now();
        String key = archivedWatchKey(userId, now);
        if (redis != null) {
            try {
                String raw = redis.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    return Long.parseLong(raw.trim());
                }
                return 0L;
            } catch (Exception e) {
                log.warn("Redis unavailable reading archived fair-use key {}: {}", key, e.getMessage());
            }
        }
        if (heartbeatLogs != null) {
            try {
                Instant monthStart = YearMonth.from(now.atZone(ZoneOffset.UTC)).atDay(1)
                        .atStartOfDay(ZoneOffset.UTC).toInstant();
                return heartbeatLogs.sumDeltaSecondsByUserIdSince(userId, monthStart);
            } catch (Exception dbErr) {
                log.warn("DB fallback failed reading archived monthly watch seconds for {}: {}", userId, dbErr.getMessage());
            }
        }
        if (failClosedIfUnavailable) {
            throw new BusinessException(ErrorCode.ARCHIVED_FAIR_USE_EXCEEDED,
                    "Hệ thống kiểm tra hạn mức xem lưu trữ tạm thời gián đoạn");
        }
        return 0L;
    }

    public void assertArchivedFairUseAllowed(UUID userId) {
        long used = readArchivedMonthlyWatchedSeconds(userId, true);
        if (used >= ARCHIVED_MONTHLY_LIMIT_SECONDS) {
            throw new BusinessException(ErrorCode.ARCHIVED_FAIR_USE_EXCEEDED,
                    "Bạn đã sử dụng hết hạn mức 15 giờ/tháng cho video ở chế độ lưu trữ tĩnh");
        }
    }

    public long incrementArchivedMonthlyWatchedSeconds(UUID userId, int deltaSeconds) {
        if (deltaSeconds <= 0) {
            return readArchivedMonthlyWatchedSeconds(userId, true);
        }
        Instant now = Instant.now();
        String key = archivedWatchKey(userId, now);
        if (redis != null) {
            try {
                Long total = redis.opsForValue().increment(key, deltaSeconds);
                redis.expire(key, ARCHIVED_WATCH_TTL);
                return total != null ? total : deltaSeconds;
            } catch (Exception e) {
                log.warn("Redis unavailable incrementing archived fair-use key {}: {}", key, e.getMessage());
            }
        }
        return readArchivedMonthlyWatchedSeconds(userId, true);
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

        LessonProgress progress = getOrCreateProgress(enrollment, lesson);
        int elapsedSeconds = (int) Duration.between(progress.getStartedAt(), Instant.now()).getSeconds();
        progress.setTimeSpentSeconds(Math.max(progress.getTimeSpentSeconds(), elapsedSeconds));
        applyFastTrackFlagIfExempt(enrollment, lessonId, progress);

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

    @Transactional
    public void markDocRead(UUID lessonId, UUID studentId) {
        Lesson lesson = lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
        UUID courseId = lesson.getModule().getCourse().getId();
        Enrollment enrollment = enrollmentAccess.requireActiveEnrollment(courseId, studentId);
        enrollmentAccess.requireRunning(lesson.getModule().getCourse());
        requireUnlocked(lesson, enrollment);

        LessonProgress progress = getOrCreateProgress(enrollment, lesson);
        Instant now = Instant.now();
        if (progress.getDocReadAt() == null) {
            progress.setDocReadAt(now);
        }
        if (progress.getStatus() == LessonProgressStatus.NOT_STARTED) {
            progress.setStatus(LessonProgressStatus.IN_PROGRESS);
        }
        progress.setLastAccessedAt(now);
        applyFastTrackFlagIfExempt(enrollment, lessonId, progress);
        lessonProgress.save(progress);
    }

    /**
     * minVideoPercentage is enforced against the watched percentage unless fast-tracked via PRE_TEST.
     */
    private void enforceCompletionRule(LessonCompletionRule rule, Enrollment enrollment, LessonProgress progress) {
        if (progress.getTimeSpentSeconds() < rule.getMinimumTimeSeconds()) {
            throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET,
                    "Bạn cần dành ít nhất " + rule.getMinimumTimeSeconds() + " giây cho bài học này trước khi đánh dấu hoàn thành");
        }
        UUID lessonId = progress.getLesson().getId();
        boolean fastTracked = progress.isFastTracked() || applyFastTrackFlagIfExempt(enrollment, lessonId, progress);
        if (!fastTracked && rule.getMinVideoPercentage() != null && rule.getMinVideoPercentage().signum() > 0
                && lessonContents.findByLesson_IdOrderByPositionAsc(lessonId).stream().anyMatch(this::isVideo)
                && progress.getWatchedPercent() < rule.getMinVideoPercentage().intValue()) {
            throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET,
                    "Bạn cần xem ít nhất " + rule.getMinVideoPercentage().intValue() + "% video của bài học (hiện " + progress.getWatchedPercent() + "%)");
        }
        if (rule.isRequireDocRead() && progress.getDocReadAt() == null) {
            throw new BusinessException(ErrorCode.COMPLETION_RULE_NOT_MET,
                    "Bạn cần xác nhận đã đọc tài liệu của bài học này trước khi hoàn thành");
        }
        if (rule.isRequireQuiz()) {
            // BRD (Sequential Mastery): attempting is not enough — the lesson's mini-quiz must be passed (>= 70%); exclude PRE_TEST.
            for (com.oep.coremodel.entity.quiz.Quiz quiz : quizzes.findByLesson_Id(lessonId)) {
                if (quiz.isLocked() || quiz.getQuizType() == QuizType.PRE_TEST) continue;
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
        if (c.getContentType() == ContentType.VIDEO) return true;
        return isYoutubeVideo(c);
    }

    private boolean isYoutubeVideo(LessonContent c) {
        if (c.getUploadStatus() != UploadStatus.AVAILABLE) return false;
        String url = c.getExternalUrl();
        return c.getContentType() == ContentType.LINK && url != null
                && (url.contains("youtube.com/watch") || url.contains("youtu.be/"));
    }

    /** Player telemetry for YouTube LINK lessons only; uploaded VIDEO progress is tracked tamper-proof via StreamHeartbeatService. */
    @Transactional
    public void reportVideoProgress(UUID lessonId, UUID studentId, int percent) {
        Lesson lesson = lessons.findById(lessonId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Lesson not found"));
        Enrollment enrollment = enrollmentAccess.requireActiveEnrollment(lesson.getModule().getCourse().getId(), studentId);
        enrollmentAccess.requireRunning(lesson.getModule().getCourse());
        requireUnlocked(lesson, enrollment);

        List<LessonContent> contents = lessonContents.findByLesson_IdOrderByPositionAsc(lessonId);
        boolean hasUploadedVideo = contents.stream()
                .anyMatch(c -> c.getUploadStatus() == UploadStatus.AVAILABLE && c.getContentType() == ContentType.VIDEO);
        boolean hasYoutube = contents.stream().anyMatch(this::isYoutubeVideo);
        if (hasUploadedVideo || !hasYoutube) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Tiến độ video tải lên được ghi nhận tự động qua heartbeat máy chủ");
        }

        LessonProgress progress = getOrCreateProgress(enrollment, lesson);
        int clamped = Math.max(0, Math.min(100, percent));
        if (clamped > progress.getWatchedPercent()) {
            progress.setWatchedPercent(clamped);
        }
        progress.setLastAccessedAt(Instant.now());
        if (progress.getStatus() == LessonProgressStatus.NOT_STARTED) {
            progress.setStatus(LessonProgressStatus.IN_PROGRESS);
        }
        applyFastTrackFlagIfExempt(enrollment, lessonId, progress);
        lessonProgress.save(progress);
    }

    private LessonProgress getOrCreateProgress(Enrollment enrollment, Lesson lesson) {
        return lessonProgress.findByEnrollmentIdAndLessonId(enrollment.getId(), lesson.getId()).orElseGet(() -> {
            LessonProgress p = new LessonProgress();
            p.setEnrollment(enrollment);
            p.setLesson(lesson);
            p.setStartedAt(Instant.now());
            return p;
        });
    }

    private boolean applyFastTrackFlagIfExempt(Enrollment enrollment, UUID lessonId, LessonProgress progress) {
        if (fastTrackEvaluation == null) {
            return progress.isFastTracked();
        }
        FastTrackEvaluationService.Evaluation eval = fastTrackEvaluation.evaluate(enrollment);
        if (eval.isExempt(lessonId)) {
            progress.setFastTracked(true);
            if (progress.getFastTrackSourceQuizId() == null) {
                progress.setFastTrackSourceQuizId(eval.sourceQuizFor(lessonId));
            }
            return true;
        }
        return progress.isFastTracked();
    }

    /** SEQUENTIAL courses: a lesson opens only after every earlier required lesson is COMPLETED (or fast-tracked). */
    private void requireUnlocked(Lesson lesson, Enrollment enrollment) {
        lessonAccess.requireUnlocked(lesson, enrollment);
    }
}
