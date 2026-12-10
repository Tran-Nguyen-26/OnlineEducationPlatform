package com.oep.coremodel.qa;

import com.oep.coremodel.grading.FinalGrade;
import com.oep.coremodel.grading.FinalGrade.Result;
import com.oep.coremodel.grading.FinalGrade.WeightedItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FinalGradeQaTest {

    @Test
    void computeHandlesNullAndEmptyInputs() {
        Result bothNull = FinalGrade.compute(null, null, 40);
        assertThat(bothNull.quizPercent()).isNull();
        assertThat(bothNull.assignmentPercent()).isNull();
        assertThat(bothNull.finalPercent()).isNull();

        Result bothEmpty = FinalGrade.compute(Collections.emptyList(), Arrays.asList(null, null), 40);
        assertThat(bothEmpty.quizPercent()).isNull();
        assertThat(bothEmpty.assignmentPercent()).isNull();
        assertThat(bothEmpty.finalPercent()).isNull();
    }

    @Test
    void computeSingleComponentUsesAvailableAverage() {
        Result quizOnly = FinalGrade.compute(Arrays.asList(80.0, null, 90.0), Collections.emptyList(), 40);
        assertThat(quizOnly.quizPercent()).isEqualTo(85.0);
        assertThat(quizOnly.assignmentPercent()).isNull();
        assertThat(quizOnly.finalPercent()).isEqualTo(85.0);

        Result assignmentOnly = FinalGrade.compute(null, List.of(70.0, 75.5), 40);
        assertThat(assignmentOnly.quizPercent()).isNull();
        assertThat(assignmentOnly.assignmentPercent()).isEqualTo(72.8);
        assertThat(assignmentOnly.finalPercent()).isEqualTo(72.8);
    }

    @Test
    void computeWeightedFormulaAndWeightClamping() {
        Result normal = FinalGrade.compute(List.of(80.0, 100.0), List.of(50.0, 70.0), 40);
        // quiz avg = 90, assignment avg = 60, final = 90*0.4 + 60*0.6 = 36 + 36 = 72.0
        assertThat(normal.quizPercent()).isEqualTo(90.0);
        assertThat(normal.assignmentPercent()).isEqualTo(60.0);
        assertThat(normal.finalPercent()).isEqualTo(72.0);

        Result clampedNegative = FinalGrade.compute(List.of(100.0), List.of(50.0), -25);
        assertThat(clampedNegative.finalPercent()).isEqualTo(50.0);

        Result clampedOver100 = FinalGrade.compute(List.of(100.0), List.of(50.0), 150);
        assertThat(clampedOver100.finalPercent()).isEqualTo(100.0);
    }

    @Test
    void computeWeightedRenormalizesPositiveWeightsAndSkipsInvalidItems() {
        List<WeightedItem> items = Arrays.asList(
                null,
                new WeightedItem(90.0, null),
                new WeightedItem(90.0, BigDecimal.ZERO),
                new WeightedItem(90.0, new BigDecimal("-5")),
                new WeightedItem(80.0, new BigDecimal("30")),
                new WeightedItem(100.0, new BigDecimal("20"))
        );
        // Renormalized across totalWeight=50 (e.g. a 50% item was waived): (80*30 + 100*20)/50 = 4400/50 = 88.0
        Result res = FinalGrade.computeWeighted(items, List.of(80.0), List.of(100.0), 50);
        assertThat(res.quizPercent()).isEqualTo(80.0);
        assertThat(res.assignmentPercent()).isEqualTo(100.0);
        assertThat(res.finalPercent()).isEqualTo(88.0);
    }

    @Test
    void computeWeightedFallsBackWhenNoPositiveWeightsExist() {
        Result nullItems = FinalGrade.computeWeighted(null, List.of(80.0), List.of(60.0), 50);
        assertThat(nullItems.finalPercent()).isEqualTo(70.0);

        Result zeroItems = FinalGrade.computeWeighted(
                List.of(new WeightedItem(95.0, BigDecimal.ZERO)),
                List.of(80.0),
                List.of(60.0),
                50);
        assertThat(zeroItems.finalPercent()).isEqualTo(70.0);
    }
}
