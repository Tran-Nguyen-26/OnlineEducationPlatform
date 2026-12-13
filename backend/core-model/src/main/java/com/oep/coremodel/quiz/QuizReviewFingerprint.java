package com.oep.coremodel.quiz;

import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

/** Detect question or answer-key edits after a submitted quiz attempt. */
public final class QuizReviewFingerprint {
    private QuizReviewFingerprint() {}

    public static String of(Question question, List<QuestionOption> options) {
        StringBuilder body = new StringBuilder();
        append(body, question.getId().toString());
        append(body, question.getQuestionType().name());
        append(body, question.getQuestionText());
        options.stream().sorted(Comparator.comparing(item -> item.getId().toString()))
                .forEach(item -> {
                    append(body, item.getId().toString());
                    append(body, item.getOptionText());
                    append(body, Boolean.toString(item.isCorrect()));
                });
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(body.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static void append(StringBuilder body, String value) {
        body.append(value.length()).append(':').append(value);
    }
}
