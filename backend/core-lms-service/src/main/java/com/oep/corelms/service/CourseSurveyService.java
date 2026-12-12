package com.oep.corelms.service;

import com.oep.corelms.dto.student.CourseCompletionResponse;
import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveyMeResponse;
import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveyRequest;
import com.oep.corelms.dto.student.CourseSurveyDtos.CourseSurveySubmitResponse;
import com.oep.corelms.dto.student.CourseSurveyDtos.SurveyDto;
import com.oep.corelms.repository.CertificateRepository;
import com.oep.corelms.repository.CourseSurveyRepository;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.coremodel.entity.enrollment.Certificate;
import com.oep.coremodel.entity.enrollment.CourseSurvey;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** End-of-course CSAT/NPS survey service with automatic completion & Open Badge 3.0 issuance when academically eligible. */
@Service
@RequiredArgsConstructor
public class CourseSurveyService {

    private final CourseSurveyRepository surveys;
    private final EnrollmentRepository enrollments;
    private final CertificateRepository certificates;
    private final CourseCompletionService completionService;
    private final AuditLogService auditLogService;

    @Transactional(readOnly = true)
    public CourseSurveyMeResponse getMySurvey(UUID courseId, UUID studentId) {
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));

        SurveyDto surveyDto = surveys.findByEnrollment_Id(enrollment.getId())
                .map(SurveyDto::from)
                .orElse(null);

        Instant now = Instant.now();
        boolean eligible;
        if (enrollment.getStatus() == EnrollmentStatus.COMPLETED) {
            eligible = true;
        } else if (enrollment.getStatus() == EnrollmentStatus.ACTIVE && !enrollment.isAccessExpired(now)) {
            CourseCompletionResponse completion = completionService.status(courseId, studentId);
            eligible = completion.eligible();
        } else {
            eligible = false;
        }
        return new CourseSurveyMeResponse(surveyDto != null, eligible, surveyDto);
    }

    @Transactional
    public CourseSurveySubmitResponse submit(UUID courseId, UUID studentId, CourseSurveyRequest request) {
        validateRequest(request);
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));

        Instant now = Instant.now();
        if (enrollment.isEffectivelyArchived(now)) {
            throw new BusinessException(ErrorCode.ACCESS_EXPIRED,
                    "Thời hạn truy cập khóa học đã kết thúc — không thể gửi đánh giá");
        }
        if (enrollment.getStatus() != EnrollmentStatus.ACTIVE && enrollment.getStatus() != EnrollmentStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.NOT_ENROLLED, "Enrollment is not active or completed");
        }

        CourseSurvey saved = upsertSurvey(enrollment, studentId, request);

        boolean completedNow = false;
        if (enrollment.getStatus() == EnrollmentStatus.ACTIVE) {
            completedNow = completionService.tryCompleteFromSurvey(courseId, studentId);
            if (completedNow) {
                auditLogService.record(studentId, "SELF_COMPLETE_COURSE", "COURSE", courseId, Map.of("via", "SURVEY"));
            }
        }

        String certificateNumber = certificates.findByEnrollment_Id(enrollment.getId())
                .map(Certificate::getCertificateNumber)
                .orElse(null);

        return new CourseSurveySubmitResponse(SurveyDto.from(saved), completedNow, certificateNumber);
    }

    @Transactional
    public CourseSurvey saveSurveyRecord(UUID courseId, UUID studentId, CourseSurveyRequest request) {
        validateRequest(request);
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, studentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ENROLLED, "Not enrolled in this course"));
        return upsertSurvey(enrollment, studentId, request);
    }

    private void validateRequest(CourseSurveyRequest request) {
        if (request == null || request.csatScore() == null || request.csatScore() < 1 || request.csatScore() > 5) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "csatScore must be between 1 and 5");
        }
        if (request.npsScore() == null || request.npsScore() < 0 || request.npsScore() > 10) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "npsScore must be between 0 and 10");
        }
        if (request.comment() != null && request.comment().length() > 1000) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "comment must be at most 1000 characters");
        }
    }

    private CourseSurvey upsertSurvey(Enrollment enrollment, UUID studentId, CourseSurveyRequest request) {
        CourseSurvey survey = surveys.findByEnrollment_Id(enrollment.getId()).orElseGet(() -> {
            CourseSurvey created = new CourseSurvey();
            created.setEnrollment(enrollment);
            created.setCourse(enrollment.getCourse());
            created.setStudent(enrollment.getStudent());
            return created;
        });
        survey.setCsatScore(request.csatScore());
        survey.setNpsScore(request.npsScore());
        String trimmedComment = request.comment() == null || request.comment().isBlank() ? null : request.comment().trim();
        survey.setComment(trimmedComment);

        CourseSurvey saved = surveys.saveAndFlush(survey);
        auditLogService.record(studentId, "SUBMIT_COURSE_SURVEY", "COURSE_SURVEY", saved.getId(), Map.of(
                "courseId", enrollment.getCourse().getId().toString(),
                "csatScore", saved.getCsatScore(),
                "npsScore", saved.getNpsScore()
        ));
        return saved;
    }
}
