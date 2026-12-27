package com.sky.portal.portal;

import com.sky.portal.config.PortalProperties;
import com.sky.portal.oidc.PortalUser;
import com.sky.portal.oidc.SessionKeys;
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
import java.util.stream.Collectors;

/**
 * 门户数据接口：当前用户、系统入口卡片、跨系统待办汇总。
 * 未登录一律 401（前端据此跳登录页）；令牌永不出现在响应中。
 */
@RestController
@RequestMapping("/api")
public class PortalController {
    private final PortalProperties props;
    private final SystemCatalog catalog;
    private final TodoAggregator todoAggregator;

    public PortalController(PortalProperties props, SystemCatalog catalog,
                            TodoAggregator todoAggregator) {
        this.props = props;
        this.catalog = catalog;
        this.todoAggregator = todoAggregator;
    }

    private PortalUser currentUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (PortalUser) session.getAttribute(SessionKeys.USER);
    }

    private ResponseEntity<Map<String, Object>> unauthorized() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", false);
        body.put("oidcEnabled", props.getOidc().isEnabled());
        body.put("demoEnabled", !props.getOidc().isEnabled() && props.getDemo().isEnabled());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
    }

    /** 当前用户信息（前端首页展示 + 判断登录态）。 */
    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(HttpServletRequest request) {
        PortalUser u = currentUser(request);
        if (u == null) return unauthorized();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", true);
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
     * 跨系统待办汇总：带 access token 调各系统（含 HR 8085）GET /api/portal/todos 并聚合。
     * 单系统不可达降级为 unavailable（见 TodoAggregator），本接口恒 200（已登录时）。
     */
    @GetMapping("/portal/todos")
    public ResponseEntity<?> todos(HttpServletRequest request) {
        PortalUser u = currentUser(request);
        if (u == null) return unauthorized();
        HttpSession session = request.getSession(false);
        String accessToken = session == null ? null
                : (String) session.getAttribute(SessionKeys.ACCESS_TOKEN);
        List<Map<String, Object>> systems = todoAggregator.aggregate(u.getRoles(), accessToken);
        int total = systems.stream()
                .mapToInt(s -> s.get("total") instanceof Number
                        ? ((Number) s.get("total")).intValue() : 0)
                .sum();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", total);
        body.put("systems", systems);
        return ResponseEntity.ok(body);
    }
}
