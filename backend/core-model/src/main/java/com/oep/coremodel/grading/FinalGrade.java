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

    public record WeightedItem(double scorePercent, BigDecimal weightPercent) {}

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

    /**
     * Weighted official grading: when {@code items} contains items with positive {@code weightPercent}, computes the
     * weighted average across those items (re-normalizing by their total weight so waived items omitted from
     * {@code items} do not penalize the score). Otherwise falls back to {@link #compute(List, List, int)}.
     */
    public static Result computeWeighted(
            List<WeightedItem> items,
            List<Double> fallbackQuizPcts,
            List<Double> fallbackAssignmentPcts,
            int quizWeightPercent) {
        if (items != null && !items.isEmpty()) {
            BigDecimal weightedSum = BigDecimal.ZERO;
            BigDecimal totalWeight = BigDecimal.ZERO;
            for (WeightedItem item : items) {
                if (item == null || item.weightPercent() == null || item.weightPercent().compareTo(BigDecimal.ZERO) <= 0) {
                    continue;
                }
                weightedSum = weightedSum.add(BigDecimal.valueOf(item.scorePercent()).multiply(item.weightPercent()));
                totalWeight = totalWeight.add(item.weightPercent());
            }
            if (totalWeight.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal quiz = average(fallbackQuizPcts);
                BigDecimal assignment = average(fallbackAssignmentPcts);
                BigDecimal weightedFinal = weightedSum.divide(totalWeight, MathContext.DECIMAL64);
                return new Result(round(quiz), round(assignment), round(weightedFinal));
            }
        }
        return compute(fallbackQuizPcts, fallbackAssignmentPcts, quizWeightPercent);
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
