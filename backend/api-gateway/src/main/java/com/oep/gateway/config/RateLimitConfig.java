package com.oep.gateway.config;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.Principal;

@Configuration
public class RateLimitConfig {

    private final ClientIpResolver clientIpResolver;

    public RateLimitConfig(ClientIpResolver clientIpResolver) {
        this.clientIpResolver = clientIpResolver;
    }

    private static String routeId(ServerWebExchange exchange) {
        org.springframework.cloud.gateway.route.Route route = exchange.getAttribute(
                org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        return route == null ? "none" : route.getId();
    }

    /** Per client IP, scoped to the route (login/register/...): abuse-prone endpoints. */
    @Bean
    KeyResolver ipKeyResolver() {
        return exchange -> Mono.just(routeId(exchange) + "|ip|" + clientIpResolver.resolve(exchange));
    }

    /** Per user (or IP when anonymous), scoped to the route: stricter limits on specific endpoints (quiz writes, uploads). */
    @Bean
    KeyResolver routeUserKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName)
                .switchIfEmpty(Mono.fromSupplier(() -> clientIpResolver.resolve(exchange)))
                .map(id -> routeId(exchange) + "|user|" + id);
    }

    /** Rate-limit per logged-in user (JWT subject); anonymous calls are limited per real client IP (never per proxy). */
    @Bean
    @Primary
    KeyResolver userKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName)
                .switchIfEmpty(Mono.fromSupplier(() -> clientIpResolver.resolve(exchange)))
                .map(id -> "default|" + id);
    }
}
