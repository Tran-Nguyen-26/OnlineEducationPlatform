package com.oep.coremodel.entity.assignment;

import com.oep.coremodel.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(
        name = "assignment_grade_rubric_scores",
        indexes = {
                @Index(name = "idx_grade_rubric_scores_grade", columnList = "grade_id, position")
        }
)
public class AssignmentGradeRubricScore extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grade_id", nullable = false)
    private AssignmentGrade grade;

    /** Plain nullable UUID so ON DELETE SET NULL on the criterion FK never triggers lazy EntityNotFoundException. */
    @Column(name = "criterion_id", nullable = true)
    private UUID criterionId;

    @Column(name = "criterion_title", nullable = false, length = 255)
    private String criterionTitle;

    @Column(name = "max_points", nullable = false, precision = 6, scale = 2)
    private BigDecimal maxPoints;

    @Column(name = "awarded_points", nullable = false, precision = 6, scale = 2)
    private BigDecimal awardedPoints;

    @Column(name = "comment", nullable = true, columnDefinition = "text")
    private String comment;

    @Column(name = "position", nullable = false)
    private int position = 0;
}
