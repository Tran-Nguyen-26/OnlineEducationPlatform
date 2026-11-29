package com.oep.gateway.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Exam Panic Mode load-shedding filter (GW-02).
 * Caches Redis {@code system:exam-panic} in memory for 1s, failing open if Redis fails.
 * When active, only auth, exam/quiz, admin ops, actuator, and OPTIONS preflights are allowed;
 * all other endpoints are shed with 503 {@code EXAM_PANIC_MODE} and {@code Retry-After: 15}.
 */
@Component
public class ExamPanicModeFilter implements GlobalFilter, Ordered {

    public static final String PANIC_KEY = "system:exam-panic";
    private static final long CACHE_TTL_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final String DEFAULT_REASON = "Hệ thống đang ưu tiên băng thông cho kỳ thi tập trung. Vui lòng thử lại sau.";

    private static final List<PathPattern> ALLOWLIST = initAllowlist();

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<CachedState> cache = new AtomicReference<>();

    private record CachedState(boolean enabled, String reason, long fetchedAtNanos) {}

    public ExamPanicModeFilter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    private static List<PathPattern> initAllowlist() {
        PathPatternParser parser = new PathPatternParser();
        return List.of(
                parser.parse("/api/auth/**"),
                parser.parse("/api/quizzes/**"),
                parser.parse("/api/attempts/**"),
                parser.parse("/api/courses/*/mistakes/explain"),
                parser.parse("/api/admin/ops/**"),
                parser.parse("/actuator/**"));
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (exchange.getRequest().getMethod() == HttpMethod.OPTIONS || isAllowlisted(exchange)) {
            return chain.filter(exchange);
        }
        return readState().flatMap(state -> state.enabled() ? reject(exchange, state.reason()) : chain.filter(exchange));
    }

    private boolean isAllowlisted(ServerWebExchange exchange) {
        String rawPath = exchange.getRequest().getURI().getRawPath();
        if (rawPath == null) {
            rawPath = exchange.getRequest().getURI().getPath();
        }
        if (rawPath == null) {
            return false;
        }
        PathContainer path = PathContainer.parsePath(rawPath);
        for (PathPattern pattern : ALLOWLIST) {
            if (pattern.matches(path)) {
                return true;
            }
        }
        return false;
    }

    private Mono<CachedState> readState() {
        long now = System.nanoTime();
        CachedState current = cache.get();
        if (current != null && (now - current.fetchedAtNanos()) < CACHE_TTL_NANOS) {
            return Mono.just(current);
        }
        return redis.opsForValue().get(PANIC_KEY)
                .map(raw -> parseRaw(raw, System.nanoTime()))
                .defaultIfEmpty(new CachedState(false, null, System.nanoTime()))
                .onErrorResume(err -> Mono.just(new CachedState(false, null, System.nanoTime())))
                .doOnNext(cache::set);
    }

    private CachedState parseRaw(String raw, long fetchedAtNanos) {
        if (raw == null || raw.isBlank()) {
            return new CachedState(false, null, fetchedAtNanos);
        }
        String trimmed = raw.trim();
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
            return new CachedState(true, DEFAULT_REASON, fetchedAtNanos);
        }
        if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) {
            return new CachedState(false, null, fetchedAtNanos);
        }
        try {
            JsonNode node = mapper.readTree(trimmed);
            boolean enabled = node.path("enabled").asBoolean(false);
            String reason = node.path("reason").asText(null);
            if (reason == null || reason.isBlank()) {
                reason = DEFAULT_REASON;
            }
            return new CachedState(enabled, enabled ? reason : null, fetchedAtNanos);
        } catch (Exception e) {
            return new CachedState(false, null, fetchedAtNanos);
        }
    }

    private Mono<Void> reject(ServerWebExchange exchange, String reason) {
        exchange.getResponse().setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
        exchange.getResponse().getHeaders().set("Retry-After", "15");
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String msg = (reason == null || reason.isBlank()) ? DEFAULT_REASON : reason;
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(java.util.Map.of("code", "EXAM_PANIC_MODE", "message", msg));
        } catch (Exception e) {
            body = ("{\"code\":\"EXAM_PANIC_MODE\",\"message\":\"" + DEFAULT_REASON + "\"}").getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buf = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buf));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 15;
    }
}
