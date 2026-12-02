package com.oep.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IdempotencyFilterAiTutorTest {
    @Test
    void aiTutorJsonAndSseReplayReachAuthoritativeService() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        IdempotencyFilter filter = new IdempotencyFilter(redis, mock(ClientIpResolver.class));
        for (String suffix : new String[]{"/messages", "/messages/stream"}) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.post(
                    "/api/courses/course-id/ai/conversations/conversation-id" + suffix)
                    .header("Idempotency-Key", "same-key"));
            when(chain.filter(exchange)).thenReturn(Mono.empty());
            filter.filter(exchange, chain).block();
            verify(chain).filter(exchange);
        }
        verifyNoInteractions(redis);
    }
}
