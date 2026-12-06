package com.oep.gateway.config;

import org.reactivestreams.Publisher;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Idempotency for state-changing calls. A client sends a unique {@code Idempotency-Key}; repeating the same request
 * (network retry, double click, timeout then retry) replays the FIRST response instead of executing again:
 * <ul>
 *   <li>first call: key reserved ("in progress"), request proceeds, the response (status &lt; 500) is stored for 24h;</li>
 *   <li>repeat while the first is still running: 409 {@code IDEMPOTENCY_IN_PROGRESS} + Retry-After;</li>
 *   <li>repeat after completion with the same payload: stored response, header {@code Idempotent-Replay: true};</li>
 *   <li>same key with a different method/path/body: 422 {@code IDEMPOTENCY_KEY_REUSED}.</li>
 * </ul>
 * Server errors (5xx) are never stored so the client can safely retry. State lives in Redis, so every gateway instance agrees.
 */
@Component
public class IdempotencyFilter implements GlobalFilter, Ordered {

    private static final Set<HttpMethod> MUTATING = Set.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH);
    private static final Duration LOCK_TTL = Duration.ofSeconds(60);
    private static final Duration RESULT_TTL = Duration.ofHours(24);
    private static final int MAX_BODY = 1024 * 1024;
    // M7 owns durable chat idempotency and rechecks access on every replay.
    // Gateway response caching would buffer SSE and bypass those checks.
    private static final Pattern AI_TUTOR_SEND = Pattern.compile(
            "^/api/courses/[^/]+/ai/conversations/[^/]+/messages(?:/stream)?$");

    private static final Duration REDIS_TIMEOUT = Duration.ofMillis(800);
    private static final Set<String> NON_REPLAYABLE_AUTH_PATHS = Set.of("/api/auth/login", "/api/auth/refresh");

    private final ReactiveStringRedisTemplate redis;
    private final ClientIpResolver clientIpResolver;

    public IdempotencyFilter(ReactiveStringRedisTemplate redis, ClientIpResolver clientIpResolver) {
        this.redis = redis;
        this.clientIpResolver = clientIpResolver;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest req = exchange.getRequest();
        String idemKey = req.getHeaders().getFirst("Idempotency-Key");
        String path = req.getURI().getPath();
        if (isSseRequest(req, path) || idemKey == null || !MUTATING.contains(req.getMethod()) || !path.startsWith("/api/")
                || AI_TUTOR_SEND.matcher(path).matches() || NON_REPLAYABLE_AUTH_PATHS.contains(path)) {
            return chain.filter(exchange);
        }
        if (idemKey.length() < 8 || idemKey.length() > 128) {
            return error(exchange, HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_INVALID", "Idempotency-Key phải dài 8–128 ký tự", null);
        }
        if (req.getHeaders().getContentLength() > MAX_BODY) {
            return chain.filter(exchange);
        }
        return owner(exchange).flatMap(owner ->
                DataBufferUtils.join(req.getBody(), MAX_BODY)
                        .doOnDiscard(DataBuffer.class, DataBufferUtils::release)
                        .map(buf -> {
                            byte[] bytes = new byte[buf.readableByteCount()];
                            buf.read(bytes);
                            DataBufferUtils.release(buf);
                            return bytes;
                        })
                        .defaultIfEmpty(new byte[0])
                        .flatMap(body -> {
                            String hash = sha256(req.getMethod() + " " + req.getURI().getRawPath() + "?" + req.getURI().getRawQuery() + "\n", body);
                            String redisKey = "oep:idem:" + owner + ":" + idemKey;
                            return redis.opsForValue().setIfAbsent(redisKey, "P:" + hash, LOCK_TTL)
                                    .timeout(REDIS_TIMEOUT)
                                    .map(Optional::of)
                                    .onErrorResume(e -> Mono.just(Optional.empty()))
                                    .flatMap(acquired -> {
                                        if (acquired.isEmpty()) return withoutIdempotency(exchange, chain, body);
                                        if (Boolean.TRUE.equals(acquired.get())) return execute(exchange, chain, body, redisKey, hash);
                                        return redis.opsForValue().get(redisKey)
                                                .timeout(REDIS_TIMEOUT)
                                                .defaultIfEmpty("")
                                                .map(Optional::of)
                                                .onErrorResume(e -> Mono.just(Optional.empty()))
                                                .flatMap(state -> state.isEmpty()
                                                        ? withoutIdempotency(exchange, chain, body)
                                                        : replay(exchange, state.get(), hash));
                                    });
                        })
                        .onErrorResume(DataBufferLimitException.class,
                                e -> error(exchange, HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Dữ liệu yêu cầu vượt quá 1 MB", null)));
    }

    /** Redis unavailable: forward the (already buffered) request body untouched. */
    private Mono<Void> withoutIdempotency(ServerWebExchange exchange, GatewayFilterChain chain, byte[] body) {
        DataBufferFactory bf = exchange.getResponse().bufferFactory();
        ServerHttpRequest replayable = new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public Flux<DataBuffer> getBody() {
                return body.length == 0 ? Flux.empty() : Flux.defer(() -> Flux.just(bf.wrap(body)));
            }
        };
        return chain.filter(exchange.mutate().request(replayable).build());
    }

    private Mono<Void> execute(ServerWebExchange exchange, GatewayFilterChain chain, byte[] body, String redisKey, String hash) {
        ServerHttpResponse original = exchange.getResponse();
        DataBufferFactory bf = original.bufferFactory();
        AtomicBoolean stored = new AtomicBoolean(false);

        ServerHttpRequest replayableRequest = new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public Flux<DataBuffer> getBody() {
                return body.length == 0 ? Flux.empty() : Flux.defer(() -> Flux.just(bf.wrap(body)));
            }
        };
        ServerHttpResponse capturing = new ServerHttpResponseDecorator(original) {
            @Override
            public Mono<Void> writeWith(Publisher<? extends DataBuffer> publisher) {
                return super.writeWith(Flux.from(publisher)
                        .doOnDiscard(DataBuffer.class, DataBufferUtils::release)
                        .collectList()
                        .flatMapMany(parts -> {
                            int total = parts.stream().mapToInt(DataBuffer::readableByteCount).sum();
                            byte[] all = new byte[total];
                            int off = 0;
                            for (DataBuffer p : parts) {
                                int n = p.readableByteCount();
                                p.read(all, off, n);
                                off += n;
                                DataBufferUtils.release(p);
                            }
                            int status = getStatusCode() == null ? 200 : getStatusCode().value();
                            String ctype = getHeaders().getContentType() == null ? "" : getHeaders().getContentType().toString();
                            String ctypeB64 = Base64.getEncoder().encodeToString(ctype.getBytes(StandardCharsets.UTF_8));
                            String bodyB64 = Base64.getEncoder().encodeToString(all);
                            Mono<Boolean> persist = (status < 500 && all.length <= MAX_BODY)
                                    ? redis.opsForValue().set(redisKey, "D:" + hash + ":" + status + ":" + ctypeB64 + ":" + bodyB64, RESULT_TTL)
                                            .timeout(REDIS_TIMEOUT)
                                            .doOnNext(ok -> { if (Boolean.TRUE.equals(ok)) stored.set(true); })
                                            .onErrorResume(e -> redis.delete(redisKey).timeout(REDIS_TIMEOUT).onErrorReturn(0L).thenReturn(false))
                                    : redis.delete(redisKey).timeout(REDIS_TIMEOUT)
                                            .doOnNext(ignored -> stored.set(true))
                                            .onErrorReturn(0L)
                                            .thenReturn(true);
                            return persist.thenMany(Flux.just(bf.wrap(all)));
                        }));
            }

            @Override
            public Mono<Void> writeAndFlushWith(Publisher<? extends Publisher<? extends DataBuffer>> bodyPublisher) {
                return writeWith(Flux.from(bodyPublisher).flatMapSequential(p -> p));
            }
        };
        return chain.filter(exchange.mutate().request(replayableRequest).response(capturing).build())
                .then(Mono.defer(() -> {
                    if (stored.get()) return Mono.empty();
                    int status = original.getStatusCode() == null ? 200 : original.getStatusCode().value();
                    return (status < 500
                            ? redis.opsForValue().set(redisKey, "D:" + hash + ":" + status + "::", RESULT_TTL).timeout(REDIS_TIMEOUT)
                            : redis.delete(redisKey).timeout(REDIS_TIMEOUT).thenReturn(true))
                            .onErrorReturn(false)
                            .then();
                }))
                .onErrorResume(e -> redis.delete(redisKey).timeout(REDIS_TIMEOUT).onErrorReturn(0L).then(Mono.error(e)));
    }

    private Mono<Void> replay(ServerWebExchange exchange, String state, String hash) {
        if (state.startsWith("P:")) {
            if (!state.substring(2).equals(hash)) return reused(exchange);
            return error(exchange, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "Yêu cầu đầu tiên vẫn đang được xử lý, hãy thử lại sau giây lát", "1");
        }
        if (state.startsWith("D:")) {
            String[] p = state.split(":", 5);
            if (p.length < 5) return error(exchange, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "Đang xử lý", "1");
            if (!p[1].equals(hash)) return reused(exchange);
            ServerHttpResponse res = exchange.getResponse();
            res.setStatusCode(HttpStatus.valueOf(Integer.parseInt(p[2])));
            if (!p[3].isEmpty()) {
                String ctype = new String(Base64.getDecoder().decode(p[3]), StandardCharsets.UTF_8);
                if (!ctype.isEmpty()) res.getHeaders().setContentType(MediaType.parseMediaType(ctype));
            }
            res.getHeaders().add("Idempotent-Replay", "true");
            byte[] body = p[4].isEmpty() ? new byte[0] : Base64.getDecoder().decode(p[4]);
            return body.length == 0 ? res.setComplete() : res.writeWith(Mono.just(res.bufferFactory().wrap(body)));
        }
        // key expired between the two Redis calls: tell the client to retry
        return error(exchange, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "Vui lòng thử lại", "1");
    }

    private Mono<Void> reused(ServerWebExchange exchange) {
        return error(exchange, HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED", "Idempotency-Key này đã được dùng cho một yêu cầu khác", null);
    }

    private Mono<String> owner(ServerWebExchange exchange) {
        return exchange.getPrincipal().ofType(Authentication.class)
                .filter(a -> a instanceof JwtAuthenticationToken)
                .map(a -> ((JwtAuthenticationToken) a).getToken().getSubject())
                .switchIfEmpty(Mono.fromSupplier(() -> clientIpResolver.resolve(exchange)));
    }

    private Mono<Void> error(ServerWebExchange exchange, HttpStatus status, String code, String message, String retryAfter) {
        ServerHttpResponse res = exchange.getResponse();
        res.setStatusCode(status);
        res.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        if (retryAfter != null) res.getHeaders().add("Retry-After", retryAfter);
        byte[] b = ("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
        return res.writeWith(Mono.just(res.bufferFactory().wrap(b)));
    }

    private static String sha256(String prefix, byte[] body) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(prefix.getBytes(StandardCharsets.UTF_8));
            d.update(body);
            return HexFormat.of().formatHex(d.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isSseRequest(ServerHttpRequest req, String path) {
        if (path != null && path.endsWith("/messages/stream")) {
            return true;
        }
        String accept = req.getHeaders().getFirst("Accept");
        return accept != null && accept.toLowerCase(java.util.Locale.ROOT).contains("text/event-stream");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }
}
