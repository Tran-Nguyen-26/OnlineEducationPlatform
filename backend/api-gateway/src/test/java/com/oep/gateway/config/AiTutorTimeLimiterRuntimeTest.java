package com.oep.gateway.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Opt-in real-time check of the configured AI send circuit breaker's timer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "OEP_SLOW_GATEWAY_TEST", matches = "true")
class AiTutorTimeLimiterRuntimeTest {
    @MockBean
    private ReactiveJwtDecoder jwtDecoder;

    @Autowired
    private ReactiveResilience4JCircuitBreakerFactory circuitBreakers;

    @Test
    void aiSendSurvivesTheOldThirtyFiveSecondLimit() {
        String result = circuitBreakers.create("aiTutorSend").run(
                Mono.delay(Duration.ofSeconds(37)).map(ignored -> "completed"),
                failure -> Mono.just("timed out: " + failure.getClass().getSimpleName())
        ).block(Duration.ofSeconds(50));
        assertEquals("completed", result);
    }
}
