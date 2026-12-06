package com.oep.assessment.service;

import com.oep.assessment.dto.CompleteFileUploadRequest;
import com.oep.assessment.dto.GradeRubricScoreItem;
import com.oep.assessment.dto.MySubmissionResponse;
import com.oep.assessment.dto.RequestFileUploadRequest;
import com.oep.assessment.dto.StudentAssignmentResponse;
import com.oep.assessment.dto.SubmissionFileResponse;
import com.oep.assessment.dto.UploadUrlResponse;
import com.oep.assessment.repository.AssignmentGradeRepository;
import com.oep.assessment.repository.AssignmentGradeRubricScoreRepository;
import com.oep.assessment.repository.AssignmentRepository;
import com.oep.assessment.repository.AssignmentSubmissionRepository;
import com.oep.assessment.repository.CourseInstructorRepository;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.GradeAppealRepository;
import com.oep.assessment.repository.SubmissionFileRepository;
import com.oep.assessment.repository.UserProfileRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentGrade;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.assignment.SubmissionFile;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Each student has at most one AssignmentSubmission row per assignment; resubmitting updates it, capped by maxSubmissions. */
@Service
@RequiredArgsConstructor
public class AssignmentSubmissionService {

    private static final String APPEAL_TARGET_SUBMISSION = "ASSIGNMENT_SUBMISSION";

    private final AuditTrail audit;
    private final AssignmentRepository assignments;
    private final AssignmentSubmissionRepository submissions;
    private final SubmissionFileRepository submissionFiles;
    private final AssignmentGradeRepository assignmentGrades;
    private final AssignmentGradeRubricScoreRepository gradeRubricScores;
    private final GradeAppealRepository appeals;
    private final EnrollmentRepository enrollments;
    private final StorageService storageService;
    private final EssayDocumentValidator essayDocumentValidator;
    private final NotificationPublisher notifications;
    private final CourseInstructorRepository courseInstructors;
    private final UserProfileRepository userProfiles;
    private final PlatformTransactionManager txManager;

    private record UploadCompletionContext(UUID fileId, String objectKey, String fileName, UUID submissionId) {}

    @Transactional(readOnly = true)
    public List<StudentAssignmentResponse> listForCourse(UUID courseId, UUID studentId) {
        Enrollment enrollment = requireReadableEnrollment(courseId, studentId);
        return assignments.findByCourse_IdOrderByCreatedAtDesc(courseId).stream()
                .map(assignment -> toResponse(assignment, enrollment))
                .toList();
    }

    @Transactional
    public Optional<MySubmissionResponse> getMySubmission(UUID assignmentId, UUID studentId) {
        Assignment assignment = findAssignment(assignmentId);
        Enrollment enrollment = requireReadableEnrollment(assignment.getCourse().getId(), studentId);
        Instant now = Instant.now();
        return submissions.findByAssignment_IdAndEnrollment_Id(assignmentId, enrollment.getId())
                .map(sub -> {
                    if (clearExpiredClaimIfNeeded(sub, now)) {
                        sub = submissions.save(sub);
                    }
                    return toSubmissionResponse(sub, now);
                });
    }

    @Transactional
    public MySubmissionResponse submitText(UUID assignmentId, UUID studentId, String textContent) {
        Assignment assignment = findAssignment(assignmentId);
        Enrollment enrollment = requireActiveEnrollment(assignment.getCourse().getId(), studentId);
        CoursePhaseGuard.requireOpen(assignment.getCourse());

        if (textContent != null && !textContent.isBlank() && !assignment.isAllowText()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "This assignment does not accept text submissions");
        }
        if (assignment.isAllowText() && !assignment.isAllowFiles() && (textContent == null || textContent.isBlank())) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Vui lòng nhập nội dung bài làm");
        }

        Instant now = Instant.now();
        boolean late = assignment.getDeadline() != null && now.isAfter(assignment.getDeadline());
        if (late && !assignment.isAllowLateSubmission()) {
            throw new BusinessException(ErrorCode.LATE_SUBMISSION_NOT_ALLOWED, "The deadline for this assignment has passed");
        }

        AssignmentSubmission submission = submissions.findByAssignment_IdAndEnrollment_Id(assignmentId, enrollment.getId())
                .orElse(null);
        if (submission == null) {
            submission = new AssignmentSubmission();
            submission.setAssignment(assignment);
            submission.setEnrollment(enrollment);
            submission.setSubmissionCount(1);
        } else {
            clearExpiredClaimIfNeeded(submission, now);
            assertResubmissionAllowed(submission, now);
            if (submission.getSubmissionCount() >= assignment.getMaxSubmissions()) {
                throw new BusinessException(ErrorCode.MAX_SUBMISSIONS_REACHED, "No submissions left for this assignment");
            }
            submission.setSubmissionCount(submission.getSubmissionCount() + 1);
        }
        boolean regrade = submission.getStatus() == AssignmentStatus.GRADED
                || (submission.getId() != null && assignmentGrades.findBySubmission_Id(submission.getId()).isPresent());
        submission.setTextContent(textContent);
        submission.setSubmittedAt(now);
        submission.setLate(late);
        submission.setStatus(regrade ? AssignmentStatus.PENDING_REGRADE : AssignmentStatus.SUBMITTED);
        submission = submissions.save(submission);
        audit.record(studentId, regrade ? "ASSIGNMENT_RESUBMIT" : "ASSIGNMENT_SUBMIT", "ASSIGNMENT", assignment.getId(), java.util.Map.of("late", late));
        notifyInstructors(assignment, enrollment, submission);
        return toSubmissionResponse(submission, now);
    }

    @Transactional
    public UploadUrlResponse requestFileUploadUrl(UUID submissionId, UUID studentId, RequestFileUploadRequest request) {
        AssignmentSubmission submission = findOwnedSubmission(submissionId, studentId);
        Assignment assignment = submission.getAssignment();
        assertActiveUnexpired(submission.getEnrollment());
        CoursePhaseGuard.requireOpen(assignment.getCourse());
        Instant now = Instant.now();
        if (assignment.getDeadline() != null && now.isAfter(assignment.getDeadline()) && !assignment.isAllowLateSubmission()) {
            throw new BusinessException(ErrorCode.LATE_SUBMISSION_NOT_ALLOWED, "The deadline for this assignment has passed");
        }
        if (clearExpiredClaimIfNeeded(submission, now)) {
            submission = submissions.save(submission);
        }
        assertResubmissionAllowed(submission, now);
        if (submission.getStatus() == AssignmentStatus.GRADED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Bài đã chấm, vui lòng bấm nộp lại trước khi đính kèm tệp mới");
        }
        if (!assignment.isAllowFiles()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "This assignment does not accept file submissions");
        }

        requireSubmissionFileAllowed(request.fileName(), request.fileSize());
        String objectKey = storageService.newObjectKey(request.fileName());
        SubmissionFile file = new SubmissionFile();
        file.setSubmission(submission);
        file.setObjectKey(objectKey);
        file.setFileName(request.fileName());
        file.setFileType(request.mimeType());
        file.setFileSize(0);
        file.setUploadStatus(UploadStatus.PENDING);
        file = submissionFiles.save(file);

        String uploadUrl = storageService.presignUpload(objectKey, request.mimeType());
        return new UploadUrlResponse(file.getId(), uploadUrl, objectKey, 900);
    }

    /**
     * Completes an uploaded essay file. S3 head/getObject and PDF/DOCX text extraction execute
     * OUTSIDE any database transaction so Hikari connections are never held across S3 I/O.
     */
    public SubmissionFileResponse completeFileUpload(UUID fileId, UUID studentId, CompleteFileUploadRequest request) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        UploadCompletionContext ctx = tx.execute(status -> prepareFileCompletion(fileId, studentId));

        StorageService.StoredObjectInfo info;
        try {
            info = storageService.inspectObject(ctx.objectKey());
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp chưa được tải lên thành công");
        }
        if (info.sizeBytes() <= 0 || info.sizeBytes() > MAX_SUBMISSION_FILE_BYTES) {
            storageService.deleteObject(ctx.objectKey());
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp quá lớn hoặc rỗng: tối đa 20 MB");
        }

        EssayDocumentValidator.ValidationResult validationResult;
        try {
            byte[] bytes = storageService.getObjectBytes(ctx.objectKey(), MAX_SUBMISSION_FILE_BYTES);
            validationResult = essayDocumentValidator.validate(ctx.fileName(), bytes);
        } catch (BusinessException e) {
            storageService.deleteObject(ctx.objectKey());
            throw e;
        } catch (RuntimeException e) {
            storageService.deleteObject(ctx.objectKey());
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Không thể xác thực nội dung tệp bài làm");
        }

        return tx.execute(status -> finalizeFileCompletion(ctx.fileId(), studentId, info.sizeBytes(), validationResult));
    }

    private UploadCompletionContext prepareFileCompletion(UUID fileId, UUID studentId) {
        SubmissionFile file = submissionFiles.findById(fileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission file not found"));
        AssignmentSubmission submission = file.getSubmission();
        if (!submission.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This file does not belong to you");
        }
        assertActiveUnexpired(submission.getEnrollment());
        if (file.getUploadStatus() != UploadStatus.PENDING) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Upload already completed");
        }
        CoursePhaseGuard.requireOpen(submission.getAssignment().getCourse());
        Instant now = Instant.now();
        if (clearExpiredClaimIfNeeded(submission, now)) {
            submissions.save(submission);
        }
        assertResubmissionAllowed(submission, now);
        return new UploadCompletionContext(file.getId(), file.getObjectKey(), file.getFileName(), submission.getId());
    }

    private SubmissionFileResponse finalizeFileCompletion(
            UUID fileId,
            UUID studentId,
            long sizeBytes,
            EssayDocumentValidator.ValidationResult validationResult) {
        SubmissionFile file = submissionFiles.findById(fileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission file not found"));
        AssignmentSubmission submission = file.getSubmission();
        if (file.getUploadStatus() != UploadStatus.PENDING) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Upload already completed");
        }
        Instant now = Instant.now();
        assertResubmissionAllowed(submission, now);

        file.setFileSize(sizeBytes);
        file.setExtractedWordCount(validationResult.wordCount());
        file.setExtractedCharCount(validationResult.charCount());
        file.setUploadStatus(UploadStatus.AVAILABLE);
        SubmissionFile saved = submissionFiles.save(file);
        audit.record(studentId, "SUBMISSION_FILE_UPLOAD", "SUBMISSION", submission.getId(),
                java.util.Map.of(
                        "fileId", saved.getId().toString(),
                        "sizeBytes", sizeBytes,
                        "wordCount", validationResult.wordCount(),
                        "charCount", validationResult.charCount()));
        return SubmissionFileResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public String getFileViewUrl(UUID fileId, UUID callerId, String role) {
        SubmissionFile file = submissionFiles.findById(fileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission file not found"));
        if (file.getUploadStatus() != UploadStatus.AVAILABLE) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "File is not available");
        }
        AssignmentSubmission sub = file.getSubmission();
        UUID ownerId = sub.getEnrollment().getStudent().getId();
        UUID courseId = sub.getAssignment().getCourse().getId();
        UUID subjectId = sub.getAssignment().getCourse().getSubject().getId();
        boolean allowed = ownerId.equals(callerId)
                || "ADMIN".equals(role)
                || ("INSTRUCTOR".equals(role) && (
                        courseInstructors.existsByCourse_IdAndInstructor_Id(courseId, callerId)
                        || (courseInstructors.existsByCourse_Subject_IdAndInstructor_Id(subjectId, callerId)
                            && appeals.existsByTargetTypeAndTargetIdAndStatus(APPEAL_TARGET_SUBMISSION, sub.getId(), "OPEN"))));
        if (!allowed) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "You do not have access to this submission file");
        }
        return storageService.presignView(file.getObjectKey());
    }

    /** BRD: submission files are at most 20 MB and must be .pdf or .docx. */
    static final long MAX_SUBMISSION_FILE_BYTES = 20L * 1024 * 1024;

    private void requireSubmissionFileAllowed(String fileName, long bytes) {
        essayDocumentValidator.requireAllowedExtension(fileName);
        if (bytes > MAX_SUBMISSION_FILE_BYTES) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Tệp quá lớn: tối đa 20 MB");
        }
    }

    private void assertResubmissionAllowed(AssignmentSubmission submission, Instant now) {
        if (submission.isClaimActive(now)) {
            throw new BusinessException(ErrorCode.SUBMISSION_CLAIMED,
                    "Bài nộp đang được giảng viên chấm, không thể chỉnh sửa hoặc nộp lại lúc này");
        }
        if (appeals.existsByTargetTypeAndTargetIdAndEnrollment_Id(
                APPEAL_TARGET_SUBMISSION, submission.getId(), submission.getEnrollment().getId())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Bài nộp đã có yêu cầu phúc khảo, không thể nộp lại");
        }
    }

    private boolean clearExpiredClaimIfNeeded(AssignmentSubmission submission, Instant now) {
        if (submission.getStatus() != AssignmentStatus.CLAIMED || submission.isClaimActive(now)) {
            return false;
        }
        boolean hasGrade = assignmentGrades.findBySubmission_Id(submission.getId()).isPresent();
        submission.setClaimedBy(null);
        submission.setClaimedAt(null);
        submission.setClaimExpiresAt(null);
        submission.setLockToken(null);
        submission.setStatus(hasGrade ? AssignmentStatus.PENDING_REGRADE : AssignmentStatus.SUBMITTED);
        return true;
    }

    private AssignmentSubmission findOwnedSubmission(UUID submissionId, UUID studentId) {
        AssignmentSubmission submission = submissions.findById(submissionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Submission not found"));
        if (!submission.getEnrollment().getStudent().getId().equals(studentId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "This submission does not belong to you");
        }
        return submission;
    }

    private MySubmissionResponse toSubmissionResponse(AssignmentSubmission submission, Instant now) {
        List<SubmissionFileResponse> files = submissionFiles.findBySubmission_Id(submission.getId()).stream()
                .map(SubmissionFileResponse::from)
                .toList();
        Optional<AssignmentGrade> grade = assignmentGrades.findBySubmission_Id(submission.getId());
        List<GradeRubricScoreItem> rubricScoreItems = grade
                .map(g -> gradeRubricScores.findByGrade_IdOrderByPositionAsc(g.getId()).stream()
                        .map(GradeRubricScoreItem::from)
                        .toList())
                .orElse(List.of());
        boolean claimActive = submission.isClaimActive(now) && submission.getClaimedBy() != null;
        UUID claimedBy = claimActive ? submission.getClaimedBy().getId() : null;
        String claimedByName = claimActive ? displayNameOf(submission.getClaimedBy()) : null;
        Instant claimedAt = claimActive ? submission.getClaimedAt() : null;
        Instant claimExpiresAt = claimActive ? submission.getClaimExpiresAt() : null;
        AssignmentStatus effectiveStatus = (submission.getStatus() == AssignmentStatus.CLAIMED && !claimActive)
                ? (grade.isPresent() ? AssignmentStatus.PENDING_REGRADE : AssignmentStatus.SUBMITTED)
                : submission.getStatus();
        return new MySubmissionResponse(
                submission.getId(),
                submission.getTextContent(),
                submission.getSubmissionCount(),
                effectiveStatus,
                submission.getSubmittedAt(),
                submission.isLate(),
                files,
                grade.map(AssignmentGrade::getScore).orElse(null),
                grade.map(AssignmentGrade::getFeedback).orElse(null),
                claimedBy,
                claimedByName,
                claimedAt,
                claimExpiresAt,
                rubricScoreItems);
    }

    private StudentAssignmentResponse toResponse(Assignment assignment, Enrollment enrollment) {
        Optional<AssignmentSubmission> submission = submissions.findByAssignment_IdAndEnrollment_Id(assignment.getId(), enrollment.getId());
        int submissionCount = submission.map(AssignmentSubmission::getSubmissionCount).orElse(0);
        Instant now = Instant.now();
        boolean activeUnexpired = enrollment.getStatus() == EnrollmentStatus.ACTIVE && !enrollment.isAccessExpired(now);
        boolean claimActive = submission.map(s -> s.isClaimActive(now)).orElse(false);
        boolean hasAppeal = submission
                .map(s -> appeals.existsByTargetTypeAndTargetIdAndEnrollment_Id(APPEAL_TARGET_SUBMISSION, s.getId(), enrollment.getId()))
                .orElse(false);
        boolean canSubmit = activeUnexpired
                && !claimActive
                && !hasAppeal
                && submissionCount < assignment.getMaxSubmissions()
                && (assignment.getDeadline() == null || now.isBefore(assignment.getDeadline()) || assignment.isAllowLateSubmission());
        Optional<AssignmentGrade> grade = submission.flatMap(s -> assignmentGrades.findBySubmission_Id(s.getId()));
        return new StudentAssignmentResponse(
                assignment.getId(),
                assignment.getCourse().getId(),
                assignment.getLesson() == null ? null : assignment.getLesson().getId(),
                assignment.getTitle(),
                assignment.getInstructions(),
                assignment.getDeadline(),
                assignment.getMaxSubmissions(),
                assignment.isAllowLateSubmission(),
                assignment.isAllowText(),
                assignment.isAllowFiles(),
                assignment.getMaxScore(),
                submissionCount,
                canSubmit,
                grade.isPresent(),
                grade.map(AssignmentGrade::getScore).orElse(null));
    }

    private Assignment findAssignment(UUID assignmentId) {
        return assignments.findById(assignmentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Assignment not found"));
    }

    private Enrollment requireActiveEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        assertActiveUnexpired(enrollment);
        return enrollment;
    }

    private void assertActiveUnexpired(Enrollment enrollment) {
        if (enrollment.isEffectivelyArchived(Instant.now())) {
            throw new BusinessException(ErrorCode.ACCESS_EXPIRED,
                    "Thời hạn truy cập khóa học đã kết thúc — không thể nộp bài tập");
        }
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
    }

    private Enrollment requireReadableEnrollment(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE
                && enrollment.getStatus() != EnrollmentStatus.COMPLETED
                && enrollment.getStatus() != EnrollmentStatus.ARCHIVED_STATIC) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active");
        }
        return enrollment;
    }

    private String displayNameOf(User u) {
        return userProfiles.findById(u.getId()).map(UserProfile::getFullName).orElse(u.getEmail());
    }

    /** Tells every instructor assigned to the course that new work is waiting (idempotent per submission + count, blind-safe). */
    private void notifyInstructors(Assignment assignment, Enrollment enrollment, AssignmentSubmission submission) {
        UUID courseId = assignment.getCourse().getId();
        String realName = displayNameOf(enrollment.getStudent());
        String who = assignment.isBlindGrading()
                ? "Học viên ẩn danh #" + submission.getId().toString().substring(0, 4).toUpperCase()
                : realName;
        for (var ci : courseInstructors.findByCourse_Id(courseId)) {
            notifications.send(ci.getInstructor().getId(), "ASSIGNMENT_SUBMITTED",
                    "Bài nộp mới — " + assignment.getCourse().getTitle(),
                    who + " vừa nộp \"" + assignment.getTitle() + "\"" + (submission.isLate() ? " (nộp muộn)" : ""),
                    "submission:" + submission.getId() + ":" + submission.getSubmissionCount() + ":" + ci.getInstructor().getId(), courseId);
        }
    }
}
