package com.oep.corelms.repository;

import com.oep.coremodel.entity.assignment.AssignmentRubricCriterion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AssignmentRubricCriterionRepository extends JpaRepository<AssignmentRubricCriterion, UUID> {
    List<AssignmentRubricCriterion> findByAssignment_IdOrderByPositionAsc(UUID assignmentId);

    void deleteByAssignment_Id(UUID assignmentId);
}
