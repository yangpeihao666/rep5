package com.sky.portal;

import com.sky.portal.config.PortalProperties;
import com.sky.portal.oidc.PortalUser;
import com.sky.portal.oidc.SessionKeys;
import com.sky.portal.oidc.TokenRefresher;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SSO 静默刷新单测：mock token 端点，不连真实 Keycloak。
 * 覆盖过期前刷新+轮换、未过期不调用、invalid_grant 明确重登、
 * 身份中心不可达降级保留、401 强制刷新并发去重、演示模式不刷新。
 */
class TokenRefresherTest {

    private static final long NOW = 1_700_000_000_000L;

    private PortalProperties props() {
        PortalProperties p = new PortalProperties();
        p.getOidc().setEnabled(true);
        p.getOidc().setIssuer("http://localhost:8180/auth/realms/sky-group");
        p.getOidc().setClientId("portal");
        p.getOidc().setRefreshSkewSeconds(30);
        return p;
    }

    private TokenRefresher refresher(PortalProperties p, TokenRefresher.TokenEndpoint endpoint)
            throws Exception {
        TokenRefresher r = new TokenRefresher(p);
        Method setEndpoint = TokenRefresher.class.getDeclaredMethod(
                "setEndpointForTest", TokenRefresher.TokenEndpoint.class);
        setEndpoint.setAccessible(true);
        setEndpoint.invoke(r, endpoint);
        Method setClock = TokenRefresher.class.getDeclaredMethod(
                "setClockForTest", java.util.function.LongSupplier.class);
        setClock.setAccessible(true);
        AtomicLong clock = new AtomicLong(NOW);
        setClock.invoke(r, (java.util.function.LongSupplier) clock::get);
        return r;
    }

    /** 构造已登录会话：access 剩余有效期 remainingMs，带 refresh token。 */
    private MockHttpSession session(long remainingMs) {
        MockHttpSession s = new MockHttpSession();
        s.setAttribute(SessionKeys.USER, new PortalUser("store.manager", "店长", List.of("store-manager")));
        s.setAttribute(SessionKeys.ACCESS_TOKEN, "access-old");
        s.setAttribute(SessionKeys.REFRESH_TOKEN, "refresh-old");
        s.setAttribute(SessionKeys.ACCESS_TOKEN_EXPIRES_AT, NOW + remainingMs);
        return s;
    }

    @Test
    void notExpiringSoonDoesNotCallTokenEndpoint() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TokenRefresher r = refresher(props(), (url, form) -> {
            calls.incrementAndGet();
            return Map.of("access_token", "access-new", "expires_in", 300);
        });
        MockHttpSession s = session(240_000); // 还剩 4 分钟 > 30 秒提前量
        assertEquals(TokenRefresher.Outcome.FRESH, r.ensureFresh(s));
        assertEquals(0, calls.get(), "未临近过期不应调用 token 端点");
        assertEquals("access-old", s.getAttribute(SessionKeys.ACCESS_TOKEN));
    }

    @Test
    void expiringSoonRefreshesAndRotatesTokens() throws Exception {
        TokenRefresher r = refresher(props(), (url, form) -> {
            // 校验标准 refresh grant 形状：不带 offline_access scope
            assertEquals("http://localhost:8180/auth/realms/sky-group/protocol/openid-connect/token", url);
            assertEquals("refresh_token", form.getFirst("grant_type"));
            assertEquals("portal", form.getFirst("client_id"));
            assertEquals("refresh-old", form.getFirst("refresh_token"));
            assertNull(form.getFirst("scope"));
            return Map.of("access_token", "access-new", "refresh_token", "refresh-new",
                    "id_token", "id-new", "expires_in", 300);
        });
        MockHttpSession s = session(10_000); // 还剩 10 秒 < 提前量
        assertEquals(TokenRefresher.Outcome.REFRESHED, r.ensureFresh(s));
        assertEquals("access-new", s.getAttribute(SessionKeys.ACCESS_TOKEN));
        assertEquals("refresh-new", s.getAttribute(SessionKeys.REFRESH_TOKEN), "refresh 轮换落 Session");
        assertEquals(NOW + 300_000L, s.getAttribute(SessionKeys.ACCESS_TOKEN_EXPIRES_AT));
    }

    @Test
    void invalidGrantRequiresReloginAndClearsTokens() throws Exception {
        TokenRefresher r = refresher(props(), (url, form) -> {
            throw new TokenRefresher.TokenEndpointException(400, "invalid_grant（模拟 SSO 会话结束）");
        });
        MockHttpSession s = session(-1_000); // 已过期
        assertEquals(TokenRefresher.Outcome.RELOGIN_REQUIRED, r.ensureFresh(s));
        assertNull(s.getAttribute(SessionKeys.ACCESS_TOKEN), "刷新被拒须清令牌，不静默失效");
        assertNull(s.getAttribute(SessionKeys.REFRESH_TOKEN));
    }

    @Test
    void keycloakUnreachableDegradesAndKeepsTokens() throws Exception {
        TokenRefresher r = refresher(props(), (url, form) -> {
            throw new TokenRefresher.TokenEndpointException(0, "连接被拒绝（模拟 Keycloak 不可达）");
        });
        MockHttpSession s = session(5_000);
        assertEquals(TokenRefresher.Outcome.REFRESH_UNAVAILABLE, r.ensureFresh(s));
        assertEquals("access-old", s.getAttribute(SessionKeys.ACCESS_TOKEN),
                "身份中心抖动不误报过期，保留旧令牌稍后重试");
        assertEquals("refresh-old", s.getAttribute(SessionKeys.REFRESH_TOKEN));
    }

    @Test
    void refreshAfterUnauthorizedDedupesWhenTokenAlreadyRotated() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TokenRefresher r = refresher(props(), (url, form) -> {
            calls.incrementAndGet();
            return Map.of("access_token", "access-newer", "expires_in", 300);
        });
        MockHttpSession s = session(240_000);
        s.setAttribute(SessionKeys.ACCESS_TOKEN, "access-already-refreshed");
        // 下游拒绝的是旧令牌，Session 里已是并行请求刷新后的新令牌：不再消费 refresh
        assertEquals(TokenRefresher.Outcome.REFRESHED,
                r.refreshAfterUnauthorized(s, "access-old"));
        assertEquals(0, calls.get());
        // 拒绝的正是当前令牌时才强制刷新一次
        assertEquals(TokenRefresher.Outcome.REFRESHED,
                r.refreshAfterUnauthorized(s, "access-already-refreshed"));
        assertEquals(1, calls.get());
        assertEquals("access-newer", s.getAttribute(SessionKeys.ACCESS_TOKEN));
    }

    @Test
    void expiredWithoutRefreshTokenRequiresRelogin() throws Exception {
        TokenRefresher r = refresher(props(), (url, form) -> Map.of());
        MockHttpSession s = session(-1_000);
        s.removeAttribute(SessionKeys.REFRESH_TOKEN);
        assertEquals(TokenRefresher.Outcome.RELOGIN_REQUIRED, r.ensureFresh(s));
        assertNull(s.getAttribute(SessionKeys.ACCESS_TOKEN));
    }

    @Test
    void demoModeNeverRefreshes() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TokenRefresher r = refresher(props(), (url, form) -> {
            calls.incrementAndGet();
            return Map.of();
        });
        MockHttpSession s = session(-1_000);
        PortalUser demo = new PortalUser("demo-group-admin", "演示", List.of("group-admin"));
        demo.setDemo(true);
        s.setAttribute(SessionKeys.USER, demo);
        assertEquals(TokenRefresher.Outcome.NOT_APPLICABLE, r.ensureFresh(s));
        assertEquals(0, calls.get());
    }
}
