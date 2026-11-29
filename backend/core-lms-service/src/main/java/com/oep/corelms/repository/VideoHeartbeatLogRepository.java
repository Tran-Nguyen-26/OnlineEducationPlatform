package com.oep.corelms.repository;

import com.oep.coremodel.entity.enrollment.VideoHeartbeatLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface VideoHeartbeatLogRepository extends JpaRepository<VideoHeartbeatLog, UUID> {

    @Modifying
    @Query("delete from VideoHeartbeatLog v where v.user.id = :userId")
    int deleteAllByUserId(@Param("userId") UUID userId);

    @Query("select coalesce(sum(v.deltaSeconds), 0) from VideoHeartbeatLog v where v.user.id = :userId")
    long sumDeltaSecondsByUserId(@Param("userId") UUID userId);

    long countByUser_Id(UUID userId);
}
