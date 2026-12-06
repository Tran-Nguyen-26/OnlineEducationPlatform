package com.oep.coremodel.entity.quiz;

import com.oep.coremodel.entity.BaseEntity;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseModule;
import com.oep.coremodel.entity.course.Lesson;
import com.oep.coremodel.entity.identity.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import com.oep.coremodel.enums.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(
        name = "quizzes",
        indexes = {
                @Index(name = "idx_quizzes_course_id", columnList = "course_id"),
                @Index(name = "idx_quizzes_lesson_id", columnList = "lesson_id"),
                @Index(name = "idx_quizzes_mass_exam_end", columnList = "quiz_type, end_time")
        }
)
public class Quiz extends BaseEntity {
    @jakarta.persistence.Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;


    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "lesson_id", nullable = true)
    private Lesson lesson;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "module_id", nullable = true)
    private CourseModule module;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "description", nullable = true, columnDefinition = "text")
    private String description;

    @Column(name = "question_source", nullable = true, length = 50)
    private String questionSource = "FIXED";

    @Column(name = "time_limit_seconds", nullable = true)
    private Integer timeLimitSeconds;

    @Column(name = "deadline", nullable = true)
    private Instant deadline;

    @Column(name = "start_time", nullable = true)
    private Instant startTime;

    @Column(name = "end_time", nullable = true)
    private Instant endTime;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "grading_policy", nullable = false, length = 40)
    private QuizGradingPolicy gradingPolicy = QuizGradingPolicy.HIGHEST;

    @Column(name = "randomize_questions", nullable = true)
    private Boolean randomizeQuestions = false;

    @Column(name = "randomize_answers", nullable = true)
    private Boolean randomizeAnswers = false;

    @Column(name = "show_score", nullable = true)
    private Boolean showScore = true;

    @Column(name = "show_correct_answers", nullable = true)
    private Boolean showCorrectAnswers = false;

    /** When set (and smaller than the pool), each attempt draws this many random questions from the quiz's questions. */
    @Column(name = "random_question_count", nullable = true)
    private Integer randomQuestionCount;

    @Column(name = "is_locked", nullable = false)
    private boolean locked = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "quiz_type", nullable = false, length = 30)
    private QuizType quizType = QuizType.POST_TEST;

    @Column(name = "weight_percent", nullable = true, precision = 5, scale = 2)
    private BigDecimal weightPercent;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "created_by", nullable = true)
    private User createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public boolean isOfficialGraded() {
        return quizType == QuizType.POST_TEST || quizType == QuizType.MASS_EXAM;
    }
}
