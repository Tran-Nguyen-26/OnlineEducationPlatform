package com.oep.corelms.repository;

import com.oep.coremodel.entity.registration.CourseInviteCode;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CourseInviteCodeRepository extends JpaRepository<CourseInviteCode, UUID> {
    Optional<CourseInviteCode> findByCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CourseInviteCode c where c.code = :code")
    Optional<CourseInviteCode> findByCodeForUpdate(@Param("code") String code);

    boolean existsByCode(String code);

    List<CourseInviteCode> findByCourse_IdOrderByCreatedAtDesc(UUID courseId);

    Optional<CourseInviteCode> findByIdAndCourse_Id(UUID id, UUID courseId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CourseInviteCode c where c.id = :id and c.course.id = :courseId")
    Optional<CourseInviteCode> findByIdAndCourseIdForUpdate(@Param("id") UUID id, @Param("courseId") UUID courseId);

    List<CourseInviteCode> findByActiveTrueAndExpiresAtBetween(Instant from, Instant to);
}
