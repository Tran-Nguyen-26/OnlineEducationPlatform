package com.oep.assessment.repository;

import com.oep.coremodel.entity.enrollment.LessonProgress;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Read-only mirror of core-lms LessonProgressRepository for POST_TEST remediation checks. */
public interface LessonProgressRepository extends JpaRepository<LessonProgress, UUID> {
    List<LessonProgress> findByEnrollmentIdAndLessonIdIn(UUID enrollmentId, Collection<UUID> lessonIds);
}
