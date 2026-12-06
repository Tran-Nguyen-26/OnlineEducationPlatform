package com.oep.assessment.repository;

import com.oep.coremodel.entity.course.Lesson;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Read-only mirror of core-lms LessonRepository for POST_TEST video remediation checks. */
public interface LessonRepository extends JpaRepository<Lesson, UUID> {
    List<Lesson> findByModule_IdOrderByPositionAsc(UUID moduleId);

    List<Lesson> findByModule_Course_Id(UUID courseId);
}
