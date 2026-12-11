package com.oep.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class GatewayJtiRevocationTest {

    @Test
    @SuppressWarnings("unchecked")
    void rejectsRevokedJtiWith401AndAllowsValidJti() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject("00000000-0000-0000-0000-000000000001")
                .jti("jti-evicted-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900))
                .build();
        var principal = new JwtAuthenticationToken(jwt);

        when(ops.multiGet(anyList())).thenReturn(Mono.just(Arrays.asList(null, "1")));

        var filter = new TokenRevocationFilter(redis);
        var ex1 = MockServerWebExchange.from(MockServerHttpRequest.get("/api/auth/me").build());
        var exchange1 = ex1.mutate().principal(Mono.just(principal)).build();
        AtomicBoolean passed1 = new AtomicBoolean(false);
        filter.filter(exchange1, e -> {
            passed1.set(true);
            return Mono.empty();
        }).block();
        assertFalse(passed1.get());
        assertEquals(HttpStatus.UNAUTHORIZED, exchange1.getResponse().getStatusCode());

        // When neither revoked-after nor revoked-jti exists, request proceeds
        when(ops.multiGet(anyList())).thenReturn(Mono.just(Arrays.asList(null, null)));
        var ex2 = MockServerWebExchange.from(MockServerHttpRequest.get("/api/auth/me").build());
        var exchange2 = ex2.mutate().principal(Mono.just(principal)).build();
        AtomicBoolean passed2 = new AtomicBoolean(false);
        filter.filter(exchange2, e -> {
            passed2.set(true);
            return e.getResponse().setComplete();
        }).block();
        assertTrue(passed2.get());
    }
}
