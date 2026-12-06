package com.oep.corelms.repository;

import com.oep.coremodel.entity.enrollment.CourseSurvey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CourseSurveyRepository extends JpaRepository<CourseSurvey, UUID> {
    Optional<CourseSurvey> findByEnrollment_Id(UUID enrollmentId);

    boolean existsByEnrollment_Id(UUID enrollmentId);

    List<CourseSurvey> findByCourse_IdOrderBySubmittedAtDesc(UUID courseId);
}
