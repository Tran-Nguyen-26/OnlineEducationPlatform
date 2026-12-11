package com.oep.corelms.repository;

import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.course.CourseInstructorId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CourseInstructorRepository extends JpaRepository<CourseInstructor, CourseInstructorId> {
    List<CourseInstructor> findByCourse_Id(UUID courseId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "instructor")
    List<CourseInstructor> findByCourse_IdIn(java.util.Collection<UUID> courseIds);

    List<CourseInstructor> findByInstructor_IdOrderByAddedAtDesc(UUID instructorId);

    boolean existsByCourse_IdAndInstructor_Id(UUID courseId, UUID instructorId);

    long deleteByCourse_IdAndInstructor_Id(UUID courseId, UUID instructorId);

    @org.springframework.data.jpa.repository.Query(
            "select count(distinct ci.instructor.id) from CourseInstructor ci "
                    + "where (ci.course.id = :courseId or ci.course.subject.id = :subjectId) "
                    + "and ci.instructor.accountStatus = com.oep.coremodel.enums.AccountStatus.ACTIVE "
                    + "and ci.instructor.role = com.oep.coremodel.enums.UserRole.INSTRUCTOR")
    long countDistinctActiveInstructorsForCourseOrSubject(
            @org.springframework.data.repository.query.Param("courseId") UUID courseId,
            @org.springframework.data.repository.query.Param("subjectId") UUID subjectId);
}
