package com.oep.assessment.repository;

import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Read-only mirror of core-lms VideoHeartbeatLogRepository for post-failure video remediation checks. */
public interface VideoHeartbeatLogRepository extends JpaRepository<VideoHeartbeatLog, UUID> {

    @Query("select v from VideoHeartbeatLog v where v.user.id = :userId "
            + "and v.lesson.id in :lessonIds and v.createdAt >= :since")
    List<VideoHeartbeatLog> findForLessonsSince(@Param("userId") UUID userId,
                                                @Param("lessonIds") Collection<UUID> lessonIds,
                                                @Param("since") Instant since);
}
