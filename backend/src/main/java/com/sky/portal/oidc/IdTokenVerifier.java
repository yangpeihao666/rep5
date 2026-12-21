package com.sky.portal.oidc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sky.portal.config.PortalProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * id_token 校验：JWKS RS256 验签（JDK 原生实现，零额外依赖）+ iss/aud/exp + nonce。
 * fail-closed：JWKS 拉不到、kid 不存在、签名不对、nonce 不符一律抛错，绝不放行。
 * 注：access token 不在此校验——它由三系统各自作为 resource server 验签。
 */
@Component
public class IdTokenVerifier {
    private final PortalProperties props;
    private final ObjectMapper mapper = new ObjectMapper();
    private final RestTemplate restTemplate = new RestTemplate();
    /** kid → 公钥缓存；Keycloak 轮换密钥后新 kid 会触发重新拉取 JWKS。 */
    private final Map<String, PublicKey> keyCache = new ConcurrentHashMap<>();

    public IdTokenVerifier(PortalProperties props) {
        this.props = props;
    }

    /**
     * 校验 id_token 并返回 claims（Map 形式）。
     *
     * @param idToken       Keycloak 签发的 id_token
     * @param expectedNonce 登录跳转时存入 Session 的 nonce
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> verify(String idToken, String expectedNonce) throws Exception {
        String[] parts = idToken == null ? new String[0] : idToken.split("\\.");
        if (parts.length != 3) {
            throw new SecurityException("id_token 格式不正确");
        }
        JsonNode header = mapper.readTree(base64UrlDecode(parts[0]));
        if (!"RS256".equals(header.path("alg").asText())) {
            throw new SecurityException("id_token alg 不是 RS256，拒绝（防 alg 混淆）");
        }
        String kid = header.path("kid").asText(null);
        PublicKey key = publicKeyFor(kid);
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initVerify(key);
        sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        if (!sig.verify(base64UrlDecode(parts[2]))) {
            throw new SecurityException("id_token 签名校验失败");
        }
        Map<String, Object> claims = mapper.readValue(base64UrlDecode(parts[1]), HashMap.class);
        validateClaims(claims, expectedNonce);
        return claims;
    }

    private void validateClaims(Map<String, Object> claims, String expectedNonce) {
        if (!props.getOidc().getIssuer().equals(claims.get("iss"))) {
            throw new SecurityException("id_token iss 不匹配");
        }
        Object aud = claims.get("aud");
        boolean audOk = props.getOidc().getClientId().equals(aud)
                || (aud instanceof java.util.List
                    && ((java.util.List<?>) aud).contains(props.getOidc().getClientId()));
        if (!audOk) {
            throw new SecurityException("id_token aud 不匹配");
        }
        Object exp = claims.get("exp");
        if (!(exp instanceof Number)
                || ((Number) exp).longValue() < System.currentTimeMillis() / 1000L) {
            throw new SecurityException("id_token 已过期或缺 exp");
        }
        Object nonce = claims.get("nonce");
        if (!Pkce.constantTimeEquals(expectedNonce, nonce == null ? null : nonce.toString())) {
            throw new SecurityException("id_token nonce 校验失败");
        }
    }

    private PublicKey publicKeyFor(String kid) throws Exception {
        if (kid == null) {
            throw new SecurityException("id_token 缺 kid");
        }
        PublicKey cached = keyCache.get(kid);
        if (cached != null) {
            return cached;
        }
        String jwksUri = trimSlash(props.getOidc().getIssuer()) + "/protocol/openid-connect/certs";
        String body = restTemplate.getForObject(jwksUri, String.class);
        JsonNode keys = mapper.readTree(body).path("keys");
        for (JsonNode jwk : keys) {
            if (!"RSA".equals(jwk.path("kty").asText())) {
                continue;
            }
            BigInteger n = new BigInteger(1, base64UrlDecode(jwk.path("n").asText()));
            BigInteger e = new BigInteger(1, base64UrlDecode(jwk.path("e").asText()));
            PublicKey key = KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(n, e));
            keyCache.put(jwk.path("kid").asText(), key);
        }
        PublicKey key = keyCache.get(kid);
        if (key == null) {
            throw new SecurityException("JWKS 中无对应 kid 的公钥");
        }
        return key;
    }

    private static byte[] base64UrlDecode(String s) {
        return Base64.getUrlDecoder().decode(s);
    }

    static String trimSlash(String s) {
        return s != null && s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
