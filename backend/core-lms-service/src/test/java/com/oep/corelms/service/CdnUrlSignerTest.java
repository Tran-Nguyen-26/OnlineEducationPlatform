package com.oep.corelms.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CdnUrlSignerTest {

    private static KeyPair keyPair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    private static CdnUrlSigner configured(KeyPair kp, String baseUrl) {
        CdnUrlSigner signer = new CdnUrlSigner();
        String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(kp.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        ReflectionTestUtils.setField(signer, "baseUrl", baseUrl);
        ReflectionTestUtils.setField(signer, "keyPairId", "K123ABC");
        ReflectionTestUtils.setField(signer, "privateKeyB64", Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.UTF_8)));
        signer.init();
        return signer;
    }

    @Test
    void signedUrlCarriesAPolicySignatureThatTheMatchingPublicKeyVerifies() throws Exception {
        KeyPair kp = keyPair();
        CdnUrlSigner signer = configured(kp, "https://d111.cloudfront.net/");
        long before = System.currentTimeMillis() / 1000;

        String url = signer.sign("hls/abc/v0/seg_0001.ts", 7200);

        URI uri = URI.create(url);
        assertEquals("https", uri.getScheme());
        assertEquals("d111.cloudfront.net", uri.getHost());
        assertEquals("/hls/abc/v0/seg_0001.ts", uri.getPath());
        Map<String, String> q = Stream.of(uri.getRawQuery().split("&")).map(p -> p.split("=", 2)).collect(Collectors.toMap(p -> p[0], p -> p[1]));
        assertEquals("K123ABC", q.get("Key-Pair-Id"));
        long expires = Long.parseLong(q.get("Expires"));
        assertTrue(expires >= before + 7200 && expires <= before + 7203);

        // CloudFront rebuilds exactly this policy from the URL and checks the signature with the registered public key
        String resource = "https://d111.cloudfront.net/hls/abc/v0/seg_0001.ts";
        String policy = "{\"Statement\":[{\"Resource\":\"" + resource + "\",\"Condition\":{\"DateLessThan\":{\"AWS:EpochTime\":" + expires + "}}}]}";
        byte[] sig = Base64.getDecoder().decode(q.get("Signature").replace('-', '+').replace('_', '=').replace('~', '/'));
        Signature verify = Signature.getInstance("SHA1withRSA");
        verify.initVerify(kp.getPublic());
        verify.update(policy.getBytes(StandardCharsets.UTF_8));
        assertTrue(verify.verify(sig), "signature must verify against the public key registered in CloudFront");
        assertFalse(q.get("Signature").matches(".*[+=/].*"), "signature must use CloudFront's URL-safe alphabet");
    }

    @Test
    void aTamperedPathNoLongerVerifies() throws Exception {
        KeyPair kp = keyPair();
        String url = configured(kp, "https://d111.cloudfront.net").sign("hls/abc/v0/seg_0001.ts", 60);
        URI uri = URI.create(url);
        String sigPart = uri.getRawQuery().split("Signature=")[1].split("&")[0];
        long expires = Long.parseLong(uri.getRawQuery().split("Expires=")[1].split("&")[0]);
        String otherPolicy = "{\"Statement\":[{\"Resource\":\"https://d111.cloudfront.net/hls/OTHER/v0/seg_0001.ts\",\"Condition\":{\"DateLessThan\":{\"AWS:EpochTime\":" + expires + "}}}]}";
        Signature verify = Signature.getInstance("SHA1withRSA");
        verify.initVerify(kp.getPublic());
        verify.update(otherPolicy.getBytes(StandardCharsets.UTF_8));
        assertFalse(verify.verify(Base64.getDecoder().decode(sigPart.replace('-', '+').replace('_', '=').replace('~', '/'))));
    }

    @Test
    void isDisabledWithoutConfigurationAndRefusesToSign() {
        CdnUrlSigner signer = new CdnUrlSigner();
        ReflectionTestUtils.setField(signer, "baseUrl", "");
        ReflectionTestUtils.setField(signer, "keyPairId", "");
        ReflectionTestUtils.setField(signer, "privateKeyB64", "");
        signer.init();
        assertFalse(signer.enabled());
        assertThrows(IllegalStateException.class, () -> signer.sign("hls/x", 60));
    }

    @Test
    void rejectsAMalformedKeyAtStartup() {
        CdnUrlSigner signer = new CdnUrlSigner();
        ReflectionTestUtils.setField(signer, "baseUrl", "https://d.cloudfront.net");
        ReflectionTestUtils.setField(signer, "keyPairId", "K1");
        ReflectionTestUtils.setField(signer, "privateKeyB64", Base64.getEncoder().encodeToString("not a key".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalStateException.class, signer::init);
    }
}
