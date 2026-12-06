package com.oep.coremodel.exam;

import com.oep.coremodel.enums.QuizType;

import java.time.Instant;
import java.util.UUID;

/** Shared Redis contract between assessment (writer) and the AI access guard (reader). */
public final class ActiveExamLock {
    private ActiveExamLock() {}

    public static String key(UUID studentId) {
        return "active_exam:" + studentId;
    }

    public static boolean blocksAi(QuizType type) {
        return type != QuizType.MINI_QUIZ;
    }

    public static String value(UUID attemptId, QuizType type, Instant expiresAt) {
        return "{\"attempt_id\":\"" + attemptId + "\",\"quiz_type\":\"" + type
                + "\",\"device_id\":null,\"expires_at\":\"" + expiresAt + "\"}";
    }
}
