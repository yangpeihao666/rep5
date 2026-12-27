package com.sky.portal;

import com.sky.portal.config.PortalProperties;
import com.sky.portal.portal.SystemCatalog;
import com.sky.portal.portal.TodoAggregator;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 待办聚合降级单测：单系统失败只降级该卡片，其余正常。 */
class TodoAggregatorTest {

    private TodoAggregator aggregator() {
        PortalProperties props = new PortalProperties();
        props.getSystems().setOrderingBaseUrl("http://localhost:8080");
        props.getSystems().setErpBaseUrl("http://localhost:8081");
        props.getSystems().setMesBaseUrl("http://localhost:8084");
        props.getSystems().setHrBaseUrl("http://localhost:8085");
        props.getSystems().setTmsBaseUrl("http://localhost:8086");
        props.getSystems().setWmsBaseUrl("http://localhost:8087");
        props.getSystems().setFinanceBaseUrl("http://localhost:8082");
        props.getSystems().setOrderingEntryUrl("http://localhost:8080/");
        props.getSystems().setErpEntryUrl("http://localhost:8081/");
        props.getSystems().setMesEntryUrl("http://localhost:5176/");
        props.getSystems().setHrEntryUrl("http://localhost:8085/");
        props.getSystems().setTmsEntryUrl("http://localhost:5178/");
        props.getSystems().setWmsEntryUrl("http://localhost:5179/");
        props.getSystems().setFinanceEntryUrl("http://localhost:8082/");
        props.getTodos().setConnectTimeoutMs(200);
        props.getTodos().setReadTimeoutMs(500);
        return new TodoAggregator(props, new SystemCatalog(props));
    }

    /** 通过反射注入假下游（setClientForTest 为包内可见，测试在不同包）。 */
    private void inject(TodoAggregator agg, TodoAggregator.TodoClient client) throws Exception {
        Method m = TodoAggregator.class.getDeclaredMethod(
                "setClientForTest", TodoAggregator.TodoClient.class);
        m.setAccessible(true);
        m.invoke(agg, client);
    }

    @Test
    void oneSystemDownDegradesOnlyThatCard() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            if (url.contains("8081")) {
                throw new RuntimeException("连接被拒绝（模拟 ERP 不可达）");
            }
            String system = url.contains("8080") ? "ordering"
                    : url.contains("8084") ? "mes"
                    : url.contains("8085") ? "hr"
                    : url.contains("8086") ? "tms"
                    : url.contains("8087") ? "wms" : "finance";
            return Map.of("system", system, "total", 3,
                    "items", List.of(Map.of("title", "待处理", "count", 3, "link", "/todo")));
        });

        List<Map<String, Object>> result = agg.aggregate(List.of("group-admin"), "token-x");

        assertEquals(7, result.size(), "七系统都应有结果，不整页报错");
        assertEquals("ok", result.get(0).get("status"));
        assertEquals(3, result.get(0).get("total"));
        assertEquals("unavailable", result.get(1).get("status"), "ERP 应降级");
        assertEquals(0, result.get(1).get("total"));
        assertTrue(((List<?>) result.get(1).get("items")).isEmpty());
        assertEquals("mes", result.get(2).get("system"), "待办聚合自动含 MES");
        assertEquals("ok", result.get(2).get("status"), "MES 不受 ERP 故障影响");
        assertEquals("hr", result.get(3).get("system"), "待办聚合自动含 HR");
        assertEquals("ok", result.get(3).get("status"), "HR 不受 ERP 故障影响");
        assertEquals("tms", result.get(4).get("system"), "待办聚合自动含 TMS");
        assertEquals("ok", result.get(4).get("status"), "TMS 不受 ERP 故障影响");
        assertEquals("wms", result.get(5).get("system"), "待办聚合自动含 WMS");
        assertEquals("ok", result.get(5).get("status"), "WMS 不受 ERP 故障影响");
        assertEquals("ok", result.get(6).get("status"), "财务不受 ERP 故障影响");
    }

    @Test
    void allDownStillReturnsDegradedCards() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            throw new RuntimeException("全部不可达");
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("group-admin"), null);
        assertEquals(7, result.size());
        result.forEach(r -> assertEquals("unavailable", r.get("status")));
    }

    @Test
    void onlyVisibleSystemsAreQueried() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> Map.of("system", "erp", "total", 1, "items", List.of()));
        // 仓库角色只可见 ERP，不应调用订货/财务
        List<Map<String, Object>> result = agg.aggregate(List.of("warehouse"), "t");
        assertEquals(1, result.size());
        assertEquals("erp", result.get(0).get("system"));
    }

    @Test
    void productionRoleQueriesMesTodosOnly() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            // 只应调用 MES 后端 8084 的待办接口
            assertTrue(url.startsWith("http://localhost:8084/api/portal/todos"), url);
            return Map.of("system", "mes", "total", 2,
                    "items", List.of(Map.of("title", "待质检工单", "count", 2, "link", "/quality")));
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("quality"), "t");
        assertEquals(1, result.size());
        assertEquals("mes", result.get(0).get("system"));
        assertEquals("中央厨房 MES", result.get(0).get("displayName"));
        assertEquals(2, result.get(0).get("total"));
    }

    @Test
    void employeeRoleQueriesHrTodosOnly() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            // 只应调用 HR 后端 8085 的待办接口
            assertTrue(url.startsWith("http://localhost:8085/api/portal/todos"), url);
            return Map.of("system", "hr", "total", 1,
                    "items", List.of(Map.of("title", "待审批请假", "count", 1, "link", "/leave")));
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("employee"), "t");
        assertEquals(1, result.size());
        assertEquals("hr", result.get(0).get("system"));
        assertEquals("人事考勤系统", result.get(0).get("displayName"));
        assertEquals(1, result.get(0).get("total"));
    }

    @Test
    void driverRoleQueriesTmsTodosOnly() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            // 只应调用 TMS 后端 8086 的待办接口
            assertTrue(url.startsWith("http://localhost:8086/api/portal/todos"), url);
            return Map.of("system", "tms", "total", 2,
                    "items", List.of(Map.of("title", "待签收配送单", "count", 2, "link", "/tasks")));
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("driver"), "t");
        assertEquals(1, result.size());
        assertEquals("tms", result.get(0).get("system"));
        assertEquals("物流配送 TMS", result.get(0).get("displayName"));
        assertEquals(2, result.get(0).get("total"));
    }

    @Test
    void warehouseAdminQueriesWmsTodosOnlyAndWmsDownDegrades() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            // 只应调用 WMS 后端 8087 的待办接口（待上架/波次待拣/盘点差异待审/效期预警）
            assertTrue(url.startsWith("http://localhost:8087/api/portal/todos"), url);
            return Map.of("system", "wms", "total", 4,
                    "items", List.of(
                            Map.of("title", "待上架", "count", 1, "link", "/putaway"),
                            Map.of("title", "波次待拣", "count", 1, "link", "/waves"),
                            Map.of("title", "盘点差异待审", "count", 1, "link", "/stocktakes"),
                            Map.of("title", "效期预警", "count", 1, "link", "/expiry")));
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("warehouse-admin"), "t");
        assertEquals(1, result.size());
        assertEquals("wms", result.get(0).get("system"));
        assertEquals("仓储作业 WMS", result.get(0).get("displayName"));
        assertEquals(4, result.get(0).get("total"));
        // WMS 不可达只降级 WMS 一项，聚合恒返回（不拖垮整页）
        inject(agg, (url, token) -> { throw new RuntimeException("WMS 未启动"); });
        List<Map<String, Object>> degraded = agg.aggregate(List.of("group-admin"), "t");
        assertEquals(7, degraded.size());
        assertEquals("unavailable", degraded.get(5).get("status"));
        assertEquals("unavailable", degraded.get(0).get("status"),
                "本用例全部下游都抛错，故每项各自降级、聚合仍返回");
    }

    @Test
    void legacyResultWrappedBodyIsUnwrapped() throws Exception {
        // 旧版订货返回 Result 包装 {code,msg,data:{system,total,items}}，BFF 兜底解包
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> Map.of("code", 1, "msg", "success",
                "data", Map.of("system", "ordering", "total", 5,
                        "items", List.of(Map.of("title", "待审批订货单", "count", 5,
                                "link", "/admin/#/groupRequisitions")))));
        List<Map<String, Object>> result = agg.aggregate(List.of("store-manager"), "t");
        // store-manager 可见订货+ERP+HR+财务（与各系统准入对齐），四项均解包成功
        assertEquals(4, result.size());
        result.forEach(r -> {
            assertEquals("ok", r.get("status"));
            assertEquals(5, r.get("total"));
            assertEquals(1, ((List<?>) r.get("items")).size());
        });
    }

    @Test
    void malformedDownstreamBodyDegradesGracefully() throws Exception {
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> Map.of("unexpected", "shape"));
        List<Map<String, Object>> result = agg.aggregate(List.of("cashier"), "t");
        assertEquals(2, result.size(), "cashier 可见订货（只读）+财务，不可见 ERP");
        assertEquals("ok", result.get(0).get("status"));
        assertEquals(0, result.get(0).get("total"), "缺 total 按 0 处理，不抛错");
    }

    @Test
    void downstream401IsUnauthorizedNotUnavailableAndOthersStayOk() throws Exception {
        // 单系统 401 = 令牌过期（unauthorized/token_expired），与系统不可用区分，其余系统保留
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            if (url.contains("8081")) {
                throw new HttpClientErrorException(HttpStatus.UNAUTHORIZED, "expired",
                        new byte[0], StandardCharsets.UTF_8);
            }
            return Map.of("system", "x", "total", 1, "items", List.of());
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("group-admin"), "token-old");
        assertEquals(7, result.size());
        assertEquals("unauthorized", result.get(1).get("status"));
        assertEquals("token_expired", result.get(1).get("reason"));
        assertEquals("ok", result.get(0).get("status"), "其余系统不受单系统 401 影响");
        assertEquals("ok", result.get(6).get("status"));
    }

    @Test
    void unauthorizedRetryAfterRefreshSucceedsOnce() throws Exception {
        // 401 后静默刷新一次、只重试被拒系统；新令牌下恢复 ok
        TodoAggregator agg = aggregator();
        AtomicInteger erpCalls = new AtomicInteger();
        inject(agg, (url, token) -> {
            if (url.contains("8081")) {
                erpCalls.incrementAndGet();
                if (!"token-new".equals(token)) {
                    throw new HttpClientErrorException(HttpStatus.UNAUTHORIZED, "expired",
                            new byte[0], StandardCharsets.UTF_8);
                }
                return Map.of("system", "erp", "total", 2, "items", List.of());
            }
            return Map.of("system", "x", "total", 1, "items", List.of());
        });
        AtomicInteger refreshCalls = new AtomicInteger();
        List<Map<String, Object>> result = agg.aggregate(List.of("group-admin"), "token-old",
                used -> {
                    refreshCalls.incrementAndGet();
                    assertEquals("token-old", used);
                    return "token-new";
                });
        assertEquals(1, refreshCalls.get(), "只刷新一次");
        assertEquals(2, erpCalls.get(), "被拒系统重试一次");
        assertEquals("ok", result.get(1).get("status"));
        assertEquals(2, result.get(1).get("total"));
    }

    @Test
    void refreshFailureKeepsUnauthorizedDegradation() throws Exception {
        // 刷新失败（回调返回 null）：不重试，该项保持 unauthorized/token_expired 供前端提示重登
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            throw new HttpClientErrorException(HttpStatus.UNAUTHORIZED, "expired",
                    new byte[0], StandardCharsets.UTF_8);
        });
        List<Map<String, Object>> result = agg.aggregate(List.of("warehouse"), "token-old",
                used -> null);
        assertEquals(1, result.size());
        assertEquals("unauthorized", result.get(0).get("status"));
        assertEquals("token_expired", result.get(0).get("reason"));
    }

    @Test
    void forbiddenAndServerErrorAreDistinguished() throws Exception {
        // 403 = 无权限（unauthorized/forbidden，不触发刷新重试）；5xx = 系统不可用
        TodoAggregator agg = aggregator();
        inject(agg, (url, token) -> {
            if (url.contains("8080")) {
                throw new HttpClientErrorException(HttpStatus.FORBIDDEN, "forbidden",
                        new byte[0], StandardCharsets.UTF_8);
            }
            throw new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR, "boom",
                    new byte[0], StandardCharsets.UTF_8);
        });
        AtomicInteger refreshCalls = new AtomicInteger();
        List<Map<String, Object>> result = agg.aggregate(List.of("hq-purchasing"), "t",
                used -> { refreshCalls.incrementAndGet(); return "t2"; });
        assertEquals(0, refreshCalls.get(), "403 不应触发令牌刷新");
        assertEquals("unauthorized", result.get(0).get("status"));
        assertEquals("forbidden", result.get(0).get("reason"));
        assertEquals("unavailable", result.get(1).get("status"));
        assertEquals("http_500", result.get(1).get("reason"));
    }
}
