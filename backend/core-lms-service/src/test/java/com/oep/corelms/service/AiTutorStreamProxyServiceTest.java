package com.oep.corelms.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiTutorStreamProxyServiceTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void forwardsSignedScopeAndStreamsSseBytes() throws Exception {
        UUID user = UUID.randomUUID();
        UUID course = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        UUID lesson = UUID.randomUUID();
        String frames = "event: start\ndata: {}\n\nevent: final\ndata: {}\n\n";
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> assertion = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            assertion.set(exchange.getRequestHeaders().getFirst("Authorization"));
            assertEquals(key.toString(), exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            assertEquals(requestId.toString(), exchange.getRequestHeaders().getFirst("X-Request-Id"));
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            byte[] bytes = frames.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            AiTutorAccessPolicy policy = mock(AiTutorAccessPolicy.class);
            when(policy.requireAuthorizedLessonScope(user, "STUDENT", course))
                    .thenReturn(new AiTutorAccessPolicy.AuthorizedLessonScope(
                            user, course, List.of(lesson)));
            AiTutorProxyService proxy = new AiTutorProxyService(
                    policy, new AiTutorAssertionIssuer("test-only-service-secret-with-at-least-32-bytes"),
                    RestClient.create(), MAPPER,
                    "http://127.0.0.1:" + server.getAddress().getPort(), HttpClient.newHttpClient());

            var response = proxy.streamMessage(user, "STUDENT", course, requestId,
                    conversation, key, "Question");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            response.getBody().writeTo(output);
            assertEquals(frames, output.toString(StandardCharsets.UTF_8));
            assertEquals("text/event-stream", response.getHeaders().getContentType().toString());
            assertEquals("/internal/v1/ai/courses/" + course + "/conversations/"
                    + conversation + "/messages/stream", path.get());
            JsonNode sent = MAPPER.readTree(body.get());
            assertEquals("Question", sent.get("message").asText());
            assertEquals(lesson.toString(), sent.get("readable_lesson_ids").get(0).asText());
            assertTrue(assertion.get().startsWith("Bearer "));
            verify(policy).requireAuthorizedLessonScope(user, "STUDENT", course);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void mapsPrivatePreStreamErrorBeforeReturningSse() throws Exception {
        UUID user = UUID.randomUUID();
        UUID course = UUID.randomUUID();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = "{\"error\":{\"code\":\"AI_RATE_LIMITED\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(429, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            AiTutorAccessPolicy policy = mock(AiTutorAccessPolicy.class);
            when(policy.requireAuthorizedLessonScope(user, "STUDENT", course))
                    .thenReturn(new AiTutorAccessPolicy.AuthorizedLessonScope(
                            user, course, List.of()));
            AiTutorProxyService proxy = new AiTutorProxyService(
                    policy, new AiTutorAssertionIssuer("test-only-service-secret-with-at-least-32-bytes"),
                    RestClient.create(), MAPPER,
                    "http://127.0.0.1:" + server.getAddress().getPort(), HttpClient.newHttpClient());
            BusinessException error = assertThrows(BusinessException.class,
                    () -> proxy.streamMessage(user, "STUDENT", course, UUID.randomUUID(),
                            UUID.randomUUID(), UUID.randomUUID(), "Question"));
            assertEquals(ErrorCode.AI_RATE_LIMITED, error.getCode());
        } finally {
            server.stop(0);
        }
    }
}
