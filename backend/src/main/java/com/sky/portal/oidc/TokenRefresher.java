package com.sky.portal.oidc;

import com.sky.portal.config.PortalProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import javax.servlet.http.HttpSession;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * SSO 令牌静默刷新：refresh_token 只存服务端 Session（浏览器永不接触），
 * access token 过期前（提前量 refreshSkewSeconds）或下游返回 401 时，
 * 用标准 refresh_token grant 向 Keycloak token 端点换新令牌。
 *
 * 口径：
 * - 不申请 offline_access scope：标准 refresh token 绑定 SSO 会话，
 *   受 realm 的 ssoSessionIdleTimeout（30 分钟）/ ssoSessionMaxLifespan（10 小时）约束，
 *   会话真正结束时刷新必然失败并要求重新登录，不做离线长效令牌。
 * - realm 开启 revokeRefreshToken（刷新即轮换、旧 refresh 立即作废），
 *   因此刷新必须在 Session 锁内串行执行并双重检查，避免并行请求拿同一
 *   refresh token 重复刷新导致后到者 invalid_grant 误判掉线。
 * - 刷新被明确拒绝（400/401/403，如 invalid_grant：SSO 会话已结束/被注销）
 *   → 清除本地令牌，返回 RELOGIN_REQUIRED，聚合接口据此给前端明确的
 *   re-login 信号，不静默失效。
 * - Keycloak 暂时不可达/5xx → REFRESH_UNAVAILABLE，保留旧令牌稍后重试，
 *   不把身份中心抖动误报成「登录过期」。
 * - 令牌只进 Session 与 Authorization 头，绝不打日志。
 */
@Component
public class TokenRefresher {
    private static final Logger log = LoggerFactory.getLogger(TokenRefresher.class);

    /** 刷新结果：调用方据此决定正常聚合 / 降级 / 要求重新登录。 */
    public enum Outcome {
        /** access token 尚在有效期（或已被并行请求刷新），无需动作。 */
        FRESH,
        /** 本次静默刷新成功，Session 已更新为新令牌。 */
        REFRESHED,
        /** 演示模式 / OIDC 关闭：无真实令牌，不刷新（待办按无令牌降级口径走）。 */
        NOT_APPLICABLE,
        /** refresh 被明确拒绝或无 refresh 可用：必须重新登录。 */
        RELOGIN_REQUIRED,
        /** 身份中心暂时不可达：保留旧令牌，聚合降级，稍后重试。 */
        REFRESH_UNAVAILABLE
    }

    /** token 端点调用抽象，供单测 mock（不连真实 Keycloak）。 */
    @FunctionalInterface
    public interface TokenEndpoint {
        Map<String, Object> postForm(String url, MultiValueMap<String, String> form) throws Exception;
    }

    /** token 端点 HTTP 失败（带状态码；0 表示网络层失败）。 */
    public static class TokenEndpointException extends RuntimeException {
        public final int status;

        public TokenEndpointException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final PortalProperties props;
    private TokenEndpoint endpoint = this::postFormViaHttp;
    private LongSupplier clock = System::currentTimeMillis;

    public TokenRefresher(PortalProperties props) {
        this.props = props;
    }

    void setEndpointForTest(TokenEndpoint endpoint) {
        this.endpoint = endpoint;
    }

    void setClockForTest(LongSupplier clock) {
        this.clock = clock;
    }

    /** 登录回调/刷新成功后统一落 Session：access + refresh（轮换）+ 到期时刻。 */
    public static void storeTokens(HttpSession session, Map<String, Object> tokens, long nowMs) {
        Object access = tokens.get("access_token");
        if (access != null) {
            session.setAttribute(SessionKeys.ACCESS_TOKEN, String.valueOf(access));
        }
        Object refresh = tokens.get("refresh_token");
        if (refresh != null) {
            // 轮换：新 refresh 覆盖旧的；端点未返回时保留旧值（兼容未开轮换的 realm）
            session.setAttribute(SessionKeys.REFRESH_TOKEN, String.valueOf(refresh));
        }
        Object idToken = tokens.get("id_token");
        if (idToken != null) {
            session.setAttribute(SessionKeys.ID_TOKEN, String.valueOf(idToken));
        }
        Object expiresIn = tokens.get("expires_in");
        long ttlMs = expiresIn instanceof Number ? ((Number) expiresIn).longValue() * 1000L : 0L;
        // expires_in 缺失时记 0（视为已过期），下次请求先刷新再聚合，fail-safe
        session.setAttribute(SessionKeys.ACCESS_TOKEN_EXPIRES_AT, nowMs + ttlMs);
    }

    /** 清除全部令牌（刷新被拒 / 退出时），用户对象保留与否由调用方决定。 */
    public static void clearTokens(HttpSession session) {
        session.removeAttribute(SessionKeys.ACCESS_TOKEN);
        session.removeAttribute(SessionKeys.REFRESH_TOKEN);
        session.removeAttribute(SessionKeys.ID_TOKEN);
        session.removeAttribute(SessionKeys.ACCESS_TOKEN_EXPIRES_AT);
    }

    public String accessToken(HttpSession session) {
        Object v = session == null ? null : session.getAttribute(SessionKeys.ACCESS_TOKEN);
        return v == null ? null : String.valueOf(v);
    }

    /** 过期前静默刷新：距到期不足提前量（含已过期）才真正调 token 端点。 */
    public Outcome ensureFresh(HttpSession session) {
        if (notApplicable(session)) return Outcome.NOT_APPLICABLE;
        synchronized (session) {
            if (!expiringSoon(session)) return Outcome.FRESH;
            return doRefresh(session);
        }
    }

    /**
     * 下游 401 后强制刷新一次。usedToken 为下游拒绝的那枚 access token：
     * 若 Session 中已是另一枚（并行请求刚刷新过），直接视为已刷新，
     * 不再重复消费轮换型 refresh token。
     */
    public Outcome refreshAfterUnauthorized(HttpSession session, String usedToken) {
        if (notApplicable(session)) return Outcome.NOT_APPLICABLE;
        synchronized (session) {
            String current = accessToken(session);
            if (current != null && usedToken != null && !current.equals(usedToken)) {
                return Outcome.REFRESHED;
            }
            return doRefresh(session);
        }
    }

    private boolean notApplicable(HttpSession session) {
        if (session == null || !props.getOidc().isEnabled()) return true;
        Object u = session.getAttribute(SessionKeys.USER);
        return u instanceof PortalUser && ((PortalUser) u).isDemo();
    }

    private boolean expiringSoon(HttpSession session) {
        Object exp = session.getAttribute(SessionKeys.ACCESS_TOKEN_EXPIRES_AT);
        if (!(exp instanceof Number)) return true; // 无到期记录：先刷新确认
        long skewMs = props.getOidc().getRefreshSkewSeconds() * 1000L;
        return ((Number) exp).longValue() - clock.getAsLong() <= skewMs;
    }

    /** 必须在 Session 锁内调用。 */
    private Outcome doRefresh(HttpSession session) {
        Object refresh = session.getAttribute(SessionKeys.REFRESH_TOKEN);
        if (refresh == null || String.valueOf(refresh).isEmpty()) {
            // 无 refresh 可用（旧会话/未下发）：access 还没过期可继续用，否则只能重登
            if (accessToken(session) != null && !expired(session)) return Outcome.FRESH;
            clearTokens(session);
            return Outcome.RELOGIN_REQUIRED;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("client_id", props.getOidc().getClientId());
        form.add("refresh_token", String.valueOf(refresh));
        String url = IdTokenVerifier.trimSlash(props.getOidc().getIssuer())
                + "/protocol/openid-connect/token";
        try {
            Map<String, Object> tokens = endpoint.postForm(url, form);
            if (tokens == null || tokens.get("access_token") == null) {
                log.warn("令牌刷新响应缺少 access_token，按暂时不可用降级");
                return Outcome.REFRESH_UNAVAILABLE;
            }
            storeTokens(session, tokens, clock.getAsLong());
            log.info("SSO 令牌静默刷新成功");
            return Outcome.REFRESHED;
        } catch (TokenEndpointException e) {
            if (e.status == 400 || e.status == 401 || e.status == 403) {
                // invalid_grant 等明确拒绝：SSO 会话已结束/refresh 已轮换作废，必须重登
                log.warn("令牌刷新被拒绝 status={}，要求重新登录", e.status);
                clearTokens(session);
                return Outcome.RELOGIN_REQUIRED;
            }
            log.warn("令牌刷新暂时失败 status={}，保留旧令牌降级", e.status);
            return Outcome.REFRESH_UNAVAILABLE;
        } catch (Exception e) {
            log.warn("令牌刷新异常 err={}，保留旧令牌降级", e.getClass().getSimpleName());
            return Outcome.REFRESH_UNAVAILABLE;
        }
    }

    private boolean expired(HttpSession session) {
        Object exp = session.getAttribute(SessionKeys.ACCESS_TOKEN_EXPIRES_AT);
        return !(exp instanceof Number)
                || ((Number) exp).longValue() <= clock.getAsLong();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<String, Object> postFormViaHttp(String url, MultiValueMap<String, String> form) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(props.getOidc().getRefreshTimeoutMs());
        f.setReadTimeout(props.getOidc().getRefreshTimeoutMs());
        RestTemplate rt = new RestTemplate(f);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        try {
            ResponseEntity<Map> resp = rt.postForEntity(url, new HttpEntity<>(form, headers), Map.class);
            return resp.getBody();
        } catch (HttpStatusCodeException e) {
            throw new TokenEndpointException(e.getRawStatusCode(), "token 端点拒绝刷新");
        } catch (RuntimeException e) {
            // 网络层失败（连接拒绝/超时）：状态码 0，上层按暂时不可用处理
            throw new TokenEndpointException(0, "token 端点不可达");
        }
    }
}
