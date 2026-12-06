package com.oep.assessment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.assessment.dto.AppealDtos;
import com.oep.assessment.repository.AssignmentGradeRepository;
import com.oep.assessment.repository.AssignmentSubmissionRepository;
import com.oep.assessment.repository.CourseInstructorRepository;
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
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.UserRole;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/** Grade appeals (phúc khảo): a student contests a graded assignment or a quiz attempt; staff accept (optionally re-scoring) or reject. */
@Service
@RequiredArgsConstructor
public class AppealService {

    private static final String SUBMISSION = "ASSIGNMENT_SUBMISSION";
    private static final String ATTEMPT = "QUIZ_ATTEMPT";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal HIGH_DELTA_THRESHOLD = BigDecimal.valueOf(15);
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
    private final CourseInstructorRepository courseInstructors;
    private final UserRepository users;
    private final UserProfileRepository userProfiles;
    private final NotificationPublisher notifications;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager em;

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
        UUID subjectId = enrollment.getCourse().getSubject().getId();
        UUID firstGrader = originalGraderOf(saved);

        List<User> recipients = courseInstructors.findByCourse_Subject_Id(subjectId).stream()
                .map(CourseInstructor::getInstructor)
                .filter(u -> !u.getId().equals(firstGrader))
                .filter(u -> u.getAccountStatus() == AccountStatus.ACTIVE)
                .collect(Collectors.toMap(User::getId, u -> u, (x, y) -> x, LinkedHashMap::new))
                .values().stream().toList();
        if (recipients.isEmpty()) {
            recipients = users.findByRole(UserRole.ADMIN).stream()
                    .filter(u -> u.isRootAdmin() && u.getAccountStatus() == AccountStatus.ACTIVE)
                    .toList();
        }
        for (User recipient : recipients) {
            notifications.send(recipient.getId(), "APPEAL_CREATED",
                    "Yêu cầu phúc khảo mới — " + enrollment.getCourse().getTitle(),
                    who + " đề nghị xem lại điểm \"" + title + "\"",
                    "appeal-new:" + saved.getId() + ":" + recipient.getId(),
                    ap.getCourseId());
        }
        audit.record(studentId, "APPEAL_CREATE", "APPEAL", saved.getId(), null);
        return toResponse(saved, "STUDENT", false, null, false);
    }

    @Transactional(readOnly = true)
    public List<AppealDtos.AppealResponse> mine(UUID studentId) {
        return appeals.findByEnrollment_Student_IdOrderByCreatedAtDesc(studentId).stream()
                .map(a -> toStudentOrHistoryResponse(a, "STUDENT", false))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AppealDtos.AppealResponse> forStaff(UUID userId, String role) {
        if ("ADMIN".equals(role)) {
            User actor = users.findById(userId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "User not found"));
            boolean isRootAdmin = actor.isRootAdmin();
            return appeals.findAllByOrderByCreatedAtDesc().stream()
                    .map(a -> toStaffResponse(a, role, userId, isRootAdmin))
                    .toList();
        }
        List<UUID> subjectIds = courseInstructors.findByInstructor_Id(userId).stream()
                .map(ci -> ci.getCourse().getSubject().getId())
                .distinct()
                .toList();
        if (subjectIds.isEmpty()) {
            return List.of();
        }
        return appeals.findBySubjectIdsOrderByCreatedAtDesc(subjectIds).stream()
                .map(a -> toStaffResponse(a, role, userId, false))
                .toList();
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

        var auditMeta = new LinkedHashMap<String, Object>();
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
            auditMeta.put("deltaPercent", change.deltaPercent().toPlainString());
            auditMeta.put("highDeltaAlert", change.highDelta());
        }
        audit.record(userId, adminFallback ? "APPEAL_RESOLVE_ADMIN_FALLBACK" : "APPEAL_RESOLVE", "APPEAL", ap.getId(), auditMeta);

        if (change != null && change.highDelta()) {
            for (User admin : users.findByRole(UserRole.ADMIN)) {
                notifications.send(admin.getId(), "APPEAL_HIGH_DELTA",
                        "Cảnh báo chênh lệch điểm phúc khảo > 15%",
                        "Phúc khảo \"" + ap.getTargetTitle() + "\" thay đổi "
                                + change.deltaPercent().setScale(1, RoundingMode.HALF_UP) + "%"
                                + " (" + change.oldScore() + " → " + change.newScore() + ")",
                        "appeal-delta:" + ap.getId() + ":" + admin.getId(), ap.getCourseId());
            }
        }

        String scoreNote = change == null ? "" : change.note();
        notifications.send(ap.getEnrollment().getStudent().getId(), "APPEAL_RESOLVED", "Kết quả phúc khảo — " + ap.getTargetTitle(),
                (req.accepted() ? "Được chấp nhận" : "Không được chấp nhận") + scoreNote + ". Phản hồi: " + ap.getResponse(),
                "appeal-resolved:" + ap.getId(), ap.getCourseId());
        return toResponse(
                ap,
                role,
                false,
                change != null ? change.deltaPercent() : null,
                change != null && change.highDelta());
    }

    private record ScoreChange(BigDecimal oldScore, BigDecimal newScore, BigDecimal deltaPercent, boolean highDelta, String note) {}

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
                .filter(Objects::nonNull)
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
            return buildScoreChange(oldScore, newScore, a.getMaxScore());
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
        return buildScoreChange(oldScore, newScore, max);
    }

    private static ScoreChange buildScoreChange(BigDecimal oldScore, BigDecimal newScore, BigDecimal max) {
        BigDecimal diff = newScore.subtract(oldScore).abs();
        boolean highDelta = max != null && max.signum() > 0
                && diff.multiply(HUNDRED).compareTo(max.multiply(HIGH_DELTA_THRESHOLD)) > 0;
        BigDecimal deltaPercent = (max != null && max.signum() > 0)
                ? diff.multiply(HUNDRED).divide(max, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        String maxLabel = max == null ? "0" : max.stripTrailingZeros().toPlainString();
        String note = " — điểm mới " + newScore.stripTrailingZeros().toPlainString() + "/" + maxLabel;
        return new ScoreChange(oldScore, newScore, deltaPercent, highDelta, note);
    }

    private AppealDtos.AppealResponse toStaffResponse(GradeAppeal a, String viewerRole, UUID userId, boolean isRootAdmin) {
        boolean canResolve = false;
        if ("OPEN".equals(a.getStatus())) {
            UUID firstGrader = originalGraderOf(a);
            if ("ADMIN".equals(viewerRole)) {
                UUID subjectId = a.getEnrollment().getCourse().getSubject().getId();
                boolean otherInstructorExists = courseInstructors.findByCourse_Subject_Id(subjectId).stream()
                        .anyMatch(ci -> !ci.getInstructor().getId().equals(firstGrader));
                canResolve = isRootAdmin && !otherInstructorExists;
            } else if ("INSTRUCTOR".equals(viewerRole)) {
                canResolve = !Objects.equals(firstGrader, userId);
            }
        }
        return toStudentOrHistoryResponse(a, viewerRole, canResolve);
    }

    private AppealDtos.AppealResponse toStudentOrHistoryResponse(GradeAppeal a, String viewerRole, boolean canResolve) {
        BigDecimal deltaPercent = null;
        boolean highDeltaAlert = false;
        if ("ACCEPTED".equals(a.getStatus())) {
            DeltaSnapshot snapshot = readDeltaFromAudit(a.getId());
            if (snapshot != null) {
                deltaPercent = snapshot.deltaPercent();
                highDeltaAlert = snapshot.highDeltaAlert();
            }
        }
        return toResponse(a, viewerRole, canResolve, deltaPercent, highDeltaAlert);
    }

    private record DeltaSnapshot(BigDecimal deltaPercent, boolean highDeltaAlert) {}

    private DeltaSnapshot readDeltaFromAudit(UUID appealId) {
        List<String> metas = em.createQuery(
                        "select al.metadata from AuditLog al "
                                + "where al.targetType = 'APPEAL' and al.targetId = :id "
                                + "and al.action in ('APPEAL_RESOLVE', 'APPEAL_RESOLVE_ADMIN_FALLBACK') "
                                + "order by al.createdAt desc",
                        String.class)
                .setParameter("id", appealId)
                .setMaxResults(1)
                .getResultList();
        if (metas.isEmpty() || metas.getFirst() == null) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(metas.getFirst());
            if (!node.hasNonNull("deltaPercent")) {
                return null;
            }
            BigDecimal delta = new BigDecimal(node.get("deltaPercent").asText());
            boolean highDelta = node.has("highDeltaAlert")
                    ? node.get("highDeltaAlert").asBoolean()
                    : delta.compareTo(HIGH_DELTA_THRESHOLD) > 0;
            return new DeltaSnapshot(delta, highDelta);
        } catch (Exception ignored) {
            return null;
        }
    }

    private AppealDtos.AppealResponse toResponse(
            GradeAppeal a,
            String viewerRole,
            boolean canResolve,
            BigDecimal deltaPercent,
            boolean highDeltaAlert) {
        User st = a.getEnrollment().getStudent();
        boolean blind = SUBMISSION.equals(a.getTargetType())
                ? submissions.findById(a.getTargetId()).map(s -> s.getAssignment().isBlindGrading()).orElse(true)
                : true;
        var masked = BlindGradingHelper.mask(blind, viewerRole, a.getId(), nameOf(st), st.getEmail());
        return new AppealDtos.AppealResponse(
                a.getId(),
                a.getTargetType(),
                a.getTargetId(),
                a.getTargetTitle(),
                a.getCourseId(),
                a.getEnrollment().getCourse().getTitle(),
                masked.displayName(),
                masked.email(),
                a.getReason(),
                a.getStatus(),
                a.getResponse(),
                a.getCreatedAt(),
                a.getResolvedAt(),
                masked.anonymous(),
                deltaPercent,
                highDeltaAlert,
                canResolve);
    }

    private String nameOf(User u) {
        return userProfiles.findById(u.getId()).map(UserProfile::getFullName).orElse(u.getEmail());
    }
}
