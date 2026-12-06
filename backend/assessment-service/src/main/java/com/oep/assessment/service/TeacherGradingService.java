package com.oep.assessment.service;

import com.oep.assessment.dto.ClaimSubmissionResponse;
import com.oep.assessment.dto.GradeRubricScoreItem;
import com.oep.assessment.dto.GradeSubmissionRequest;
import com.oep.assessment.dto.LockTokenRequest;
import com.oep.assessment.dto.SubmissionFileResponse;
import com.oep.assessment.dto.SubmissionForGradingResponse;
import com.oep.assessment.dto.TeacherAssignmentResponse;
import com.oep.assessment.repository.AssignmentGradeRepository;
import com.oep.assessment.repository.AssignmentGradeRubricScoreRepository;
import com.oep.assessment.repository.AssignmentRepository;
import com.oep.assessment.repository.AssignmentRubricCriterionRepository;
import com.oep.assessment.repository.AssignmentSubmissionRepository;
import com.oep.assessment.repository.CourseInstructorRepository;
import com.oep.assessment.repository.SubmissionFileRepository;
import com.oep.assessment.repository.UserProfileRepository;
import com.oep.assessment.repository.UserRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentGrade;
import com.oep.coremodel.entity.assignment.AssignmentGradeRubricScore;
import com.oep.coremodel.entity.assignment.AssignmentRubricCriterion;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.event.NotificationRequestedEvent;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Only a teacher assigned to the assignment's course may claim/see/grade its submissions. */
@Service
@RequiredArgsConstructor
public class TeacherGradingService {

    public static final Duration CLAIM_LEASE_DURATION = Duration.ofMinutes(30);

    private final AuditTrail audit;
    private final AssignmentRepository assignments;
    private final AssignmentSubmissionRepository submissions;
    private final SubmissionFileRepository submissionFiles;
    private final AssignmentGradeRepository assignmentGrades;
    private final AssignmentGradeRubricScoreRepository gradeRubricScores;
    private final AssignmentRubricCriterionRepository rubricCriteria;
    private final CourseInstructorRepository courseInstructors;
    private final UserRepository users;
    private final UserProfileRepository userProfiles;
    private final NotificationPublisher notificationPublisher;

    @Transactional(readOnly = true)
    public List<TeacherAssignmentResponse> listAssignmentsForCourse(UUID courseId, UUID instructorId) {
        requireAssignedInstructor(courseId, instructorId);
        return assignments.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .map(a -> new TeacherAssignmentResponse(a.getId(), a.getTitle(), a.getInstructions(), a.getDeadline(),
                        a.getMaxScore(), submissions.findByAssignment_IdOrderBySubmittedAtDesc(a.getId()).size()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SubmissionForGradingResponse> listSubmissions(UUID assignmentId, UUID instructorId) {
        Assignment assignment = findAssignment(assignmentId);
        requireAssignedInstructor(assignment.getCourse().getId(), instructorId);
        Instant now = Instant.now();
        return submissions.findByAssignment_IdOrderBySubmittedAtDesc(assignmentId).stream()
                .map(s -> toResponse(s, now))
                .toList();
    }

    @Transactional
    public ClaimSubmissionResponse claim(UUID submissionId, UUID instructorId, String role) {
        if (!"INSTRUCTOR".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên được phân công mới được nhận chấm bài");
        }
        AssignmentSubmission existing = submissions.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        requireAssignedInstructor(existing.getAssignment().getCourse().getId(), instructorId);

        Instant now = Instant.now();
        Instant exp = now.plus(CLAIM_LEASE_DURATION);
        UUID token = UUID.randomUUID();
        int updated = submissions.atomicClaim(submissionId, instructorId, now, exp, token);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.SUBMISSION_CLAIMED,
                    "Bài nộp đã được giảng viên khác nhận chấm hoặc không ở trạng thái chờ chấm");
        }
        AssignmentSubmission claimed = submissions.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        return new ClaimSubmissionResponse(
                claimed.getId(),
                instructorId,
                claimed.getClaimedAt(),
                claimed.getClaimExpiresAt(),
                claimed.getLockToken(),
                claimed.getVersion());
    }

    @Transactional
    public ClaimSubmissionResponse heartbeat(UUID submissionId, UUID instructorId, String role, LockTokenRequest request) {
        if (!"INSTRUCTOR".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên được phân công mới được gia hạn khóa chấm");
        }
        AssignmentSubmission existing = submissions.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        requireAssignedInstructor(existing.getAssignment().getCourse().getId(), instructorId);

        if (request == null || request.lockToken() == null) {
            throw new BusinessException(ErrorCode.CLAIM_LOCK_MISMATCH, "Thiếu lockToken gia hạn khóa chấm bài");
        }
        Instant now = Instant.now();
        Instant exp = now.plus(CLAIM_LEASE_DURATION);
        int updated = submissions.atomicExtendClaim(submissionId, instructorId, request.lockToken(), now, exp);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.CLAIM_LOCK_MISMATCH, "Khóa chấm bài không hợp lệ hoặc đã hết hạn");
        }
        AssignmentSubmission extended = submissions.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        return new ClaimSubmissionResponse(
                extended.getId(),
                instructorId,
                extended.getClaimedAt(),
                extended.getClaimExpiresAt(),
                extended.getLockToken(),
                extended.getVersion());
    }

    @Transactional
    public SubmissionForGradingResponse release(UUID submissionId, UUID instructorId, String role, LockTokenRequest request) {
        if (!"INSTRUCTOR".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên được phân công mới được hủy khóa chấm");
        }
        AssignmentSubmission submission = submissions.findByIdForUpdate(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        requireAssignedInstructor(submission.getAssignment().getCourse().getId(), instructorId);

        if (submission.getStatus() != AssignmentStatus.CLAIMED) {
            throw new BusinessException(ErrorCode.CLAIM_LOCK_MISMATCH, "Bài nộp hiện không có khóa chấm");
        }
        Instant now = Instant.now();
        boolean expired = !submission.isClaimActive(now);
        UUID token = request == null ? null : request.lockToken();
        boolean ownerMatches = submission.getClaimedBy() != null
                && submission.getClaimedBy().getId().equals(instructorId)
                && Objects.equals(token, submission.getLockToken());
        if (!ownerMatches && !expired) {
            throw new BusinessException(ErrorCode.CLAIM_LOCK_MISMATCH, "Bạn không giữ khóa chấm bài này");
        }

        clearClaimFields(submission);
        boolean hasGrade = assignmentGrades.findBySubmission_Id(submissionId).isPresent();
        submission.setStatus(hasGrade ? AssignmentStatus.PENDING_REGRADE : AssignmentStatus.SUBMITTED);
        submission = submissions.saveAndFlush(submission);
        return toResponse(submission, now);
    }

    @Transactional
    public SubmissionForGradingResponse grade(UUID submissionId, UUID instructorId, String role, GradeSubmissionRequest request) {
        if (!"INSTRUCTOR".equals(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ giảng viên được phân công mới được chấm bài");
        }
        AssignmentSubmission submission = submissions.findByIdForUpdate(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        Assignment assignment = submission.getAssignment();
        requireAssignedInstructor(assignment.getCourse().getId(), instructorId);

        Instant now = Instant.now();
        if (submission.isClaimActive(now)) {
            if (submission.getClaimedBy() == null
                    || !submission.getClaimedBy().getId().equals(instructorId)
                    || !Objects.equals(request.lockToken(), submission.getLockToken())) {
                throw new BusinessException(ErrorCode.CLAIM_LOCK_MISMATCH,
                        "Bài nộp đang được giữ khóa chấm — vui lòng nhận chấm hoặc kiểm tra lockToken");
            }
        }
        if (request.version() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Thiếu phiên bản bài nộp (version)");
        }
        if (request.version() != submission.getVersion()) {
            throw new BusinessException(ErrorCode.STALE_VERSION,
                    "Bài này vừa được giảng viên khác chấm hoặc học sinh vừa nộp lại. Hãy tải lại danh sách rồi chấm lại.");
        }
        if (request.score().compareTo(assignment.getMaxScore()) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Điểm (" + request.score() + ") vượt quá điểm tối đa (" + assignment.getMaxScore() + ")");
        }

        List<GradeRubricScoreItem> validatedRubric = validateRubricScores(assignment, request.rubricScores());

        Optional<AssignmentGrade> existing = assignmentGrades.findBySubmission_Id(submissionId);
        AssignmentGrade grade = existing.orElseGet(AssignmentGrade::new);
        if (existing.isPresent()) {
            grade.setPreviousScore(existing.get().getScore());
            grade.setRegradedAt(now);
        }
        grade.setSubmission(submission);
        grade.setScore(request.score());
        grade.setFeedback(request.feedback());
        grade.setGradedBy(users.getReferenceById(instructorId));
        grade.setGradedAt(now);
        AssignmentGrade saved = assignmentGrades.saveAndFlush(grade);

        if (validatedRubric != null) {
            gradeRubricScores.deleteByGrade_Id(saved.getId());
            gradeRubricScores.flush();
            List<AssignmentGradeRubricScore> toSave = new ArrayList<>(validatedRubric.size());
            for (int i = 0; i < validatedRubric.size(); i++) {
                GradeRubricScoreItem item = validatedRubric.get(i);
                AssignmentGradeRubricScore row = new AssignmentGradeRubricScore();
                row.setGrade(saved);
                row.setCriterionId(item.criterionId());
                row.setCriterionTitle(item.criterionTitle());
                row.setMaxPoints(item.maxPoints());
                row.setAwardedPoints(item.awardedPoints());
                row.setComment(item.comment());
                row.setPosition(item.position() != null ? item.position() : i);
                toSave.add(row);
            }
            if (!toSave.isEmpty()) {
                gradeRubricScores.saveAll(toSave);
            }
        }

        clearClaimFields(submission);
        submission.setStatus(AssignmentStatus.GRADED);
        submission = submissions.saveAndFlush(submission);

        audit.record(instructorId, existing.isPresent() ? "ASSIGNMENT_REGRADE" : "ASSIGNMENT_GRADE", "SUBMISSION", submissionId,
                java.util.Map.of("score", String.valueOf(request.score())));
        notifyStudent(submission, saved);
        return toResponse(submission, now);
    }

    private List<GradeRubricScoreItem> validateRubricScores(Assignment assignment, List<GradeRubricScoreItem> items) {
        if (items == null) {
            return null;
        }
        List<GradeRubricScoreItem> normalized = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            GradeRubricScoreItem item = items.get(i);
            String title = item.criterionTitle();
            BigDecimal maxPoints = item.maxPoints();
            if (item.criterionId() != null) {
                Optional<AssignmentRubricCriterion> criterionOpt = rubricCriteria.findById(item.criterionId());
                if (criterionOpt.isPresent()) {
                    AssignmentRubricCriterion criterion = criterionOpt.get();
                    if (!criterion.getAssignment().getId().equals(assignment.getId())) {
                        throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                                "Tiêu chí rubric không thuộc bài tập này");
                    }
                    if (title == null || title.isBlank()) {
                        title = criterion.getTitle();
                    }
                    if (maxPoints == null) {
                        maxPoints = criterion.getMaxPoints();
                    }
                }
            }
            if (title == null || title.isBlank() || maxPoints == null || item.awardedPoints() == null) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Thiếu thông tin điểm tiêu chí rubric");
            }
            if (item.awardedPoints().signum() < 0 || item.awardedPoints().compareTo(maxPoints) > 0) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                        "Điểm tiêu chí \"" + title + "\" phải nằm trong khoảng 0 đến " + maxPoints);
            }
            normalized.add(new GradeRubricScoreItem(
                    item.criterionId(),
                    title.trim(),
                    maxPoints,
                    item.awardedPoints(),
                    item.comment(),
                    item.position() != null ? item.position() : i));
        }
        return normalized;
    }

    private static void clearClaimFields(AssignmentSubmission submission) {
        submission.setClaimedBy(null);
        submission.setClaimedAt(null);
        submission.setClaimExpiresAt(null);
        submission.setLockToken(null);
    }

    private void notifyStudent(AssignmentSubmission submission, AssignmentGrade grade) {
        Assignment assignment = submission.getAssignment();
        UUID studentId = submission.getEnrollment().getStudent().getId();
        String courseTitle = assignment.getCourse().getTitle();
        String message = "Bài tập \"" + assignment.getTitle() + "\" đã được chấm: "
                + grade.getScore().stripTrailingZeros().toPlainString() + "/" + assignment.getMaxScore().stripTrailingZeros().toPlainString() + " điểm";

        NotificationRequestedEvent event = new NotificationRequestedEvent(
                studentId, "ASSIGNMENT_GRADED", "Bài tập đã được chấm — " + courseTitle, message,
                "assignment-graded:" + grade.getId() + ":" + grade.getGradedAt().toEpochMilli(),
                "COURSE", assignment.getCourse().getId(), Instant.now());
        notificationPublisher.publish(event);
    }

    private void requireAssignedInstructor(UUID courseId, UUID instructorId) {
        if (!courseInstructors.existsByCourse_IdAndInstructor_Id(courseId, instructorId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "You are not assigned to this course");
        }
    }

    private Assignment findAssignment(UUID assignmentId) {
        return assignments.findById(assignmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Assignment not found"));
    }

    private SubmissionForGradingResponse toResponse(AssignmentSubmission submission, Instant now) {
        User student = submission.getEnrollment().getStudent();
        String name = userProfiles.findById(student.getId()).map(UserProfile::getFullName).orElse(student.getEmail());
        List<SubmissionFileResponse> files = submissionFiles.findBySubmission_Id(submission.getId()).stream()
                .map(SubmissionFileResponse::from)
                .toList();
        Optional<AssignmentGrade> grade = assignmentGrades.findBySubmission_Id(submission.getId());
        List<GradeRubricScoreItem> rubricScoreItems = grade
                .map(g -> gradeRubricScores.findByGrade_IdOrderByPositionAsc(g.getId()).stream()
                        .map(GradeRubricScoreItem::from)
                        .toList())
                .orElse(List.of());
        boolean blind = submission.getAssignment().isBlindGrading();
        String shownName = blind ? "Học viên ẩn danh #" + submission.getId().toString().substring(0, 4).toUpperCase() : name;

        boolean claimActive = submission.isClaimActive(now) && submission.getClaimedBy() != null;
        UUID claimedBy = claimActive ? submission.getClaimedBy().getId() : null;
        String claimedByName = claimActive
                ? userProfiles.findById(claimedBy).map(UserProfile::getFullName).orElse(submission.getClaimedBy().getEmail())
                : null;
        Instant claimedAt = claimActive ? submission.getClaimedAt() : null;
        Instant claimExpiresAt = claimActive ? submission.getClaimExpiresAt() : null;
        AssignmentStatus effectiveStatus = (submission.getStatus() == AssignmentStatus.CLAIMED && !claimActive)
                ? (grade.isPresent() ? AssignmentStatus.PENDING_REGRADE : AssignmentStatus.SUBMITTED)
                : submission.getStatus();

        return new SubmissionForGradingResponse(
                submission.getId(),
                blind ? null : student.getId(),
                shownName,
                blind ? null : student.getEmail(),
                submission.getTextContent(),
                submission.getSubmissionCount(),
                effectiveStatus,
                submission.getSubmittedAt(),
                submission.isLate(),
                files,
                grade.map(AssignmentGrade::getScore).orElse(null),
                grade.map(AssignmentGrade::getFeedback).orElse(null),
                submission.getVersion(),
                blind,
                claimedBy,
                claimedByName,
                claimedAt,
                claimExpiresAt,
                rubricScoreItems);
    }
}
