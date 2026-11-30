package com.oep.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.net.InetSocketAddress;
import java.util.Map;

@SpringBootTest(
        classes = ApiGatewaySecurityAndRateLimitIntegrationTest.TestGatewayApp.class,
        properties = {
                "spring.cloud.gateway.enabled=false",
                "spring.main.web-application-type=reactive"
        }
)
@AutoConfigureWebTestClient
class ApiGatewaySecurityAndRateLimitIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {RedisAutoConfiguration.class, RedisReactiveAutoConfiguration.class})
    @Import({SecurityConfig.class, RateLimitConfig.class, StubDownstreamController.class})
    static class TestGatewayApp {
    }

    @RestController
    static class StubDownstreamController {
        @PostMapping("/api/auth/login")
        Map<String, String> login() {
            return Map.of("status", "public-auth-ok");
        }

        @GetMapping("/api/v1/courses")
        Map<String, String> courses() {
            return Map.of("status", "public-courses-ok");
        }

        @GetMapping("/api/enrollments")
        Map<String, String> enrollments() {
            return Map.of("status", "protected-ok");
        }

        @GetMapping("/internal/unexposed")
        Map<String, String> unexposed() {
            return Map.of("status", "denied");
        }
    }

    @MockBean
    private ReactiveJwtDecoder reactiveJwtDecoder;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private KeyResolver userKeyResolver;

    @Test
    void securityFilterChain_enforcesPublicAuthenticatedAndDeniedRoutes() {
        webTestClient.post().uri("/api/auth/login")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("public-auth-ok");

        webTestClient.get().uri("/api/v1/courses")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("public-courses-ok");

        webTestClient.get().uri("/api/enrollments")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.mutateWith(SecurityMockServerConfigurers.mockJwt().jwt(j -> j.subject("user-123")))
                .get().uri("/api/enrollments")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("protected-ok");

        webTestClient.mutateWith(SecurityMockServerConfigurers.mockJwt())
                .get().uri("/internal/unexposed")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void rateLimitKeyResolver_usesPrincipalOrClientIpOrUnknownFallback() {
        MockServerWebExchange authenticatedExchange = new MockServerWebExchange.Builder(
                MockServerHttpRequest.get("/api/enrollments").build())
                .build();
        var withPrincipal = authenticatedExchange.mutate()
                .principal(Mono.just(() -> "jwt-subject-uuid"))
                .build();

        StepVerifier.create(userKeyResolver.resolve(withPrincipal))
                .expectNext("jwt-subject-uuid")
                .verifyComplete();

        MockServerWebExchange anonymousWithIp = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/courses")
                        .remoteAddress(new InetSocketAddress("203.0.113.42", 54321))
                        .build());

        StepVerifier.create(userKeyResolver.resolve(anonymousWithIp))
                .expectNext("203.0.113.42")
                .verifyComplete();

        MockServerWebExchange anonymousNoIp = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/courses").build());

        StepVerifier.create(userKeyResolver.resolve(anonymousNoIp))
                .expectNext("unknown")
                .verifyComplete();
    }
}
