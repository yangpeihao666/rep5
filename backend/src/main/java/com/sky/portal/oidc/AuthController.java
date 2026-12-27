package com.sky.portal.oidc;

import com.sky.portal.config.PortalProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OIDC 授权码 + PKCE 登录/回调/退出（public client，无 client secret）。
 *
 * 流程：/api/auth/login 生成 state/nonce/code_verifier 存 Session → 302 到 Keycloak；
 * Keycloak 回调 /api/auth/callback?code&state → 校验 state → 带 code_verifier 换令牌 →
 * 验 id_token（JWKS+iss/aud/exp+nonce）→ 用户与令牌存服务端 Session → 302 回门户首页。
 * code/state 只出现在回调 URL 一次，处理后立即重定向到无参首页，避免进浏览器历史/日志留存。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final PortalProperties props;
    private final IdTokenVerifier idTokenVerifier;
    private final TokenRefresher tokenRefresher;
    private final RestTemplate restTemplate = new RestTemplate();

    public AuthController(PortalProperties props, IdTokenVerifier idTokenVerifier,
                          TokenRefresher tokenRefresher) {
        this.props = props;
        this.idTokenVerifier = idTokenVerifier;
        this.tokenRefresher = tokenRefresher;
    }

    private String issuer() {
        return IdTokenVerifier.trimSlash(props.getOidc().getIssuer());
    }

    /** 登录跳转：构造 Keycloak 授权端点 URL（PKCE S256 + state + nonce）。 */
    @GetMapping("/login")
    public ResponseEntity<Void> login(HttpServletRequest request) {
        if (!props.getOidc().isEnabled()) {
            // OIDC 关闭：前端应走演示登录；此处直接回登录页并带标记
            return redirect(URI.create(prefix(request) + "/login?oidc=disabled"));
        }
        String state = Pkce.newStateOrNonce();
        String nonce = Pkce.newStateOrNonce();
        String verifier = Pkce.newCodeVerifier();
        HttpSession session = request.getSession(true);
        session.setAttribute(SessionKeys.STATE, state);
        session.setAttribute(SessionKeys.NONCE, nonce);
        session.setAttribute(SessionKeys.CODE_VERIFIER, verifier);

        URI uri = UriComponentsBuilder
                .fromHttpUrl(issuer() + "/protocol/openid-connect/auth")
                .queryParam("client_id", props.getOidc().getClientId())
                .queryParam("response_type", "code")
                .queryParam("scope", props.getOidc().getScope())
                .queryParam("redirect_uri", props.getOidc().getRedirectUri())
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("code_challenge", Pkce.codeChallengeS256(verifier))
                .queryParam("code_challenge_method", "S256")
                .build().encode().toUri();
        return redirect(uri);
    }

    /** Keycloak 回调：校验 state → 换令牌 → 验 id_token → 建会话 → 回首页。 */
    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error,
                                         HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (error != null || code == null || session == null) {
            log.warn("OIDC 回调异常 error={}", error);
            return redirect(URI.create(prefix(request) + "/login?error=oidc_callback"));
        }
        String expectedState = (String) session.getAttribute(SessionKeys.STATE);
        String expectedNonce = (String) session.getAttribute(SessionKeys.NONCE);
        String verifier = (String) session.getAttribute(SessionKeys.CODE_VERIFIER);
        // 一次性材料用后即清，防重放
        session.removeAttribute(SessionKeys.STATE);
        session.removeAttribute(SessionKeys.NONCE);
        session.removeAttribute(SessionKeys.CODE_VERIFIER);

        if (!Pkce.constantTimeEquals(expectedState, state)) {
            log.warn("OIDC state 校验失败，拒绝登录");
            return redirect(URI.create(prefix(request) + "/login?error=state_mismatch"));
        }
        try {
            Map<String, Object> tokens = exchangeCode(code, verifier);
            String idToken = (String) tokens.get("id_token");
            Map<String, Object> claims = idTokenVerifier.verify(idToken, expectedNonce);

            // 防 Session 固定攻击：登录成功后轮换 Session id
            request.changeSessionId();
            session.setAttribute(SessionKeys.USER, userFromClaims(claims));
            // access + refresh + 到期时刻统一落服务端 Session，供静默刷新（见 TokenRefresher）
            TokenRefresher.storeTokens(session, tokens, System.currentTimeMillis());
            log.info("门户登录成功 user={}", claims.get("preferred_username"));
            return redirect(URI.create(prefix(request) + "/"));
        } catch (Exception e) {
            log.warn("OIDC 换令牌/验签失败 err={}", e.getClass().getSimpleName());
            return redirect(URI.create(prefix(request) + "/login?error=token_exchange"));
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> exchangeCode(String code, String verifier) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", props.getOidc().getClientId());
        form.add("code", code);
        form.add("redirect_uri", props.getOidc().getRedirectUri());
        form.add("code_verifier", verifier);
        ResponseEntity<Map> resp = restTemplate.postForEntity(
                issuer() + "/protocol/openid-connect/token",
                new HttpEntity<>(form, headers), Map.class);
        if (resp.getBody() == null) {
            throw new IllegalStateException("token 端点无响应体");
        }
        return resp.getBody();
    }

    /** 从 id_token claims 提取用户：realm_access.roles + 自定义属性。 */
    @SuppressWarnings("unchecked")
    static PortalUser userFromClaims(Map<String, Object> claims) {
        PortalUser u = new PortalUser();
        u.setUsername(str(claims.get("preferred_username")));
        String name = str(claims.get("name"));
        u.setDisplayName(name != null ? name : u.getUsername());
        u.setEmail(str(claims.get("email")));
        u.setStoreCode(str(claims.get("storeCode")));
        u.setRegionCode(str(claims.get("regionCode")));
        u.setCostCenter(str(claims.get("costCenter")));
        List<String> roles = new ArrayList<>();
        Object realmAccess = claims.get("realm_access");
        if (realmAccess instanceof Map) {
            Object r = ((Map<String, Object>) realmAccess).get("roles");
            if (r instanceof List) {
                for (Object o : (List<Object>) r) {
                    // 过滤 Keycloak 内置角色，只保留业务角色
                    String role = String.valueOf(o);
                    if (!role.startsWith("default-roles-") && !"offline_access".equals(role)
                            && !"uma_authorization".equals(role)) {
                        roles.add(role);
                    }
                }
            }
        }
        u.setRoles(roles);
        return u;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    /**
     * 本地演示登录：仅 OIDC 关闭且 demo 开关开启时可用（生产严禁）。
     * 按角色构造演示用户，便于无 Keycloak 时联调卡片显隐与待办降级。
     */
    @GetMapping("/demo-login")
    public ResponseEntity<Map<String, Object>> demoLogin(
            @RequestParam(defaultValue = "group-admin") String role,
            HttpServletRequest request) {
        if (props.getOidc().isEnabled() || !props.getDemo().isEnabled()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "demo_disabled",
                            "message", "演示模式未开启（需 PORTAL_OIDC_ENABLED=false 且 PORTAL_DEMO_ENABLED=true）"));
        }
        PortalUser u = new PortalUser("demo-" + role, "演示用户（" + role + "）", List.of(role));
        u.setStoreCode("SH001");
        u.setRegionCode("EAST");
        u.setCostCenter("CC-SH001");
        u.setDemo(true);
        HttpSession session = request.getSession(true);
        session.setAttribute(SessionKeys.USER, u);
        // 演示模式无真实令牌：待办聚合会以无令牌调用下游，下游拒绝时按 unavailable 降级
        TokenRefresher.clearTokens(session);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("username", u.getUsername());
        body.put("roles", u.getRoles());
        return ResponseEntity.ok(body);
    }

    /**
     * 统一退出：清本地 Session，并返回 Keycloak end-session URL 由前端跳转。
     * 用 client_id + post_logout_redirect_uri（Keycloak 26 支持），刻意不带 id_token_hint，
     * 避免令牌进 URL/浏览器历史/代理日志。Keycloak 侧注销 SSO 会话后回门户登录页；
     * 三系统下次访问时因 SSO 会话已注销需重新登录（单点登出）。演示模式只清本地。
     */
    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        if (props.getOidc().isEnabled()) {
            UriComponentsBuilder b = UriComponentsBuilder
                    .fromHttpUrl(issuer() + "/protocol/openid-connect/logout")
                    .queryParam("post_logout_redirect_uri", props.getOidc().getPostLogoutRedirectUri())
                    .queryParam("client_id", props.getOidc().getClientId());
            body.put("logoutUrl", b.build().encode().toUriString());
        } else {
            body.put("logoutUrl", prefix(request) + "/login");
        }
        return ResponseEntity.ok(body);
    }

    /** nginx 子路径部署前缀（X-Forwarded-Prefix，如 /portal）；直连为空串。仅接受单段安全路径。 */
    private String prefix(HttpServletRequest request) {
        String p = request.getHeader("X-Forwarded-Prefix");
        return p != null && p.matches("/[A-Za-z0-9_-]+") ? p : "";
    }

    private ResponseEntity<Void> redirect(URI uri) {
        return ResponseEntity.status(HttpStatus.FOUND).location(uri).build();
    }
}
