package com.oep.gateway.config;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * Rejects access tokens issued before the user's "revoked-after" mark (set by core-lms when an account is disabled or a
 * password is changed/reset). Fails open if Redis is unreachable — tokens then just expire naturally within 15 minutes.
 */
@Component
public class TokenRevocationFilter implements GlobalFilter, Ordered {

    private static final String KEY_PREFIX = "oep:revoked-after:";
    private static final String JTI_KEY_PREFIX = "oep:revoked-jti:";

    private final ReactiveStringRedisTemplate redis;

    public TokenRevocationFilter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return exchange.getPrincipal()
                .filter(p -> p instanceof JwtAuthenticationToken)
                .cast(JwtAuthenticationToken.class)
                .flatMap(auth -> isRevoked(auth.getToken()))
                .defaultIfEmpty(false)
                .flatMap(revoked -> Boolean.TRUE.equals(revoked) ? reject(exchange) : chain.filter(exchange));
    }

    private Mono<Boolean> isRevoked(Jwt jwt) {
        if (jwt.getIssuedAt() == null || jwt.getSubject() == null) return Mono.just(false);
        String userKey = KEY_PREFIX + jwt.getSubject();
        String jti = jwt.getId();
        if (jti == null || jti.isBlank()) {
            return redis.opsForValue().get(userKey)
                    .map(v -> jwt.getIssuedAt().getEpochSecond() < Long.parseLong(v))
                    .defaultIfEmpty(false)
                    .onErrorReturn(false);
        }
        String jtiKey = JTI_KEY_PREFIX + jti;
        return redis.opsForValue().multiGet(java.util.List.of(userKey, jtiKey))
                .map(values -> {
                    String userRevokedAfter = values.size() > 0 ? values.get(0) : null;
                    String jtiRevoked = values.size() > 1 ? values.get(1) : null;
                    boolean byUser = userRevokedAfter != null
                            && jwt.getIssuedAt().getEpochSecond() < Long.parseLong(userRevokedAfter);
                    boolean byJti = jtiRevoked != null;
                    return byUser || byJti;
                })
                .defaultIfEmpty(false)
                .onErrorReturn(false);
    }

    private Mono<Void> reject(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        DataBuffer buf = exchange.getResponse().bufferFactory().wrap(
                "{\"code\":\"TOKEN_REVOKED\",\"message\":\"Phiên đăng nhập đã bị thu hồi, vui lòng đăng nhập lại\"}".getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(buf));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }
}
