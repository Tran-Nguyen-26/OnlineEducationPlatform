package com.oep.corelms.dto.admin;

import com.oep.coremodel.enums.InviteCodeType;

import java.util.List;
import java.util.UUID;

public record BatchInviteCodeResponse(
        UUID batchId,
        int count,
        InviteCodeType codeType,
        List<InviteCodeResponse> codes) {
}
