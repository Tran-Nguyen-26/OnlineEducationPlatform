package com.oep.corelms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.repository.EnrollmentRepository;
import com.oep.corelms.repository.LessonContentRepository;
import com.oep.corelms.repository.LessonProgressRepository;
import com.oep.corelms.repository.UserRepository;
import com.oep.corelms.repository.VideoHeartbeatLogRepository;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.enrollment.LessonProgress;
import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.LessonProgressStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Enforces 1 Active HLS Video Stream per user using Redis lock {@code stream:lock:{userId}} (Last-Wins, 45s TTL),
 * enforces 15h/month fair-use quota for ARCHIVED_STATIC/expired enrollments, caps playback deltas by wall-clock
 * elapsed time (+5s jitter), and computes tamper-proof monotonic bucket-based {@code watchedPercent}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StreamHeartbeatService {

    public static final String LOCK_PREFIX = "stream:lock:";
    public static final long LOCK_TTL_SECONDS = 45L;
    private static final long WALL_CLOCK_JITTER_SECONDS = 5L;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final StudentCourseContentService contentService;
    private final LessonContentRepository lessonContents;
    private final EnrollmentRepository enrollments;
    private final UserRepository users;
    private final VideoHeartbeatLogRepository heartbeatLogs;
    private final LessonProgressRepository lessonProgress;
    @Autowired(required = false)
    @Nullable
    private FastTrackEvaluationService fastTrackEvaluation;

    public record StreamLockPayload(String deviceId, String sessionId, UUID contentId, Instant updatedAt) {}

    public record HeartbeatRequest(
            UUID lessonId,
            UUID contentId,
            String deviceId,
            String sessionId,
            int positionSeconds,
            int deltaSeconds,
            boolean forceTakeover) {}

    public record HeartbeatResponse(
            boolean active,
            long ttlSeconds,
            Long archivedMonthlyWatchedSeconds,
            Long archivedMonthlyLimitSeconds,
            boolean archivedQuotaWarning) {
        public HeartbeatResponse(boolean active, long ttlSeconds) {
            this(active, ttlSeconds, null, null, false);
        }
    }

    @Transactional
    public HeartbeatResponse recordHeartbeat(UUID userId, String role, HeartbeatRequest req, String headerDeviceId) {
        if (req.contentId() == null || req.sessionId() == null || req.sessionId().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "contentId và sessionId là bắt buộc");
        }
        LessonContent content = contentService.authorizeContent(req.contentId(), userId, role);
        String effectiveDeviceId = firstNonBlank(req.deviceId(), headerDeviceId, "web-device");

        acquireOrRenewStreamLock(userId, effectiveDeviceId, req.sessionId().trim(), content.getId(), req.forceTakeover());

        Instant now = Instant.now();
        UUID courseId = content.getLesson().getModule().getCourse().getId();
        Enrollment enrollment = enrollments.findByCourseIdAndStudentId(courseId, userId).orElse(null);

        boolean effectivelyArchived = enrollment != null && enrollment.isEffectivelyArchived(now);
        if (effectivelyArchived && content.getContentType() == ContentType.VIDEO) {
            contentService.assertArchivedFairUseAllowed(userId);
        }

        int delta = computeBoundedDelta(userId, content.getId(), req.deltaSeconds(), now);
        int pos = Math.max(0, req.positionSeconds());
        if (content.getDurationSeconds() != null && content.getDurationSeconds() > 0) {
            pos = Math.min(pos, content.getDurationSeconds());
        }

        if (delta > 0) {
            VideoHeartbeatLog entry = new VideoHeartbeatLog();
            entry.setUser(users.getReferenceById(userId));
            entry.setEnrollment(enrollment);
            entry.setLesson(content.getLesson());
            entry.setContent(content);
            entry.setDeviceId(truncate(effectiveDeviceId, 128));
            entry.setSessionId(truncate(req.sessionId().trim(), 128));
            entry.setPositionSeconds(pos);
            entry.setDeltaSeconds(delta);
            heartbeatLogs.saveAndFlush(entry);
        }

        if (enrollment != null && enrollment.getStatus() == EnrollmentStatus.ACTIVE && !enrollment.isAccessExpired(now)
                && content.getContentType() == ContentType.VIDEO) {
            updateLessonVideoProgress(enrollment, content, pos, delta, now);
        }

        if (effectivelyArchived && content.getContentType() == ContentType.VIDEO) {
            long monthlyWatched = contentService.incrementArchivedMonthlyWatchedSeconds(userId, delta);
            return new HeartbeatResponse(
                    true,
                    LOCK_TTL_SECONDS,
                    monthlyWatched,
                    StudentCourseContentService.ARCHIVED_MONTHLY_LIMIT_SECONDS,
                    monthlyWatched >= StudentCourseContentService.ARCHIVED_QUOTA_WARNING_SECONDS);
        }

        return new HeartbeatResponse(true, LOCK_TTL_SECONDS, null, null, false);
    }

    private int computeBoundedDelta(UUID userId, UUID contentId, int requestedDelta, Instant now) {
        int rawDelta = Math.max(0, Math.min(45, requestedDelta));
        if (rawDelta == 0) {
            return 0;
        }
        return heartbeatLogs.findTopByUser_IdAndContent_IdOrderByCreatedAtDesc(userId, contentId)
                .map(last -> {
                    long elapsed = Math.max(0L, Duration.between(last.getCreatedAt(), now).getSeconds());
                    int maxAllowed = (int) Math.min(45L, elapsed + WALL_CLOCK_JITTER_SECONDS);
                    return Math.min(rawDelta, maxAllowed);
                })
                .orElse(rawDelta);
    }

    private void updateLessonVideoProgress(Enrollment enrollment, LessonContent content, int positionSeconds, int delta, Instant now) {
        Lesson lesson = content.getLesson();
        LessonProgress progress = lessonProgress.findByEnrollmentIdAndLessonId(enrollment.getId(), lesson.getId())
                .orElseGet(() -> {
                    LessonProgress p = new LessonProgress();
                    p.setEnrollment(enrollment);
                    p.setLesson(lesson);
                    p.setStartedAt(now);
                    return p;
                });
        if (progress.getStartedAt() == null) {
            progress.setStartedAt(now);
        }
        if (delta > 0) {
            progress.setWatchedSeconds(progress.getWatchedSeconds() + delta);
        }

        Set<Integer> buckets = parseBuckets(progress.getWatchedBuckets());
        if (delta > 0 || positionSeconds == 0 && !buckets.contains(0)) {
            if (delta > 0) {
                buckets.add(positionSeconds / 10);
                progress.setWatchedBuckets(serializeBuckets(buckets));
            }
        }

        int totalDurationSeconds = lessonContents.findByLesson_IdOrderByPositionAsc(lesson.getId()).stream()
                .filter(c -> c.getUploadStatus() == UploadStatus.AVAILABLE && c.getContentType() == ContentType.VIDEO)
                .map(LessonContent::getDurationSeconds)
                .filter(d -> d != null && d > 0)
                .mapToInt(Integer::intValue)
                .sum();

        int computedPercent;
        if (totalDurationSeconds > 0) {
            computedPercent = (int) Math.min(100L, Math.round(buckets.size() * 10.0 * 100.0 / totalDurationSeconds));
        } else {
            computedPercent = (int) Math.min(100L, Math.round(progress.getWatchedSeconds() * 100.0 / 300.0));
        }
        if (computedPercent > progress.getWatchedPercent()) {
            progress.setWatchedPercent(computedPercent);
        }
        if (progress.getStatus() == LessonProgressStatus.NOT_STARTED) {
            progress.setStatus(LessonProgressStatus.IN_PROGRESS);
        }
        progress.setLastAccessedAt(now);
        if (fastTrackEvaluation != null) {
            FastTrackEvaluationService.Evaluation eval = fastTrackEvaluation.evaluate(enrollment);
            if (eval.isExempt(lesson.getId())) {
                progress.setFastTracked(true);
                if (progress.getFastTrackSourceQuizId() == null) {
                    progress.setFastTrackSourceQuizId(eval.sourceQuizFor(lesson.getId()));
                }
            }
        }
        lessonProgress.save(progress);
    }

    private static Set<Integer> parseBuckets(String raw) {
        TreeSet<Integer> set = new TreeSet<>();
        if (raw == null || raw.isBlank()) {
            return set;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                try {
                    int idx = Integer.parseInt(trimmed);
                    if (idx >= 0) {
                        set.add(idx);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return set;
    }

    private static String serializeBuckets(Set<Integer> buckets) {
        return buckets.stream().map(String::valueOf).collect(Collectors.joining(","));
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
