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
 * 降级口径：单系统超时/不可达/非 2xx/格式异常 → 该系统 status=unavailable、total=0、items=[]，
 * 其余系统正常返回，绝不整页报错。只聚合当前用户可见的系统（不可见不调用、不泄露存在性细节）。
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
     * 聚合当前用户可见系统的待办。
     *
     * @return 每系统一项：{system,displayName,status:ok|unavailable,total,items:[{title,count,link}]}
     */
    public List<Map<String, Object>> aggregate(List<String> roles, String accessToken) {
        List<SystemCatalog.SystemDef> visible = catalog.visibleSystems(roles);
        List<CompletableFuture<Map<String, Object>>> futures = new ArrayList<>();
        for (SystemCatalog.SystemDef def : visible) {
            futures.add(CompletableFuture.supplyAsync(() -> fetchOne(def, accessToken), pool));
        }
        // 总等待上限 = 读超时 + 1s 缓冲；超时未完成的按 unavailable 降级
        long deadlineMs = props.getTodos().getReadTimeoutMs() + 1000L;
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < visible.size(); i++) {
            SystemCatalog.SystemDef def = visible.get(i);
            try {
                out.add(futures.get(i).get(deadlineMs, TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                log.warn("待办聚合超时降级 system={} err={}", def.system, e.getClass().getSimpleName());
                out.add(unavailable(def));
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
                return unavailable(def);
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
        } catch (Exception e) {
            // 只记系统名与异常类型，不记令牌、不记响应体
            log.warn("待办聚合降级 system={} err={}", def.system, e.getClass().getSimpleName());
            return unavailable(def);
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

    private Map<String, Object> unavailable(SystemCatalog.SystemDef def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("system", def.system);
        m.put("displayName", def.displayName);
        m.put("status", "unavailable");
        m.put("total", 0);
        m.put("items", new ArrayList<>());
        return m;
    }

    private static String trimSlash(String s) {
        if (s == null) return "";
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
