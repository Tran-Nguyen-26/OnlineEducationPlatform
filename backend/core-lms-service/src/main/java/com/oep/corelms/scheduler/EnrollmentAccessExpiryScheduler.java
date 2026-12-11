package com.oep.corelms.scheduler;

import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.service.AuditLogService;
import com.oep.corelms.service.EventNotifier;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.enums.EnrollmentStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Transitions ACTIVE enrollments whose access_expires_at has elapsed to ARCHIVED_STATIC (read-only archive).
 * Never touches COMPLETED enrollments.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EnrollmentAccessExpiryScheduler {

    private final EnrollmentRepository enrollments;
    private final AuditLogService audit;
    private final EventNotifier notifier;

    @Scheduled(cron = "${oep.enrollment.expiry-cron:0 */5 * * * *}")
    @SchedulerLock(name = "enrollmentAccessExpirySweep", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    @Transactional
    public void sweep() {
        Instant now = Instant.now();
        List<Enrollment> expired = enrollments.findExpiredActiveEnrollments(now);
        if (expired.isEmpty()) {
            return;
        }
        int archivedCount = 0;
        for (Enrollment e : expired) {
            if (e.getStatus() != EnrollmentStatus.ACTIVE) {
                continue;
            }
            if (e.getAccessExpiresAt() == null || e.getAccessExpiresAt().isAfter(now)) {
                continue;
            }
            e.setStatus(EnrollmentStatus.ARCHIVED_STATIC);
            e.setArchivedAt(now);
            enrollments.save(e);
            audit.record(e.getStudent().getId(), "ENROLLMENT_ARCHIVED_STATIC", "ENROLLMENT", e.getId(),
                    Map.of("courseId", e.getCourse().getId().toString(),
                            "accessExpiresAt", e.getAccessExpiresAt().toString()));
            notifier.send(e.getStudent().getId(), "ENROLLMENT_ARCHIVED",
                    "Thời hạn học khóa \"" + e.getCourse().getTitle() + "\" đã kết thúc",
                    "Khóa học đã chuyển sang chế độ lưu trữ tĩnh (chỉ đọc). Bạn vẫn có thể xem lại tài liệu và làm Mini Quiz ôn tập, hoặc nhập mã gia hạn nếu có.",
                    "archived:" + e.getId() + ":" + e.getAccessExpiresAt().getEpochSecond(),
                    e.getCourse().getId());
            archivedCount++;
        }
        if (archivedCount > 0) {
            log.info("Access expiry sweep archived {} expired ACTIVE enrollment(s) to ARCHIVED_STATIC", archivedCount);
        }
    }
}
