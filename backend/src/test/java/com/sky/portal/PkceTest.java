package com.sky.portal;

import com.sky.portal.oidc.Pkce;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PKCE 与 state/nonce 校验逻辑单测。 */
class PkceTest {

    @Test
    void codeChallengeMatchesRfc7636Example() {
        // RFC 7636 附录 B 的官方测试向量
        String verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
                Pkce.codeChallengeS256(verifier));
    }

    @Test
    void verifierAndStateAreRandomAndUrlSafe() {
        String v1 = Pkce.newCodeVerifier();
        String v2 = Pkce.newCodeVerifier();
        assertNotEquals(v1, v2);
        assertTrue(v1.length() >= 43 && v1.length() <= 128);
        assertTrue(v1.matches("[A-Za-z0-9\\-_]+"), "须为 base64url 无填充");
        assertNotEquals(Pkce.newStateOrNonce(), Pkce.newStateOrNonce());
    }

    @Test
    void stateNonceValidationIsFailClosed() {
        assertTrue(Pkce.constantTimeEquals("abc123", "abc123"));
        assertFalse(Pkce.constantTimeEquals("abc123", "abc124"), "不符必须拒绝");
        assertFalse(Pkce.constantTimeEquals("abc123", null), "回调缺 state 必须拒绝");
        assertFalse(Pkce.constantTimeEquals(null, "abc123"), "Session 无 state 必须拒绝");
        assertFalse(Pkce.constantTimeEquals("", ""), "空串不得蒙混过关");
        assertFalse(Pkce.constantTimeEquals("abc", "abcd"), "长度不同必须拒绝");
    }
}
