package com.oep.coremodel.entity.quiz;

import com.oep.coremodel.entity.BaseEntity;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.enums.MistakeExplanationSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/** Cached explanation for why a wrong quiz option is incorrect, keyed by (question, option, prompt_version). */
@Getter
@Setter
@Entity
@Table(
        name = "ai_mistake_explanations",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_ai_mistake_key", columnNames = {"question_id", "selected_option_id", "prompt_version"})
        },
        indexes = {
                @Index(name = "idx_ai_mistake_course_updated", columnList = "course_id, updated_at")
        }
)
public class AiMistakeExplanation extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "question_id", nullable = false)
    private Question question;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "selected_option_id", nullable = false)
    private QuestionOption selectedOption;

    @Column(name = "prompt_version", nullable = false, length = 32)
    private String promptVersion = "v1";

    @Column(name = "explanation", nullable = false, columnDefinition = "text")
    private String explanation;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private MistakeExplanationSource source = MistakeExplanationSource.AI_GENERATED;

    @Column(name = "hit_count", nullable = false)
    private long hitCount = 0L;

    @Column(name = "input_tokens", nullable = true)
    private Integer inputTokens;

    @Column(name = "output_tokens", nullable = true)
    private Integer outputTokens;

    @Column(name = "model", nullable = true, length = 120)
    private String model;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
