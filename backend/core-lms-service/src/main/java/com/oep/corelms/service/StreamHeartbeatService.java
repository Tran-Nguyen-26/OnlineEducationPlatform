package com.oep.corelms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.repository.VideoHeartbeatLogRepository;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Enforces 1 Active HLS Video Stream per user using Redis lock {@code stream:lock:{userId}} (Last-Wins, 45s TTL)
 * and persists positive playback deltas into {@code video_heartbeat_logs}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StreamHeartbeatService {

    public static final String LOCK_PREFIX = "stream:lock:";
    public static final long LOCK_TTL_SECONDS = 45L;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final StudentCourseContentService contentService;
    private final LessonContentRepository lessonContents;
    private final EnrollmentRepository enrollments;
    private final UserRepository users;
    private final VideoHeartbeatLogRepository heartbeatLogs;

    public record StreamLockPayload(String deviceId, String sessionId, UUID contentId, Instant updatedAt) {}

    public record HeartbeatRequest(
            UUID lessonId,
            UUID contentId,
            String deviceId,
            String sessionId,
            int positionSeconds,
            int deltaSeconds,
            boolean forceTakeover) {}

    public record HeartbeatResponse(boolean active, long ttlSeconds) {}

    @Transactional
    public HeartbeatResponse recordHeartbeat(UUID userId, String role, HeartbeatRequest req, String headerDeviceId) {
        if (req.contentId() == null || req.sessionId() == null || req.sessionId().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "contentId và sessionId là bắt buộc");
        }
        LessonContent content = contentService.authorizeContent(req.contentId(), userId, role);
        String effectiveDeviceId = firstNonBlank(req.deviceId(), headerDeviceId, "web-device");

        acquireOrRenewStreamLock(userId, effectiveDeviceId, req.sessionId().trim(), content.getId(), req.forceTakeover());

        int delta = Math.max(0, Math.min(45, req.deltaSeconds()));
        if (delta > 0) {
            VideoHeartbeatLog entry = new VideoHeartbeatLog();
            entry.setUser(users.getReferenceById(userId));
            UUID courseId = content.getLesson().getModule().getCourse().getId();
            Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, userId).orElse(null);
            entry.setEnrollment(enrollment);
            entry.setLesson(content.getLesson());
            entry.setContent(content);
            entry.setDeviceId(truncate(effectiveDeviceId, 128));
            entry.setSessionId(truncate(req.sessionId().trim(), 128));
            entry.setPositionSeconds(Math.max(0, req.positionSeconds()));
            entry.setDeltaSeconds(delta);
            heartbeatLogs.save(entry);
        }

        return new HeartbeatResponse(true, LOCK_TTL_SECONDS);
    }

    public void assertStreamOwnerIfPresent(UUID userId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        try {
            String raw = redis.opsForValue().get(LOCK_PREFIX + userId);
            if (raw != null && !raw.isBlank()) {
                StreamLockPayload existing = mapper.readValue(raw, StreamLockPayload.class);
                if (existing.sessionId() != null && !existing.sessionId().equals(sessionId.trim())) {
                    throw new BusinessException(ErrorCode.STREAM_TAKEN_OVER,
                            "Luồng phát video đã được chuyển sang thiết bị hoặc cửa sổ khác");
                }
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception e) {
            log.warn("Could not verify stream:lock for {}: {}", userId, e.getMessage());
        }
    }

    private void acquireOrRenewStreamLock(UUID userId, String deviceId, String sessionId, UUID contentId, boolean forceTakeover) {
        String key = LOCK_PREFIX + userId;
        try {
            if (!forceTakeover) {
                String existingRaw = redis.opsForValue().get(key);
                if (existingRaw != null && !existingRaw.isBlank()) {
                    StreamLockPayload existing = mapper.readValue(existingRaw, StreamLockPayload.class);
                    if (existing.sessionId() != null && !existing.sessionId().equals(sessionId)) {
                        throw new BusinessException(ErrorCode.STREAM_TAKEN_OVER,
                                "Video đang được phát trên một thiết bị hoặc cửa sổ khác");
                    }
                }
            }
            StreamLockPayload payload = new StreamLockPayload(deviceId, sessionId, contentId, Instant.now());
            redis.opsForValue().set(key, mapper.writeValueAsString(payload), Duration.ofSeconds(LOCK_TTL_SECONDS));
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception e) {
            log.warn("Redis unavailable during stream heartbeat for {}: {}", userId, e.getMessage());
        }
    }

    private static String firstNonBlank(String a, String b, String fallback) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return fallback;
    }

    private static String truncate(String v, int max) {
        return v.length() <= max ? v : v.substring(0, max);
    }
}
