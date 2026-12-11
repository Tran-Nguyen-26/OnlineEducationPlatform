package com.oep.corelms.service;

import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ObjIntConsumer;
import java.util.stream.Collectors;

/** Applies an explicit {@code orderedIds} permutation to ordered child entities, appending any omitted items. */
final class ReorderHelper {

    private ReorderHelper() {}

    static <T> void applyOrder(List<T> existing,
                               List<UUID> orderedIds,
                               Function<T, UUID> idExtractor,
                               ObjIntConsumer<T> positionSetter,
                               String mismatchMessage) {
        if (orderedIds == null || orderedIds.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Danh sách sắp xếp không được rỗng");
        }
        Map<UUID, T> byId = existing.stream().collect(Collectors.toMap(idExtractor, Function.identity()));
        Set<UUID> seen = new HashSet<>();
        int pos = 0;
        for (UUID id : orderedIds) {
            if (id == null || !seen.add(id)) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, "Danh sách sắp xếp chứa ID không hợp lệ hoặc trùng lặp");
            }
            T item = byId.get(id);
            if (item == null) {
                throw new BusinessException(ErrorCode.VALIDATION_FAILED, mismatchMessage);
            }
            positionSetter.accept(item, pos++);
        }
        for (T item : existing) {
            if (!seen.contains(idExtractor.apply(item))) {
                positionSetter.accept(item, pos++);
            }
        }
    }
}
