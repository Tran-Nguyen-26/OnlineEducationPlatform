package com.oep.corelms.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;

/**
 * Signs CloudFront URLs (canned policy) for media that is served through the CDN instead of straight from S3.
 * Disabled unless {@code oep.cdn.base-url}, {@code oep.cdn.key-pair-id} and {@code oep.cdn.private-key-b64} are set, so
 * local/MinIO runs keep using S3 presigned URLs. The private key is a PKCS#8 PEM, base64-encoded once more so it fits in
 * one environment variable; its public half is registered in CloudFront (Terraform: aws_cloudfront_public_key).
 */
@Component
public class CdnUrlSigner {

    @Value("${oep.cdn.base-url:}") private String baseUrl;
    @Value("${oep.cdn.key-pair-id:}") private String keyPairId;
    @Value("${oep.cdn.private-key-b64:}") private String privateKeyB64;

    private PrivateKey privateKey;

    @PostConstruct
    void init() {
        if (baseUrl.isBlank() || keyPairId.isBlank() || privateKeyB64.isBlank()) {
            privateKey = null;
            return;
        }
        privateKey = parsePrivateKey(new String(Base64.getDecoder().decode(privateKeyB64.trim()), StandardCharsets.UTF_8));
        baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public boolean enabled() {
        return privateKey != null;
    }

    /** objectKey is the S3 key, which CloudFront serves at the same path (e.g. hls/{id}/v0/seg_0001.ts). */
    public String sign(String objectKey, long ttlSeconds) {
        if (!enabled()) {
            throw new IllegalStateException("CDN signing is not configured");
        }
        return sign(baseUrl + "/" + objectKey, Instant.now().getEpochSecond() + ttlSeconds, privateKey, keyPairId);
    }

    static String sign(String url, long expiresEpochSeconds, PrivateKey key, String keyPairId) {
        String policy = "{\"Statement\":[{\"Resource\":\"" + url + "\",\"Condition\":{\"DateLessThan\":{\"AWS:EpochTime\":"
                + expiresEpochSeconds + "}}}]}";
        try {
            Signature rsa = Signature.getInstance("SHA1withRSA");   // CloudFront signed URLs require RSA-SHA1
            rsa.initSign(key);
            rsa.update(policy.getBytes(StandardCharsets.UTF_8));
            return url + "?Expires=" + expiresEpochSeconds + "&Signature=" + cloudFrontBase64(rsa.sign()) + "&Key-Pair-Id=" + keyPairId;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign CDN URL", e);
        }
    }

    /** CloudFront's URL-safe Base64: '+' -> '-', '=' -> '_', '/' -> '~'. */
    static String cloudFrontBase64(byte[] raw) {
        return Base64.getEncoder().encodeToString(raw).replace('+', '-').replace('=', '_').replace('/', '~');
    }

    static PrivateKey parsePrivateKey(String pem) {
        try {
            String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("oep.cdn.private-key-b64 is not a valid PKCS#8 RSA key", e);
        }
    }
}
