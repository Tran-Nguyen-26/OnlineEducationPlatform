package com.oep.coremodel.grading;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Shared final-grade formula (used by both services so gradebook and course completion always agree).
 * Inputs are per-item percentages (0-100); unattempted items must already be passed as 0 and waived items omitted.
 */
public final class FinalGrade {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private FinalGrade() {}

    public record Result(Double quizPercent, Double assignmentPercent, Double finalPercent) {}

    public static Result compute(List<Double> quizPercents, List<Double> assignmentPercents, int quizWeightPercent) {
        BigDecimal quiz = average(quizPercents);
        BigDecimal assignment = average(assignmentPercents);
        BigDecimal finalPercent;
        if (quiz == null && assignment == null) {
            finalPercent = null;
        } else if (quiz == null) {
            finalPercent = assignment;
        } else if (assignment == null) {
            finalPercent = quiz;
        } else {
            BigDecimal w = BigDecimal.valueOf(Math.max(0, Math.min(100, quizWeightPercent)));
            BigDecimal aw = HUNDRED.subtract(w);
            finalPercent = quiz.multiply(w).add(assignment.multiply(aw)).divide(HUNDRED, MathContext.DECIMAL64);
        }
        return new Result(round(quiz), round(assignment), round(finalPercent));
    }

    private static BigDecimal average(List<Double> values) {
        if (values == null) return null;
        List<BigDecimal> nonNull = values.stream()
                .filter(Objects::nonNull)
                .map(BigDecimal::valueOf)
                .toList();
        if (nonNull.isEmpty()) return null;
        BigDecimal sum = nonNull.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(nonNull.size()), MathContext.DECIMAL64);
    }

    private static Double round(BigDecimal v) {
        return v == null ? null : v.setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}
