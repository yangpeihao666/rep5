package com.sky.portal.oidc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * PKCE（RFC 7636）与 state/nonce 生成、校验工具。
 * 安全口径：code_verifier 只存服务端 Session，绝不下发浏览器；
 * state 防 CSRF、nonce 防 id_token 重放，校验均用常量时间比较。
 */
public final class Pkce {
    private static final SecureRandom RANDOM = new SecureRandom();

    private Pkce() {}

    /** 生成 43~128 字符的 code_verifier（32 字节随机数 base64url 无填充 = 43 字符）。 */
    public static String newCodeVerifier() {
        return randomUrlSafe(32);
    }

    /** code_challenge = BASE64URL(SHA256(ASCII(code_verifier)))，方法 S256。 */
    public static String codeChallengeS256(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** state / nonce：32 字节随机数 base64url。 */
    public static String newStateOrNonce() {
        return randomUrlSafe(32);
    }

    private static String randomUrlSafe(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /**
     * 常量时间比较校验 state/nonce。任一为 null/空即失败（fail-closed）。
     * 用 MessageDigest.isEqual 避免时序侧信道。
     */
    public static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || expected.isEmpty() || actual == null || actual.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
