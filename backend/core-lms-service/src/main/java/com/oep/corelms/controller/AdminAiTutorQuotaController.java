package com.oep.corelms.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.oep.corelms.service.AiTutorQuotaService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/ai/chat-quota")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "oep.ai-tutor", name = "enabled", havingValue = "true")
public class AdminAiTutorQuotaController {
    private final AiTutorQuotaService quota;

    public record UpdateQuota(@JsonProperty("daily_questions") @Min(1) @Max(1000) int dailyQuestions) {}

    @GetMapping
    public JsonNode get() {
        return quota.get();
    }

    @PutMapping
    public JsonNode update(@Valid @RequestBody UpdateQuota body) {
        return quota.update(body.dailyQuestions());
    }
}
