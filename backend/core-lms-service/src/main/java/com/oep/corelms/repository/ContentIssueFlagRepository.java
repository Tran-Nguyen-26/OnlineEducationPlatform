package com.oep.corelms.repository;

import com.oep.coremodel.entity.course.ContentIssueFlag;
import com.oep.coremodel.enums.ContentFlagStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ContentIssueFlagRepository extends JpaRepository<ContentIssueFlag, UUID> {

    @Query("select f from ContentIssueFlag f where (:courseId is null or f.course.id = :courseId) "
            + "and (:status is null or f.status = :status) order by f.createdAt desc")
    List<ContentIssueFlag> findFiltered(@Param("courseId") UUID courseId, @Param("status") ContentFlagStatus status);

    List<ContentIssueFlag> findByCourse_IdOrderByCreatedAtDesc(UUID courseId);
}
