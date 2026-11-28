package com.oep.gateway.config;

import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Propagates or generates {@code X-Correlation-Id} across Gateway → downstream services → client response. */
@Component
public class CorrelationIdWebFilter implements WebFilter, Ordered {

    public static final String HEADER = "X-Correlation-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String existing = exchange.getRequest().getHeaders().getFirst(HEADER);
        String cid = (existing == null || existing.isBlank() || existing.length() > 128)
                ? UUID.randomUUID().toString()
                : existing.trim();

        var mutatedReq = exchange.getRequest().mutate().header(HEADER, cid).build();
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, cid);
            return Mono.empty();
        });
        return chain.filter(exchange.mutate().request(mutatedReq).build());
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
