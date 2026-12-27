package com.sky.portal.portal;

import com.sky.portal.config.PortalProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 跨系统待办聚合：带用户 access token 并行调各系统待办 API（含中央厨房 MES 与人事考勤 HR）。
 *
 * 约定（与三系统子任务对齐）：GET {base}/api/portal/todos
 *   Authorization: Bearer <access_token>
 *   响应：{"system":"ordering","total":3,"items":[{"title":"待审批订货单","count":3,"link":"/orders?status=pending"}]}
 *   （顶层格式为统一契约；兼容旧 Result 包装 {"code":1,"msg":...,"data":{...}} 兜底解析）
 *
 * 降级口径（三种状态前端可辨）：
 * - ok：正常返回待办；
 * - unauthorized + reason=token_expired（下游 401）/ forbidden（下游 403）：
 *   令牌问题而非系统故障。401 时先经 TokenRefresher 静默刷新一次并只重试
 *   被拒的系统；刷新后仍 401 或刷新被拒，由聚合接口顶层给 re-login 信号。
 * - unavailable + reason=timeout/unavailable/http_<码>：系统不可用/超时/5xx，
 *   只降级该项，其余系统正常，绝不整页报错。
 * 未登录不在本类处理（PortalController 直接 401 + authState=unauthenticated）。
 * 只聚合当前用户可见的系统（不可见不调用、不泄露存在性细节）。
 * 令牌只进 Authorization 头，绝不拼 URL、绝不打日志。
 */
@Component
public class TodoAggregator {
    private static final Logger log = LoggerFactory.getLogger(TodoAggregator.class);

    private final PortalProperties props;
    private final SystemCatalog catalog;
    private final ExecutorService pool = Executors.newFixedThreadPool(5, r -> {
        Thread t = new Thread(r, "portal-todos");
        t.setDaemon(true);
        return t;
    });

    public TodoAggregator(PortalProperties props, SystemCatalog catalog) {
        this.props = props;
        this.catalog = catalog;
    }

    /** 供单测注入的下游调用抽象（默认走 RestTemplate）。 */
    @FunctionalInterface
    public interface TodoClient {
        @SuppressWarnings("rawtypes")
        Map fetch(String url, String accessToken) throws Exception;
    }

    private TodoClient client = this::fetchViaHttp;

    void setClientForTest(TodoClient client) {
        this.client = client;
    }

    @SuppressWarnings("rawtypes")
    private Map fetchViaHttp(String url, String accessToken) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(props.getTodos().getConnectTimeoutMs());
        f.setReadTimeout(props.getTodos().getReadTimeoutMs());
        RestTemplate rt = new RestTemplate(f);
        HttpHeaders headers = new HttpHeaders();
        if (accessToken != null && !accessToken.isEmpty()) {
            headers.setBearerAuth(accessToken);
        }
        headers.set("Accept", "application/json");
        ResponseEntity<Map> resp = rt.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        return resp.getBody();
    }

    /**
     * 401 后刷新令牌的回调：入参为被下游拒绝的 access token，
     * 返回刷新后的新令牌；刷新失败/不适用返回 null（不再重试）。
     */
    @FunctionalInterface
    public interface TokenRefresherCallback {
        String refresh(String usedToken);
    }

    /**
     * 聚合当前用户可见系统的待办（无 401 重试的兼容入口）。
     *
     * @return 每系统一项：{system,displayName,status:ok|unauthorized|unavailable,
     *         reason?:token_expired|forbidden|timeout|unavailable|http_<码>,total,items}
     */
    public List<Map<String, Object>> aggregate(List<String> roles, String accessToken) {
        return aggregate(roles, accessToken, null);
    }

    /**
     * 带 401 静默刷新重试的聚合：首轮并行调用；出现 401（token_expired）时
     * 只刷新一次令牌，并只重试被拒的系统（其余结果保留），重试仍 401 则
     * 该项保持 unauthorized，由调用方结合刷新结果决定是否要求重新登录。
     */
    public List<Map<String, Object>> aggregate(List<String> roles, String accessToken,
                                               TokenRefresherCallback refresher) {
        List<SystemCatalog.SystemDef> visible = catalog.visibleSystems(roles);
        List<Map<String, Object>> out = fetchAll(visible, accessToken);
        List<Integer> unauthorizedIdx = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            if ("unauthorized".equals(out.get(i).get("status"))
                    && "token_expired".equals(out.get(i).get("reason"))) {
                unauthorizedIdx.add(i);
            }
        }
        if (refresher != null && !unauthorizedIdx.isEmpty()) {
            String newToken = refresher.refresh(accessToken);
            if (newToken != null && !newToken.equals(accessToken)) {
                List<SystemCatalog.SystemDef> retryDefs = new ArrayList<>();
                for (int i : unauthorizedIdx) retryDefs.add(visible.get(i));
                List<Map<String, Object>> retried = fetchAll(retryDefs, newToken);
                for (int j = 0; j < unauthorizedIdx.size(); j++) {
                    out.set(unauthorizedIdx.get(j), retried.get(j));
                }
            }
        }
        return out;
    }

    /** 并行调用一组系统；总等待上限 = 读超时 + 1s 缓冲，超时未完成按 unavailable 降级。 */
    private List<Map<String, Object>> fetchAll(List<SystemCatalog.SystemDef> defs, String accessToken) {
        List<CompletableFuture<Map<String, Object>>> futures = new ArrayList<>();
        for (SystemCatalog.SystemDef def : defs) {
            futures.add(CompletableFuture.supplyAsync(() -> fetchOne(def, accessToken), pool));
        }
        long deadlineMs = props.getTodos().getReadTimeoutMs() + 1000L;
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < defs.size(); i++) {
            try {
                out.add(futures.get(i).get(deadlineMs, TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                log.warn("待办聚合超时降级 system={} err={}", defs.get(i).system,
                        e.getClass().getSimpleName());
                out.add(degraded(defs.get(i), "unavailable", "timeout"));
            }
        }
        return out;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<String, Object> fetchOne(SystemCatalog.SystemDef def, String accessToken) {
        String url = trimSlash(def.baseUrl) + "/api/portal/todos";
        try {
            Map body = unwrap(client.fetch(url, accessToken));
            if (body == null) {
                return degraded(def, "unavailable", "unavailable");
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("system", def.system);
            m.put("displayName", def.displayName);
            m.put("status", "ok");
            Object total = body.get("total");
            m.put("total", total instanceof Number ? ((Number) total).intValue() : 0);
            Object items = body.get("items");
            m.put("items", items instanceof List ? items : new ArrayList<>());
            return m;
        } catch (HttpStatusCodeException e) {
            // 只记系统名与状态码，不记令牌、不记响应体；401/403 与系统不可用分开，
            // 前端据此区分「登录过期/无权限」与「系统维护」
            int code = e.getRawStatusCode();
            log.warn("待办聚合降级 system={} httpStatus={}", def.system, code);
            if (code == 401) return degraded(def, "unauthorized", "token_expired");
            if (code == 403) return degraded(def, "unauthorized", "forbidden");
            return degraded(def, "unavailable", "http_" + code);
        } catch (Exception e) {
            log.warn("待办聚合降级 system={} err={}", def.system, e.getClass().getSimpleName());
            return degraded(def, "unavailable", isTimeout(e) ? "timeout" : "unavailable");
        }
    }

    /**
     * 兼容解析：统一契约是顶层 {system,total,items}；若下游旧版本返回 Result 包装
     * {code,msg,data:{system,total,items}}，取 data 层。顶层已有 total/items 时不解包，
     * 避免误拆正常响应。
     */
    @SuppressWarnings("rawtypes")
    static Map unwrap(Map body) {
        if (body == null) return null;
        if (body.containsKey("total") || body.containsKey("items")) return body;
        Object data = body.get("data");
        return data instanceof Map ? (Map) data : body;
    }

    /** 降级项：status 区分 unauthorized（令牌/权限）与 unavailable（系统不可用），reason 给细分原因。 */
    private Map<String, Object> degraded(SystemCatalog.SystemDef def, String status, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("system", def.system);
        m.put("displayName", def.displayName);
        m.put("status", status);
        m.put("reason", reason);
        m.put("total", 0);
        m.put("items", new ArrayList<>());
        return m;
    }

    /** 沿异常链识别超时（连接/读取），与连接被拒等一般不可用区分。 */
    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String n = t.getClass().getSimpleName();
            if (n.contains("Timeout") || n.contains("TimedOut")) return true;
        }
        return false;
    }

    private static String trimSlash(String s) {
        if (s == null) return "";
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
