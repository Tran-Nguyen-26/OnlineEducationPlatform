package com.oep.assessment.repository;

import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseInstructorId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CourseInstructorRepository extends JpaRepository<CourseInstructor, CourseInstructorId> {
    List<CourseInstructor> findByInstructor_Id(UUID instructorId);

    List<CourseInstructor> findByCourse_Id(UUID courseId);

    List<CourseInstructor> findByCourse_Subject_Id(UUID subjectId);

    boolean existsByCourse_IdAndInstructor_Id(UUID courseId, UUID instructorId);

    boolean existsByCourse_Subject_IdAndInstructor_Id(UUID subjectId, UUID instructorId);
}
