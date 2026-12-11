package com.oep.assessment.repository;

import com.oep.coremodel.entity.assignment.AssignmentGradeRubricScore;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AssignmentGradeRubricScoreRepository extends JpaRepository<AssignmentGradeRubricScore, UUID> {
    List<AssignmentGradeRubricScore> findByGrade_IdOrderByPositionAsc(UUID gradeId);

    void deleteByGrade_Id(UUID gradeId);
}
