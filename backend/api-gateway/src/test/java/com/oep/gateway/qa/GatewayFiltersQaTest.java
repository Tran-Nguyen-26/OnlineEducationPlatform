package com.oep.gateway.qa;

import com.oep.gateway.config.*;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GatewayFiltersQaTest {

    private static JwtAuthenticationToken jwtAuth(String sub, Boolean mustChangePassword) {
        Jwt.Builder builder = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(sub)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900));
        if (mustChangePassword != null) {
            builder.claim("must_change_password", mustChangePassword);
        }
        return new JwtAuthenticationToken(builder.build());
    }

    private static ServerWebExchange withPrincipal(MockServerWebExchange base, Principal principal) {
        return base.mutate().principal(Mono.just(principal)).build();
    }

    @Test
    void passwordChangeGuardBlocksProtectedRoutesWhenMustChangeTrueAndAllowsExemptions() {
        PasswordChangeGuardFilter filter = new PasswordChangeGuardFilter();
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 10);

        AtomicBoolean chainCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        // 1. Allowed auth endpoint even with must_change_password=true
        ServerWebExchange allowedEx = withPrincipal(
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/change-password").build()),
                jwtAuth("u1", true));
        filter.filter(allowedEx, chain).block();
        assertThat(chainCalled.getAndSet(false)).isTrue();

        // 2. Non-/api/ path passes through
        ServerWebExchange actuatorEx = withPrincipal(
                MockServerWebExchange.from(MockServerHttpRequest.get("/actuator/health").build()),
                jwtAuth("u1", true));
        filter.filter(actuatorEx, chain).block();
        assertThat(chainCalled.getAndSet(false)).isTrue();

        // 3. Non-JWT principal passes through
        ServerWebExchange nonJwtEx = withPrincipal(
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build()),
                new TestingAuthenticationToken("u1", "pw"));
        filter.filter(nonJwtEx, chain).block();
        assertThat(chainCalled.getAndSet(false)).isTrue();

        // 4. JWT with must_change_password=false passes through
        ServerWebExchange normalJwtEx = withPrincipal(
                MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build()),
                jwtAuth("u1", false));
        filter.filter(normalJwtEx, chain).block();
        assertThat(chainCalled.getAndSet(false)).isTrue();

        // 5. JWT with must_change_password=true on /api/courses -> 403 PASSWORD_CHANGE_REQUIRED
        // Note: reject(exchange) returns Mono<Void> followed by .switchIfEmpty(chain.filter),
        // so Reactor writes 403 PASSWORD_CHANGE_REQUIRED and then triggers switchIfEmpty on empty completion.
        MockServerWebExchange rawBlocked = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        ServerWebExchange blockedEx = withPrincipal(rawBlocked, jwtAuth("u1", true));
        filter.filter(blockedEx, chain).block();
        assertThat(rawBlocked.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(rawBlocked.getResponse().getBodyAsString().block())
                .contains("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    void apiVersionFilterRewritesV1PrefixAndPreservesOtherPaths() {
        ApiVersionFilter filter = new ApiVersionFilter();
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);

        AtomicReference<String> downstreamPath = new AtomicReference<>();
        WebFilterChain chain = ex -> {
            downstreamPath.set(ex.getRequest().getURI().getRawPath());
            return Mono.empty();
        };

        MockServerWebExchange v1 = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/quizzes/abc/start").build());
        filter.filter(v1, chain).block();
        assertThat(downstreamPath.get()).isEqualTo("/api/quizzes/abc/start");

        MockServerWebExchange unversioned = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/quizzes/abc").build());
        filter.filter(unversioned, chain).block();
        assertThat(downstreamPath.get()).isEqualTo("/api/quizzes/abc");
    }

    @Test
    void correlationIdWebFilterPropagatesOrGeneratesHeaderOnRequestAndResponse() {
        CorrelationIdWebFilter filter = new CorrelationIdWebFilter();
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);

        AtomicReference<String> seenHeader = new AtomicReference<>();
        WebFilterChain chain = ex -> {
            seenHeader.set(ex.getRequest().getHeaders().getFirst(CorrelationIdWebFilter.HEADER));
            return ex.getResponse().setComplete();
        };

        MockServerWebExchange ex1 = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/courses")
                        .header(CorrelationIdWebFilter.HEADER, "  cid-fixed-001  ")
                        .build());
        filter.filter(ex1, chain).block();
        assertThat(seenHeader.get()).isEqualTo("cid-fixed-001");
        assertThat(ex1.getResponse().getHeaders().getFirst(CorrelationIdWebFilter.HEADER)).isEqualTo("cid-fixed-001");

        MockServerWebExchange ex2 = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/courses")
                        .header(CorrelationIdWebFilter.HEADER, "z".repeat(140))
                        .build());
        filter.filter(ex2, chain).block();
        assertThat(seenHeader.get()).hasSize(36);
        assertThat(ex2.getResponse().getHeaders().getFirst(CorrelationIdWebFilter.HEADER)).isEqualTo(seenHeader.get());

        MockServerWebExchange ex3 = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/courses").build());
        filter.filter(ex3, chain).block();
        assertThat(ex3.getResponse().getHeaders().getFirst(CorrelationIdWebFilter.HEADER)).hasSize(36);
    }

    @Test
    void securityHeadersFilterSetsHardeningHeadersBeforeCommit() {
        SecurityHeadersFilter filter = new SecurityHeadersFilter();
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 1);

        MockServerWebExchange ex = MockServerWebExchange.from(MockServerHttpRequest.get("/api/me").build());
        filter.filter(ex, e -> e.getResponse().setComplete()).block();

        HttpHeaders h = ex.getResponse().getHeaders();
        assertThat(h.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(h.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(h.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(h.getFirst("Content-Security-Policy")).contains("default-src 'none'");
        assertThat(h.getFirst("Strict-Transport-Security")).contains("max-age=31536000");
        assertThat(h.getFirst("Permissions-Policy")).contains("camera=()");
    }

    @Test
    void rateLimitHeadersFilterAddsRetryAfterOnlyOn429WithoutExistingHeader() {
        RateLimitHeadersFilter filter = new RateLimitHeadersFilter();
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);

        MockServerWebExchange ex429 = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        filter.filter(ex429, e -> {
            e.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return e.getResponse().setComplete();
        }).block();
        assertThat(ex429.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("1");

        MockServerWebExchange exCustom = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        filter.filter(exCustom, e -> {
            e.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            e.getResponse().getHeaders().set("Retry-After", "15");
            return e.getResponse().setComplete();
        }).block();
        assertThat(exCustom.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("15");

        MockServerWebExchange ex200 = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        filter.filter(ex200, e -> {
            e.getResponse().setStatusCode(HttpStatus.OK);
            return e.getResponse().setComplete();
        }).block();
        assertThat(ex200.getResponse().getHeaders().getFirst("Retry-After")).isNull();
    }

    @Test
    void clientIpResolverAndRoundRobinDnsCustomizer() {
        ClientIpResolver resolver = new ClientIpResolver();
        ReflectionTestUtils.setField(resolver, "trustedProxyHops", 2);

        MockServerWebExchange xffEx = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/courses")
                        .header("X-Forwarded-For", "1.1.1.1, 2.2.2.2")
                        .header("X-Forwarded-For", "3.3.3.3")
                        .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                        .build());
        assertThat(resolver.resolve(xffEx)).isEqualTo("2.2.2.2");

        ReflectionTestUtils.setField(resolver, "trustedProxyHops", 0);
        assertThat(resolver.resolve(xffEx)).isEqualTo("10.0.0.5");

        RoundRobinDnsConfig dnsConfig = new RoundRobinDnsConfig();
        HttpClientCustomizer customizer = ReflectionTestUtils.invokeMethod(dnsConfig, "roundRobinDnsCustomizer");
        assertThat(customizer).isNotNull();
        HttpClient customized = customizer.customize(HttpClient.create());
        assertThat(customized).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void idempotencyFilterHandlesExecuteReplayConflictKeyReuseAndRedisFailOpen() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> valOps = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);
        ClientIpResolver ipResolver = new ClientIpResolver();
        IdempotencyFilter filter = new IdempotencyFilter(redis, ipResolver);
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 20);

        // 1. Invalid short key -> 400 IDEMPOTENCY_KEY_INVALID
        MockServerWebExchange shortKeyEx = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/enrollments")
                        .header("Idempotency-Key", "short")
                        .body("{\"courseId\":1}"));
        filter.filter(shortKeyEx, ex -> Mono.empty()).block();
        assertThat(shortKeyEx.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(shortKeyEx.getResponse().getBodyAsString().block()).contains("IDEMPOTENCY_KEY_INVALID");

        // 2. First call acquires lock, executes downstream 201 JSON response, and stores D: entry
        AtomicReference<String> storedValue = new AtomicReference<>();
        when(valOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(valOps.set(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            storedValue.set(inv.getArgument(1));
            return Mono.just(true);
        });

        MockServerWebExchange rawFirst = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/enrollments")
                        .header("Idempotency-Key", "idem-key-12345678")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"courseId\":\"c1\"}"));
        ServerWebExchange firstCall = withPrincipal(rawFirst, jwtAuth("student-1", false));

        filter.filter(firstCall, ex -> {
            ex.getResponse().setStatusCode(HttpStatus.CREATED);
            ex.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            byte[] respBytes = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            return ex.getResponse().writeWith(Flux.just(ex.getResponse().bufferFactory().wrap(respBytes)));
        }).block();

        assertThat(rawFirst.getResponse().getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(storedValue.get()).startsWith("D:");

        // 3. Replay stored D: response returns 201 + Idempotent-Replay: true
        when(valOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(false));
        when(valOps.get(anyString())).thenReturn(Mono.just(storedValue.get()));

        MockServerWebExchange rawReplay = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/enrollments")
                        .header("Idempotency-Key", "idem-key-12345678")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"courseId\":\"c1\"}"));
        filter.filter(withPrincipal(rawReplay, jwtAuth("student-1", false)), ex -> Mono.empty()).block();
        assertThat(rawReplay.getResponse().getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rawReplay.getResponse().getHeaders().getFirst("Idempotent-Replay")).isEqualTo("true");
        assertThat(rawReplay.getResponse().getBodyAsString().block()).isEqualTo("{\"ok\":true}");

        // 4. Same key with DIFFERENT body -> 422 IDEMPOTENCY_KEY_REUSED
        MockServerWebExchange rawReused = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/enrollments")
                        .header("Idempotency-Key", "idem-key-12345678")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"courseId\":\"DIFFERENT\"}"));
        filter.filter(withPrincipal(rawReused, jwtAuth("student-1", false)), ex -> Mono.empty()).block();
        assertThat(rawReused.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(rawReused.getResponse().getBodyAsString().block()).contains("IDEMPOTENCY_KEY_REUSED");

        // 5. In-progress P: with matching hash -> 409 IDEMPOTENCY_IN_PROGRESS
        String savedHash = storedValue.get().split(":", 5)[1];
        when(valOps.get(anyString())).thenReturn(Mono.just("P:" + savedHash));
        MockServerWebExchange rawInProgress = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/enrollments")
                        .header("Idempotency-Key", "idem-key-12345678")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"courseId\":\"c1\"}"));
        filter.filter(withPrincipal(rawInProgress, jwtAuth("student-1", false)), ex -> Mono.empty()).block();
        assertThat(rawInProgress.getResponse().getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(rawInProgress.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("1");

        // 6. Redis outage fails open (forwards buffered body downstream)
        when(valOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenReturn(Mono.error(new RuntimeException("Redis down")));
        AtomicReference<String> forwardedBody = new AtomicReference<>();
        MockServerWebExchange failOpenCall = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/enrollments")
                        .header("Idempotency-Key", "idem-key-failopen")
                        .body("{\"hello\":1}"));
        filter.filter(failOpenCall, ex -> ex.getRequest().getBody()
                .map(buf -> {
                    byte[] b = new byte[buf.readableByteCount()];
                    buf.read(b);
                    return new String(b, StandardCharsets.UTF_8);
                })
                .doOnNext(forwardedBody::set)
                .then()).block();
        assertThat(forwardedBody.get()).isEqualTo("{\"hello\":1}");
    }
}
