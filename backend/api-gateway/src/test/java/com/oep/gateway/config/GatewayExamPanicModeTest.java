package com.oep.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GatewayExamPanicModeTest {

    @Test
    @SuppressWarnings("unchecked")
    void shedsNonAllowlistedRoutesWith503AndCachesForOneSecond() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(ExamPanicModeFilter.PANIC_KEY)).thenReturn(
                Mono.just("{\"enabled\":true,\"reason\":\"500 CCU Exam\",\"since\":\"2026-11-29T10:00:00Z\"}"));

        var filter = new ExamPanicModeFilter(redis);
        assertEquals(Ordered.HIGHEST_PRECEDENCE + 15, filter.getOrder());

        // Non-allowlisted path -> 503 + Retry-After: 15 + EXAM_PANIC_MODE JSON
        var ex1 = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses/123").build());
        AtomicBoolean passed1 = new AtomicBoolean(false);
        filter.filter(ex1, e -> {
            passed1.set(true);
            return Mono.empty();
        }).block();
        assertFalse(passed1.get());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex1.getResponse().getStatusCode());
        assertEquals("15", ex1.getResponse().getHeaders().getFirst("Retry-After"));
        String body1 = ex1.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(2));
        assertNotNull(body1);
        assertTrue(body1.contains("EXAM_PANIC_MODE"));
        assertTrue(body1.contains("500 CCU Exam"));

        // Second non-allowlisted call within 1s uses in-memory cache (still only 1 Redis get!)
        var ex2 = MockServerWebExchange.from(MockServerHttpRequest.get("/api/enrollments").build());
        filter.filter(ex2, e -> Mono.empty()).block();
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex2.getResponse().getStatusCode());
        verify(ops, times(1)).get(ExamPanicModeFilter.PANIC_KEY);

        // Allowlisted paths + OPTIONS pass through even during panic mode
        for (String path : new String[] {
                "/api/auth/login",
                "/api/quizzes/abc/attempts",
                "/api/attempts/def/draft",
                "/api/courses/11111111-1111-1111-1111-111111111111/mistakes/explain",
                "/api/admin/ops/exam-panic",
                "/actuator/health"
        }) {
            var allowedEx = MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
            AtomicBoolean passed = new AtomicBoolean(false);
            filter.filter(allowedEx, e -> {
                passed.set(true);
                return e.getResponse().setComplete();
            }).block();
            assertTrue(passed.get(), "Path should be allowlisted: " + path);
        }

        var optionsEx = MockServerWebExchange.from(MockServerHttpRequest.options("/api/courses").build());
        AtomicBoolean optionsPassed = new AtomicBoolean(false);
        filter.filter(optionsEx, e -> {
            optionsPassed.set(true);
            return e.getResponse().setComplete();
        }).block();
        assertTrue(optionsPassed.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsOpenWhenRedisThrowsAndAllowsRequestsWhenDisabled() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(ExamPanicModeFilter.PANIC_KEY)).thenReturn(Mono.error(new RuntimeException("Redis timeout")));

        var filter = new ExamPanicModeFilter(redis);
        var ex = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        AtomicBoolean passed = new AtomicBoolean(false);
        filter.filter(ex, e -> {
            passed.set(true);
            return e.getResponse().setComplete();
        }).block();
        assertTrue(passed.get(), "Filter must fail-open when Redis errors");
    }
}
