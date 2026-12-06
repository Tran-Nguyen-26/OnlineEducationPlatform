package com.oep.assessment.repository;

import com.oep.coremodel.entity.course.LessonContent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Read-only mirror of core-lms LessonContentRepository for POST_TEST video remediation checks. */
public interface LessonContentRepository extends JpaRepository<LessonContent, UUID> {
    List<LessonContent> findByLesson_IdInOrderByPositionAsc(Collection<UUID> lessonIds);
}
