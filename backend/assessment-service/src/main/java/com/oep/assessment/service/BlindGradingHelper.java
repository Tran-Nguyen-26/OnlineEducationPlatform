package com.oep.assessment.service;

import java.util.UUID;

/** Uniform learner masking across assignment queue, quiz essays, and appeals (INV-10, BUG-04, GAP-05). */
final class BlindGradingHelper {

    record MaskedIdentity(String displayName, String email, boolean anonymous) {}

    private BlindGradingHelper() {}

    static MaskedIdentity mask(boolean blind, String role, UUID itemId, String realName, String realEmail) {
        boolean shouldMask = blind && !"ADMIN".equals(role);
        if (!shouldMask) {
            return new MaskedIdentity(realName, realEmail, false);
        }
        String code = itemId == null ? "0000" : itemId.toString().substring(0, 4).toUpperCase();
        return new MaskedIdentity("Học viên ẩn danh #" + code, null, true);
    }
}
