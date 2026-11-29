package com.oep.assessment.dto;

import java.util.UUID;

/** Payload carrying the grading claim lock token for heartbeat or release. */
public record LockTokenRequest(UUID lockToken) {
}
