package com.sky.portal.portal;

import com.sky.portal.config.PortalProperties;
import com.sky.portal.oidc.PortalUser;
import com.sky.portal.oidc.SessionKeys;
import com.sky.portal.oidc.TokenRefresher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * 门户数据接口：当前用户、系统入口卡片、跨系统待办汇总、事件核对预留位。
 *
 * 登录态三种状态前端可辨（authState 字段）：
 * - unauthenticated：无门户会话 → 401，前端跳登录页；
 * - token_expired：会话在但 refresh 被拒（SSO 会话已结束）→ 401（/me、/todos
 *   预刷新阶段）或 200 顶层 reLoginRequired=true（聚合中途刷新被拒、保留
 *   已成功系统的待办），前端明确提示重新登录，不静默失效；
 * - ok / demo / refresh_unavailable：正常聚合（refresh_unavailable 为身份中心
 *   暂时不可达、保留旧令牌降级，不误报过期）。
 * access token 过期前由 TokenRefresher 静默刷新；令牌永不出现在响应中。
 */
@RestController
@RequestMapping("/api")
public class PortalController {
    private final PortalProperties props;
    private final SystemCatalog catalog;
    private final TodoAggregator todoAggregator;
    private final TokenRefresher tokenRefresher;

    public PortalController(PortalProperties props, SystemCatalog catalog,
                            TodoAggregator todoAggregator, TokenRefresher tokenRefresher) {
        this.props = props;
        this.catalog = catalog;
        this.todoAggregator = todoAggregator;
        this.tokenRefresher = tokenRefresher;
    }

    private PortalUser currentUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (PortalUser) session.getAttribute(SessionKeys.USER);
    }

    private ResponseEntity<Map<String, Object>> unauthorized() {
        return unauthorized("unauthenticated", "not_authenticated");
    }

    /** 401 统一形状：authState/error 区分未登录与令牌过期，reLoginRequired 为明确重登信号。 */
    private ResponseEntity<Map<String, Object>> unauthorized(String authState, String error) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", false);
        body.put("authState", authState);
        body.put("error", error);
        body.put("reLoginRequired", true);
        body.put("loginUrl", "/api/auth/login");
        body.put("oidcEnabled", props.getOidc().isEnabled());
        body.put("demoEnabled", !props.getOidc().isEnabled() && props.getDemo().isEnabled());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
    }

    /**
     * 请求前静默刷新判定：返回 null 表示可继续（已刷新/未过期/演示/身份中心
     * 暂时不可达降级），非 null 为应直接返回的 401（refresh 被明确拒绝）。
     */
    private ResponseEntity<Map<String, Object>> refreshGate(HttpServletRequest request,
                                                            AtomicReference<String> authStateOut) {
        HttpSession session = request.getSession(false);
        TokenRefresher.Outcome outcome = tokenRefresher.ensureFresh(session);
        switch (outcome) {
            case RELOGIN_REQUIRED:
                return unauthorized("token_expired", "token_expired");
            case NOT_APPLICABLE:
                authStateOut.set("demo");
                return null;
            case REFRESH_UNAVAILABLE:
                authStateOut.set("refresh_unavailable");
                return null;
            default:
                authStateOut.set("ok");
                return null;
        }
    }

    /** 当前用户信息（前端首页展示 + 判断登录态）。 */
    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(HttpServletRequest request) {
        PortalUser u = currentUser(request);
        if (u == null) return unauthorized();
        // 首页首个请求即做过期前静默刷新；refresh 被拒明确 401 提示重登
        AtomicReference<String> authState = new AtomicReference<>("ok");
        ResponseEntity<Map<String, Object>> gate = refreshGate(request, authState);
        if (gate != null) return gate;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", true);
        body.put("authState", authState.get());
        body.put("reLoginRequired", false);
        body.put("username", u.getUsername());
        body.put("displayName", u.getDisplayName());
        body.put("email", u.getEmail());
        body.put("roles", u.getRoles());
        body.put("storeCode", u.getStoreCode());
        body.put("regionCode", u.getRegionCode());
        body.put("costCenter", u.getCostCenter());
        body.put("demo", u.isDemo());
        return ResponseEntity.ok(body);
    }

    /** 系统入口卡片（按角色显隐，规则见 SystemCatalog）。 */
    @GetMapping("/portal/cards")
    public ResponseEntity<?> cards(HttpServletRequest request) {
        PortalUser u = currentUser(request);
        if (u == null) return unauthorized();
        List<Map<String, Object>> cards = catalog.visibleSystems(u.getRoles()).stream()
                .map(SystemCatalog.SystemDef::toCard)
                .collect(Collectors.toList());
        return ResponseEntity.ok(Map.of("cards", cards));
    }

    /**
     * 跨系统待办汇总：先静默刷新（过期前），再带 access token 并行调各系统
     * GET /api/portal/todos；单系统 401 触发一次强制刷新并只重试被拒系统，
     * 单系统不可用只降级该项（status/reason 见 TodoAggregator）。
     * 刷新在聚合前被明确拒绝 → 401 + authState=token_expired；
     * 聚合中途刷新被拒 → 200 保留已成功待办 + 顶层 reLoginRequired=true。
     */
    @GetMapping("/portal/todos")
    public ResponseEntity<?> todos(HttpServletRequest request) {
        PortalUser u = currentUser(request);
        if (u == null) return unauthorized();
        AtomicReference<String> authState = new AtomicReference<>("ok");
        ResponseEntity<Map<String, Object>> gate = refreshGate(request, authState);
        if (gate != null) return gate;
        HttpSession session = request.getSession(false);
        String accessToken = tokenRefresher.accessToken(session);
        AtomicReference<TokenRefresher.Outcome> retryOutcome = new AtomicReference<>();
        List<Map<String, Object>> systems = todoAggregator.aggregate(u.getRoles(), accessToken,
                usedToken -> {
                    // 下游 401：强制刷新一次；成功返回新令牌供重试，失败返回 null 保留降级项
                    TokenRefresher.Outcome o = tokenRefresher.refreshAfterUnauthorized(session, usedToken);
                    retryOutcome.set(o);
                    return (o == TokenRefresher.Outcome.REFRESHED
                            || o == TokenRefresher.Outcome.FRESH)
                            ? tokenRefresher.accessToken(session) : null;
                });
        int total = systems.stream()
                .mapToInt(x -> x.get("total") instanceof Number
                        ? ((Number) x.get("total")).intValue() : 0)
                .sum();
        boolean reLogin = retryOutcome.get() == TokenRefresher.Outcome.RELOGIN_REQUIRED;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", total);
        body.put("systems", systems);
        body.put("authState", reLogin ? "token_expired" : authState.get());
        body.put("reLoginRequired", reLogin);
        if (reLogin) body.put("loginUrl", "/api/auth/login");
        return ResponseEntity.ok(body);
    }

    /**
     * 跨系统事件核对报表（预留展示位）：口径见 docs/事件契约总表.md「事件核对报表」——
     * 按日、按 topic/eventType 对比生产计数与各消费者消费计数（成功/幂等跳过/失败/死信），
     * 差异超阈值告警。门户不直连 Kafka/各系统库：后续由各系统暴露
     * GET /api/portal/event-stats?date= 后 BFF 聚合填充 rows；
     * 未接入前明确返回 status=not_connected 与空 rows，前端展示预留位而非假数据。
     */
    @GetMapping("/portal/event-health")
    public ResponseEntity<?> eventHealth(HttpServletRequest request) {
        PortalUser u = currentUser(request);
        if (u == null) return unauthorized();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "not_connected");
        body.put("date", LocalDate.now().toString());
        body.put("rows", new ArrayList<>());
        body.put("contractRef", "docs/事件契约总表.md");
        body.put("message", "事件核对数据源未接入：待各系统暴露 event-stats 后按契约总表口径聚合展示");
        return ResponseEntity.ok(body);
    }
}
