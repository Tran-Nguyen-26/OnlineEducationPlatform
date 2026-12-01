package com.oep.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import java.util.ArrayList;
import java.util.List;

/**
 * Extracts the real client IP from {@code X-Forwarded-For} taking into account {@code trustedProxyHops}.
 * Reads all XFF header lines (never just {@code getFirst}) so a spoofed leading header cannot bypass rate limits.
 */
@Component
public class ClientIpResolver {

    @Value("${oep.gateway.trusted-proxy-hops:0}")
    private int trustedProxyHops;

    public String resolve(ServerWebExchange exchange) {
        if (trustedProxyHops > 0) {
            List<String> headers = exchange.getRequest().getHeaders().get("X-Forwarded-For");
            if (headers != null && !headers.isEmpty()) {
                List<String> parts = new ArrayList<>();
                for (String header : headers) {
                    if (header == null) continue;
                    for (String p : header.split(",")) {
                        String trimmed = p.trim();
                        if (!trimmed.isEmpty()) parts.add(trimmed);
                    }
                }
                if (!parts.isEmpty()) {
                    return parts.get(Math.max(0, parts.size() - trustedProxyHops));
                }
            }
        }
        var addr = exchange.getRequest().getRemoteAddress();
        return addr != null ? addr.getHostString() : "unknown";
    }
}
