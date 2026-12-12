package com.oep.corelms.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Authorized, one-hop public-to-private M7 transport. Never forwards the browser JWT. */
@Service
@ConditionalOnProperty(prefix = "oep.ai-tutor", name = "enabled", havingValue = "true")
public class AiTutorProxyService {

    private static final String ROOT = "/internal/v1/ai/courses/";
    private final AiTutorAccessPolicy accessPolicy;
    private final AiTutorAssertionIssuer issuer;
    private final RestClient client;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final HttpClient streamClient;

    @Autowired(required = false)
    private AiQuotaService quotaService;

    @Autowired
    public AiTutorProxyService(AiTutorAccessPolicy accessPolicy, AiTutorAssertionIssuer issuer,
                               RestClient.Builder builder, ObjectMapper mapper,
                               @Value("${oep.ai-tutor.base-url:}") String baseUrl) {
        this(accessPolicy, issuer, configuredClient(builder, baseUrl), mapper,
                baseUrl, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    AiTutorProxyService(AiTutorAccessPolicy accessPolicy, AiTutorAssertionIssuer issuer,
                        RestClient client, ObjectMapper mapper) {
        this(accessPolicy, issuer, client, mapper, "",
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    AiTutorProxyService(AiTutorAccessPolicy accessPolicy, AiTutorAssertionIssuer issuer,
                        RestClient client, ObjectMapper mapper, String baseUrl) {
        this(accessPolicy, issuer, client, mapper, baseUrl,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    AiTutorProxyService(AiTutorAccessPolicy accessPolicy, AiTutorAssertionIssuer issuer,
                        RestClient client, ObjectMapper mapper, String baseUrl,
                        HttpClient streamClient) {
        this.accessPolicy = accessPolicy;
        this.issuer = issuer;
        this.mapper = mapper;
        this.client = client;
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.streamClient = streamClient;
    }

    private static RestClient configuredClient(RestClient.Builder builder, String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("AI_TUTOR_BASE_URL is required when AI Tutor is enabled");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2_000);
        // Embedding and generation are sequential provider calls for a chat turn.
        factory.setReadTimeout(90_000);
        return builder.baseUrl(baseUrl).requestFactory(factory).build();
    }

    public ResponseEntity<byte[]> status(UUID userId, String role, UUID courseId, UUID requestId) {
        return forward(userId, role, courseId, requestId, HttpMethod.GET, "status", null);
    }

    public ResponseEntity<byte[]> createConversation(UUID userId, String role, UUID courseId,
                                                      UUID requestId, String title) {
        return forward(userId, role, courseId, requestId, HttpMethod.POST, "conversations",
                title == null ? Map.of() : Map.of("title", title));
    }

    public ResponseEntity<byte[]> listConversations(UUID userId, String role, UUID courseId,
                                                    UUID requestId, int page, int pageSize) {
        return forward(userId, role, courseId, requestId, HttpMethod.GET,
                "conversations?page=" + page + "&page_size=" + pageSize, null);
    }

    public ResponseEntity<byte[]> getConversation(UUID userId, String role, UUID courseId,
                                                   UUID requestId, UUID conversationId) {
        return forward(userId, role, courseId, requestId, HttpMethod.GET,
                "conversations/" + conversationId, null);
    }

    public ResponseEntity<byte[]> deleteConversation(UUID userId, String role, UUID courseId,
                                                      UUID requestId, UUID conversationId) {
        return forward(userId, role, courseId, requestId, HttpMethod.DELETE,
                "conversations/" + conversationId, null);
    }

    public ResponseEntity<byte[]> listMessages(UUID userId, String role, UUID courseId,
                                               UUID requestId, UUID conversationId, int page, int pageSize) {
        return forward(userId, role, courseId, requestId, HttpMethod.GET,
                "conversations/" + conversationId + "/messages?page=" + page + "&page_size=" + pageSize,
                null);
    }

    public ResponseEntity<byte[]> sendMessage(UUID userId, String role, UUID courseId, UUID requestId,
                                               UUID conversationId, UUID idempotencyKey, String message) {
        return sendMessage(userId, role, courseId, requestId, conversationId, idempotencyKey, message, null, null);
    }

    public ResponseEntity<byte[]> sendMessage(UUID userId, String role, UUID courseId, UUID requestId,
                                               UUID conversationId, UUID idempotencyKey, String message,
                                               UUID lessonId, Integer videoTimestampSeconds) {
        AiTutorAccessPolicy.AuthorizedLessonScope scope =
                accessPolicy.requireAuthorizedLessonScope(userId, role, courseId);
        List<UUID> lessonIds = scope.lessonIds();
        if (lessonId != null && !lessonIds.contains(lessonId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Lesson is not readable for this student");
        }
        if (quotaService != null) {
            quotaService.consumeOrThrow(userId, idempotencyKey);
        }
        String assertion = issuer.issueStudentWithLessonScope(userId, courseId, requestId, lessonIds);
        Map<String, Object> body = buildChatPayload(message, lessonIds, lessonId, videoTimestampSeconds);
        return execute(courseId, requestId, HttpMethod.POST,
                "conversations/" + conversationId + "/messages",
                body, idempotencyKey, assertion);
    }

    public ResponseEntity<StreamingResponseBody> streamMessage(UUID userId, String role, UUID courseId, UUID requestId,
                                                               UUID conversationId, UUID idempotencyKey, String message,
                                                               UUID lessonId, Integer videoTimestampSeconds) {
        AiTutorAccessPolicy.AuthorizedLessonScope scope =
                accessPolicy.requireAuthorizedLessonScope(userId, role, courseId);
        List<UUID> lessonIds = scope.lessonIds();
        if (lessonId != null && !lessonIds.contains(lessonId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Lesson is not readable for this student");
        }
        if (streamClient == null || baseUrl.isBlank()) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
        }
        if (quotaService != null) {
            quotaService.consumeOrThrow(userId, idempotencyKey);
        }
        String assertion = issuer.issueStudentWithLessonScope(userId, courseId, requestId, lessonIds);
        Map<String, Object> payload = buildChatPayload(message, lessonIds, lessonId, videoTimestampSeconds);

        try {
            byte[] jsonBody = mapper.writeValueAsBytes(payload);
            String correlationId = org.slf4j.MDC.get("requestId");
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + ROOT + courseId + "/conversations/" + conversationId + "/messages/stream"))
                    .timeout(Duration.ofSeconds(115))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + assertion)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                    .header("X-Request-Id", requestId.toString())
                    .header("X-Correlation-Id", correlationId != null && !correlationId.isBlank() ? correlationId : requestId.toString())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(jsonBody));
            if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                    instanceof org.springframework.web.context.request.ServletRequestAttributes attrs) {
                String traceparent = attrs.getRequest().getHeader("traceparent");
                if (traceparent != null && !traceparent.isBlank()) {
                    reqBuilder.header("traceparent", traceparent);
                }
            }
            if (idempotencyKey != null) {
                reqBuilder.header("Idempotency-Key", idempotencyKey.toString());
            }
            HttpResponse<InputStream> response = streamClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                byte[] errorBody;
                try (InputStream errStream = response.body()) {
                    errorBody = errStream.readAllBytes();
                }
                throw mappedError(new Downstream(status, errorBody));
            }
            String contentType = response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("");
            if (!contentType.isBlank() && !contentType.startsWith(MediaType.TEXT_EVENT_STREAM_VALUE)) {
                response.body().close();
                throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
            }
            InputStream upstream = response.body();
            StreamingResponseBody body = outputStream -> {
                try (upstream) {
                    byte[] buffer = new byte[1024];
                    int read;
                    while ((read = upstream.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, read);
                        outputStream.flush();
                    }
                }
            };
            return ResponseEntity.status(status)
                    .contentType(MediaType.TEXT_EVENT_STREAM)
                    .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                    .header("X-Accel-Buffering", "no")
                    .header("X-Request-Id", requestId.toString())
                    .body(body);
        } catch (BusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
        }
    }

    public ResponseEntity<byte[]> reviewMistake(UUID userId, String role, UUID courseId,
                                                UUID requestId, Map<String, Object> verifiedQuestion) {
        AiTutorAccessPolicy.AuthorizedMistakeScope scope =
                accessPolicy.requireMistakeReviewScope(userId, role, courseId);
        String assertion = scope.cacheOnly()
                ? issuer.issueMistakeCacheOnly(userId, courseId, requestId, scope.lessonIds())
                : issuer.issueStudentWithLessonScope(userId, courseId, requestId, scope.lessonIds());
        return execute(courseId, requestId, HttpMethod.POST, "mistake-review",
                Map.of("question", verifiedQuestion, "readable_lesson_ids", scope.lessonIds()),
                null, assertion);
    }

    public ResponseEntity<StreamingResponseBody> streamMessage(
            UUID userId, String role, UUID courseId, UUID requestId,
            UUID conversationId, UUID idempotencyKey, String message) {
        return streamMessage(userId, role, courseId, requestId, conversationId, idempotencyKey, message, null, null);
    }

    private static Map<String, Object> buildChatPayload(String message, List<UUID> lessonIds,
                                                        UUID lessonId, Integer videoTimestampSeconds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        body.put("readable_lesson_ids", lessonIds);
        if (lessonId != null) {
            body.put("lesson_id", lessonId);
        }
        if (videoTimestampSeconds != null) {
            body.put("video_timestamp_seconds", videoTimestampSeconds);
        }
        return body;
    }

    private ResponseEntity<byte[]> forward(UUID userId, String role, UUID courseId, UUID requestId,
                                           HttpMethod method, String suffix, Object body) {
        accessPolicy.requireCourseAccess(userId, role, courseId);
        String assertion = issuer.issueStudent(userId, courseId, requestId);
        return execute(courseId, requestId, method, suffix, body, null, assertion);
    }

    private ResponseEntity<byte[]> execute(UUID courseId, UUID requestId, HttpMethod method,
                                           String suffix, Object body, UUID idempotencyKey, String assertion) {
        try {
            String correlationId = org.slf4j.MDC.get("requestId");
            RestClient.RequestBodySpec request = client.method(method)
                    .uri(ROOT + courseId + "/" + suffix)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + assertion)
                    .header("X-Request-Id", requestId.toString())
                    .header("X-Correlation-Id", correlationId != null && !correlationId.isBlank() ? correlationId : requestId.toString());
            if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                    instanceof org.springframework.web.context.request.ServletRequestAttributes attrs) {
                String traceparent = attrs.getRequest().getHeader("traceparent");
                if (traceparent != null && !traceparent.isBlank()) {
                    request.header("traceparent", traceparent);
                }
            }
            if (idempotencyKey != null) {
                request.header("Idempotency-Key", idempotencyKey.toString());
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON).body(body);
            }
            Downstream response = request.exchange((sent, received) ->
                    new Downstream(received.getStatusCode().value(), received.getBody().readAllBytes()));
            if (response.status() >= 200 && response.status() < 300) {
                return ResponseEntity.status(response.status())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Request-Id", requestId.toString())
                        .body(response.body());
            }
            throw mappedError(response);
        } catch (RestClientException ex) {
            throw new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
        }
    }

    private BusinessException mappedError(Downstream response) {
        try {
            JsonNode root = mapper.readTree(response.body());
            String code = root.path("error").path("code").asText();
            return switch (code) {
                case "AI_INDEX_NOT_READY" -> expected(response, 409, ErrorCode.AI_INDEX_NOT_READY);
                case "AI_CONVERSATION_NOT_FOUND" -> expected(response, 404, ErrorCode.AI_CONVERSATION_NOT_FOUND);
                case "IDEMPOTENCY_CONFLICT" -> expected(response, 409, ErrorCode.IDEMPOTENCY_CONFLICT);
                case "AI_REQUEST_IN_PROGRESS" -> expected(response, 409, ErrorCode.AI_REQUEST_IN_PROGRESS);
                case "AI_RATE_LIMITED" -> expected(response, 429, ErrorCode.AI_RATE_LIMITED);
                case "AI_QUOTA_EXCEEDED" -> expected(response, 429, ErrorCode.AI_QUOTA_EXCEEDED);
                case "AI_PROVIDER_UNAVAILABLE" -> expected(response, 503, ErrorCode.AI_PROVIDER_UNAVAILABLE);
                default -> response.status() == 429
                        ? new BusinessException(ErrorCode.AI_QUOTA_EXCEEDED, "AI_RATE_LIMITED")
                        : new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
            };
        } catch (IOException ex) {
            if (response.status() == 429) {
                return new BusinessException(ErrorCode.AI_QUOTA_EXCEEDED, "AI_RATE_LIMITED");
            }
            return new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
        }
    }

    private BusinessException expected(Downstream response, int status, ErrorCode code) {
        return response.status() == status
                ? new BusinessException(code, code.name())
                : new BusinessException(ErrorCode.AI_TUTOR_UNAVAILABLE, "AI Tutor is unavailable");
    }

    private record Downstream(int status, byte[] body) {
    }
}
