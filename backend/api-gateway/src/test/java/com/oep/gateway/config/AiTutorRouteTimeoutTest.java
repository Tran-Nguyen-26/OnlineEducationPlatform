package com.oep.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiTutorRouteTimeoutTest {
    @Test
    void jsonSendHasItsOwnTimeLimiterBeyondTheM7RequestBudget() throws IOException {
        PropertySource<?> config = new YamlPropertySourceLoader()
                .load("gateway", new ClassPathResource("application.yml")).getFirst();
        int route = -1;
        for (int index = 0; index < 30; index++) {
            if ("ai-tutor-send".equals(config.getProperty(
                    "spring.cloud.gateway.routes[" + index + "].id"))) {
                route = index;
                break;
            }
        }
        assertTrue(route >= 0, "AI Tutor JSON send route is missing");
        assertEquals(100_000, config.getProperty(
                "spring.cloud.gateway.routes[" + route + "].metadata.response-timeout"));
        boolean usesDedicatedLimiter = false;
        for (int index = 0; index < 10; index++) {
            String filter = "spring.cloud.gateway.routes[" + route + "].filters[" + index + "]";
            if ("CircuitBreaker".equals(config.getProperty(filter + ".name"))) {
                usesDedicatedLimiter = "aiTutorSend".equals(
                        config.getProperty(filter + ".args.name"));
                break;
            }
        }
        assertTrue(usesDedicatedLimiter,
                "JSON send must not inherit the 35-second general circuit breaker timer");
        assertEquals("95s", config.getProperty(
                "resilience4j.timelimiter.instances.aiTutorSend.timeoutDuration"));
    }
}
