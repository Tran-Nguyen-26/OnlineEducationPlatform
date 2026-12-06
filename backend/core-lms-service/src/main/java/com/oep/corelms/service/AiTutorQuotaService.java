package com.oep.corelms.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;
import java.util.UUID;

@Service
@ConditionalOnProperty(prefix = "oep.ai-tutor", name = "enabled", havingValue = "true")
public class AiTutorQuotaService {
    private static final String PATH = "/internal/v1/ai/config/chat-quota";
    private final AiTutorAssertionIssuer issuer;
    private final RestClient client;

    public AiTutorQuotaService(AiTutorAssertionIssuer issuer, RestClient.Builder builder,
                               @Value("${oep.ai-tutor.base-url:}") String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("AI_TUTOR_BASE_URL is required when AI Tutor is enabled");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2_000);
        factory.setReadTimeout(10_000);
        this.issuer = issuer;
        this.client = builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    public JsonNode get() {
        UUID requestId = UUID.randomUUID();
        try {
            return validate(client.get().uri(PATH)
                    .header("Authorization", "Bearer " + issuer.issueConfig(requestId))
                    .header("X-Request-Id", requestId.toString())
                    .retrieve().body(JsonNode.class));
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    public JsonNode update(int dailyQuestions) {
        if (dailyQuestions < 1 || dailyQuestions > 1000) {
            throw new IllegalArgumentException("daily_questions must be between 1 and 1000");
        }
        UUID requestId = UUID.randomUUID();
        try {
            return validate(client.put().uri(PATH)
                    .header("Authorization", "Bearer " + issuer.issueConfig(requestId))
                    .header("X-Request-Id", requestId.toString())
                    .body(Map.of("daily_questions", dailyQuestions))
                    .retrieve().body(JsonNode.class));
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static JsonNode validate(JsonNode body) {
        if (body == null || !body.path("daily_questions").canConvertToInt()
                || body.path("daily_questions").asInt() < 1
                || body.path("daily_questions").asInt() > 1000) {
            throw unavailable();
        }
        return body;
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE,
                "AI Tutor quota configuration is unavailable");
    }
}
