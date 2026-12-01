package com.oep.assessment.service;

import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;

/** Learners can only take quizzes / submit work while the course is PUBLISHED and running (ASSESS-17). */
final class CoursePhaseGuard {

    private CoursePhaseGuard() {}

    static void requireOpen(Course course) {
        if (course.getLifecycleStatus() != CourseLifecycleStatus.PUBLISHED) {
            throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học chưa được phát hành hoặc đã ngừng");
        }
        switch (course.currentPhase()) {
            case UPCOMING -> throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học chưa bắt đầu");
            case ENDED -> throw new BusinessException(ErrorCode.COURSE_NOT_OPEN, "Khóa học đã kết thúc");
            default -> { }
        }
    }
}
