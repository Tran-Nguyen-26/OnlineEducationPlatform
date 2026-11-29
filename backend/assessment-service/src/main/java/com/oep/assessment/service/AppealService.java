package com.oep.assessment.service;

import com.oep.assessment.dto.AppealDtos;
import com.oep.assessment.repository.AssignmentGradeRepository;
import com.oep.assessment.repository.AssignmentSubmissionRepository;
import com.oep.assessment.repository.CourseInstructorRepository;
import com.oep.assessment.repository.CourseRepository;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.GradeAppealRepository;
import com.oep.assessment.repository.QuizAnswerRepository;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.assessment.repository.QuizQuestionRepository;
import com.oep.assessment.repository.QuizResultRepository;
import com.oep.assessment.repository.UserProfileRepository;
import com.oep.assessment.repository.UserRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentGrade;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.GradeAppeal;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Grade appeals (phúc khảo): a student contests a graded assignment or a quiz attempt; staff accept (optionally re-scoring) or reject. */
@Service
@RequiredArgsConstructor
public class AppealService {

    private static final String SUBMISSION = "ASSIGNMENT_SUBMISSION";
    private static final String ATTEMPT = "QUIZ_ATTEMPT";
    /** BRD: an appeal must be filed within 7 days of the grade being published, once per item. */
    private static final java.time.Duration APPEAL_WINDOW = java.time.Duration.ofDays(7);

    private final AuditTrail audit;
    private final GradeAppealRepository appeals;
    private final EnrollmentRepository enrollments;
    private final AssignmentSubmissionRepository submissions;
    private final AssignmentGradeRepository grades;
    private final QuizAttemptRepository attempts;
    private final QuizAnswerRepository quizAnswers;
    private final QuizResultRepository quizResults;
    private final QuizQuestionRepository quizQuestions;
    private final CourseRepository courses;
    private final CourseInstructorRepository courseInstructors;
    private final UserRepository users;
    private final UserProfileRepository userProfiles;
    private final NotificationPublisher notifications;

    @Transactional
    public AppealDtos.AppealResponse create(UUID studentId, AppealDtos.CreateRequest req) {
        Enrollment enrollment;
        String title;
        boolean blind = false;
        if (SUBMISSION.equals(req.targetType())) {
            AssignmentSubmission s = submissions.findById(req.targetId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
            enrollment = s.getEnrollment();
            if (s.getStatus() != AssignmentStatus.GRADED) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Chỉ có thể phúc khảo bài đã được chấm");
            }
            Instant gradedAt = grades.findBySubmission_Id(s.getId()).map(AssignmentGrade::getGradedAt).orElse(null);
            requireWithinWindow(gradedAt);
            title = s.getAssignment().getTitle();
            blind = s.getAssignment().isBlindGrading();
        } else if (ATTEMPT.equals(req.targetType())) {
            QuizAttempt a = attempts.findById(req.targetId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Attempt not found"));
            enrollment = a.getEnrollment();
            QuizResult res = quizResults.findByAttempt_Id(a.getId()).orElse(null);
            if (a.getStatus() == QuizAttemptStatus.IN_PROGRESS || res == null || quizAnswers.hasPendingEssay(a.getId())) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Chỉ có thể phúc khảo lượt làm đã chấm xong");
            }
            Instant publishedAt = res.getUpdatedAt() != null ? res.getUpdatedAt() : a.getSubmittedAt();
            requireWithinWindow(publishedAt);
            title = a.getQuiz().getTitle() + " (lần " + a.getAttemptNumber() + ")";
            blind = true;
        } else {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Unknown targetType");
        }
        if (!enrollment.getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This is not your work");
        }
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE && enrollment.getStatus() != EnrollmentStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        if (appeals.existsByTargetTypeAndTargetIdAndEnrollment_Id(req.targetType(), req.targetId(), enrollment.getId())) {
            throw new BusinessException(ErrorCode.ALREADY_ASSIGNED, "Mỗi bài chỉ được phúc khảo 1 lần — bạn đã gửi yêu cầu cho mục này");
        }
        GradeAppeal ap = new GradeAppeal();
        ap.setEnrollment(enrollment);
        ap.setCourseId(enrollment.getCourse().getId());
        ap.setTargetType(req.targetType());
        ap.setTargetId(req.targetId());
        ap.setTargetTitle(title);
        ap.setReason(req.reason().trim());
        GradeAppeal saved = appeals.save(ap);

        String realName = nameOf(enrollment.getStudent());
        String who = blind ? "Học viên ẩn danh #" + saved.getId().toString().substring(0, 4).toUpperCase() : realName;
        for (CourseInstructor ci : courseInstructors.findByCourse_Id(ap.getCourseId())) {
            notifications.send(ci.getInstructor().getId(), "APPEAL_CREATED", "Yêu cầu phúc khảo mới — " + enrollment.getCourse().getTitle(),
                    who + " đề nghị xem lại điểm \"" + title + "\"", "appeal-new:" + saved.getId() + ":" + ci.getInstructor().getId(),
                    ap.getCourseId());
        }
        audit.record(studentId, "APPEAL_CREATE", "APPEAL", saved.getId(), null);
        return toResponse(saved, "STUDENT");
    }

    @Transactional(readOnly = true)
    public List<AppealDtos.AppealResponse> mine(UUID studentId) {
        return appeals.findByEnrollment_Student_IdOrderByCreatedAtDesc(studentId).stream()
                .map(a -> toResponse(a, "STUDENT")).toList();
    }

    @Transactional(readOnly = true)
    public List<AppealDtos.AppealResponse> forStaff(UUID userId, String role) {
        if ("ADMIN".equals(role)) {
            return appeals.findAllByOrderByCreatedAtDesc().stream().map(a -> toResponse(a, role)).toList();
        }
        List<UUID> courseIds = courseInstructors.findByInstructor_Id(userId).stream().map(ci -> ci.getCourse().getId()).toList();
        if (courseIds.isEmpty()) {
            return List.of();
        }
        return appeals.findByCourseIdInOrderByCreatedAtDesc(courseIds).stream().map(a -> toResponse(a, role)).toList();
    }

    @Transactional
    public AppealDtos.AppealResponse resolve(UUID appealId, UUID userId, String role, AppealDtos.ResolveRequest req) {
        GradeAppeal ap = appeals.findByIdForUpdate(appealId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Appeal not found"));
        UUID firstGrader = originalGraderOf(ap);
        UUID subjectId = ap.getEnrollment().getCourse().getSubject().getId();
        List<CourseInstructor> subjectInstructors = courseInstructors.findByCourse_Subject_Id(subjectId);
        boolean otherInstructorExists = subjectInstructors.stream()
                .anyMatch(ci -> !ci.getInstructor().getId().equals(firstGrader));
        boolean subjectInstructor = "INSTRUCTOR".equals(role) && subjectInstructors.stream()
                .anyMatch(ci -> ci.getInstructor().getId().equals(userId));
        boolean adminFallback = false;
        boolean allowed;
        if (subjectInstructor) {
            allowed = !userId.equals(firstGrader);
            if (!allowed) {
                throw new BusinessException(ErrorCode.FORBIDDEN, otherInstructorExists
                        ? "Bạn là người chấm lần đầu — phúc khảo phải do giảng viên khác cùng môn học xử lý"
                        : "Bạn là giảng viên duy nhất của môn học này và là người chấm lần đầu — chỉ Quản trị viên mới được xử lý fallback");
            }
        } else if ("ADMIN".equals(role)) {
            User actor = users.findById(userId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
            if (!actor.isRootAdmin()) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ Root Admin mới được xử lý phúc khảo ngoại lệ cuối cùng");
            }
            allowed = !otherInstructorExists;
            adminFallback = allowed;
            if (!allowed) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "Môn học vẫn còn giảng viên độc lập khác — Root Admin không được xử lý phúc khảo");
            }
        } else {
            allowed = false;
        }
        if (!allowed) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên độc lập cùng môn học (hoặc Admin khi chỉ có 1 GV) mới được xử lý phúc khảo");
        }
        if (!"OPEN".equals(ap.getStatus())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Appeal was already resolved");
        }
        if (req.response() == null || req.response().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Vui lòng nhập phản hồi cho học sinh");
        }
        ScoreChange change = null;
        if (req.accepted() && req.newScore() != null) {
            if (req.newScore().signum() < 0) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Điểm mới không được âm");
            }
            change = applyNewScore(ap, req.newScore(), userId);
        }
        ap.setStatus(req.accepted() ? "ACCEPTED" : "REJECTED");
        ap.setResponse(req.response().trim());
        ap.setResolvedBy(users.getReferenceById(userId));
        ap.setResolvedAt(Instant.now());
        appeals.save(ap);

        var auditMeta = new java.util.LinkedHashMap<String, Object>();
        auditMeta.put("role", role);
        auditMeta.put("accepted", req.accepted());
        auditMeta.put("adminFallback", adminFallback);
        if (adminFallback) {
            auditMeta.put("severity", "HIGH");
            auditMeta.put("rootAdminFallback", true);
        }
        if (change != null) {
            auditMeta.put("oldScore", String.valueOf(change.oldScore()));
            auditMeta.put("newScore", String.valueOf(change.newScore()));
            auditMeta.put("deltaPercent", String.valueOf(change.deltaPercent()));
        }
        audit.record(userId, adminFallback ? "APPEAL_RESOLVE_ADMIN_FALLBACK" : "APPEAL_RESOLVE", "APPEAL", ap.getId(), auditMeta);

        if (change != null && change.deltaPercent() > 15.0) {
            for (User admin : users.findByRole(com.oep.coremodel.enums.UserRole.ADMIN)) {
                notifications.send(admin.getId(), "APPEAL_HIGH_DELTA",
                        "Cảnh báo chênh lệch điểm phúc khảo > 15%",
                        "Phúc khảo \"" + ap.getTargetTitle() + "\" thay đổi " + String.format("%.1f%%", change.deltaPercent())
                                + " (" + change.oldScore() + " → " + change.newScore() + ")",
                        "appeal-delta:" + ap.getId() + ":" + admin.getId(), ap.getCourseId());
            }
        }

        String scoreNote = change == null ? "" : change.note();
        notifications.send(ap.getEnrollment().getStudent().getId(), "APPEAL_RESOLVED", "Kết quả phúc khảo — " + ap.getTargetTitle(),
                (req.accepted() ? "Được chấp nhận" : "Không được chấp nhận") + scoreNote + ". Phản hồi: " + ap.getResponse(),
                "appeal-resolved:" + ap.getId(), ap.getCourseId());
        return toResponse(ap, role);
    }

    private record ScoreChange(BigDecimal oldScore, BigDecimal newScore, double deltaPercent, String note) {}

    private void requireWithinWindow(Instant publishedAt) {
        if (publishedAt != null && Instant.now().isAfter(publishedAt.plus(APPEAL_WINDOW))) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Đã quá thời hạn phúc khảo (7 ngày kể từ khi có điểm)");
        }
    }

    private UUID originalGraderOf(GradeAppeal ap) {
        if (SUBMISSION.equals(ap.getTargetType())) {
            return grades.findBySubmission_Id(ap.getTargetId()).map(g -> g.getGradedBy().getId()).orElse(null);
        }
        UUID adjustedBy = quizResults.findByAttempt_Id(ap.getTargetId())
                .map(QuizResult::getAdjustedBy).map(User::getId).orElse(null);
        if (adjustedBy != null) return adjustedBy;
        return quizAnswers.findByAttempt_Id(ap.getTargetId()).stream()
                .map(com.oep.coremodel.entity.quiz.QuizAnswer::getGradedBy)
                .filter(java.util.Objects::nonNull)
                .map(User::getId)
                .findFirst()
                .orElse(null);
    }

    private ScoreChange applyNewScore(GradeAppeal ap, BigDecimal newScore, UUID userId) {
        if (SUBMISSION.equals(ap.getTargetType())) {
            AssignmentSubmission s = submissions.findByIdForUpdate(ap.getTargetId()).orElseThrow();
            Assignment a = s.getAssignment();
            if (newScore.compareTo(a.getMaxScore()) > 0) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Score exceeds the maximum (" + a.getMaxScore() + ")");
            }
            AssignmentGrade g = grades.findBySubmission_Id(s.getId()).orElseThrow();
            BigDecimal oldScore = g.getScore();
            g.setPreviousScore(oldScore);
            g.setRegradedAt(Instant.now());
            g.setRegradeReason("Phúc khảo");
            g.setScore(newScore);
            g.setGradedBy(users.getReferenceById(userId));
            grades.save(g);
            if (s.getStatus() == AssignmentStatus.PENDING_REGRADE) {
                s.setStatus(AssignmentStatus.GRADED);
                submissions.save(s);
            }
            double delta = a.getMaxScore().signum() > 0
                    ? newScore.subtract(oldScore).abs().doubleValue() * 100.0 / a.getMaxScore().doubleValue()
                    : 0.0;
            String note = " — điểm mới " + newScore.stripTrailingZeros().toPlainString() + "/" + a.getMaxScore().stripTrailingZeros().toPlainString();
            return new ScoreChange(oldScore, newScore, delta, note);
        }
        QuizAttempt at = attempts.findById(ap.getTargetId()).orElseThrow();
        Quiz quiz = at.getQuiz();
        BigDecimal max = quizQuestions.findByQuiz_IdOrderByPositionAsc(quiz.getId()).stream()
                .map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (newScore.compareTo(max) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Score exceeds the quiz maximum (" + max + ")");
        }
        QuizResult r = quizResults.findByAttempt_Id(at.getId()).orElseThrow();
        BigDecimal oldScore = r.getFinalScore();
        r.setFinalScore(newScore);
        r.setAdjustedBy(users.getReferenceById(userId));
        r.setAdjustmentReason("Phúc khảo");
        quizResults.save(r);
        double delta = max.signum() > 0
                ? newScore.subtract(oldScore).abs().doubleValue() * 100.0 / max.doubleValue()
                : 0.0;
        String note = " — điểm mới " + newScore.stripTrailingZeros().toPlainString() + "/" + max.stripTrailingZeros().toPlainString();
        return new ScoreChange(oldScore, newScore, delta, note);
    }

    private AppealDtos.AppealResponse toResponse(GradeAppeal a, String viewerRole) {
        User st = a.getEnrollment().getStudent();
        boolean blind = SUBMISSION.equals(a.getTargetType())
                ? submissions.findById(a.getTargetId()).map(s -> s.getAssignment().isBlindGrading()).orElse(true)
                : true;
        var masked = BlindGradingHelper.mask(blind, viewerRole, a.getId(), nameOf(st), st.getEmail());
        return new AppealDtos.AppealResponse(a.getId(), a.getTargetType(), a.getTargetId(), a.getTargetTitle(), a.getCourseId(),
                a.getEnrollment().getCourse().getTitle(), masked.displayName(), masked.email(), a.getReason(), a.getStatus(), a.getResponse(),
                a.getCreatedAt(), a.getResolvedAt(), masked.anonymous());
    }

    private String nameOf(User u) {
        return userProfiles.findById(u.getId()).map(UserProfile::getFullName).orElse(u.getEmail());
    }
}
