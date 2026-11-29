package com.oep.corelms.dto.admin;

public record ImportStructureResponse(
        int createdOutcomes,
        int createdModules,
        int createdLessons,
        int createdContents,
        int skippedDuplicates) {
}
