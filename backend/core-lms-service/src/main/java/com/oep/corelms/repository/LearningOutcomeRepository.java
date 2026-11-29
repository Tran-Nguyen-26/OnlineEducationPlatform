package com.oep.corelms.repository;

import com.oep.coremodel.entity.course.LearningOutcome;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LearningOutcomeRepository extends JpaRepository<LearningOutcome, UUID> {
    List<LearningOutcome> findByCourse_IdOrderByPositionAsc(UUID courseId);

    Optional<LearningOutcome> findByIdAndCourse_Id(UUID id, UUID courseId);

    Optional<LearningOutcome> findByCourse_IdAndCodeIgnoreCase(UUID courseId, String code);

    boolean existsByCourse_IdAndCodeIgnoreCase(UUID courseId, String code);

    long countByCourse_Id(UUID courseId);
}
