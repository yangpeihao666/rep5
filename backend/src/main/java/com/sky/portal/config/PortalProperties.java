package com.sky.portal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 门户配置（全部来自环境变量，见 application.yml）。 */
@Component
@ConfigurationProperties(prefix = "portal")
public class PortalProperties {
    private Oidc oidc = new Oidc();
    private Demo demo = new Demo();
    private Systems systems = new Systems();
    private Todos todos = new Todos();

    public Oidc getOidc() { return oidc; }
    public void setOidc(Oidc oidc) { this.oidc = oidc; }
    public Demo getDemo() { return demo; }
    public void setDemo(Demo demo) { this.demo = demo; }
    public Systems getSystems() { return systems; }
    public void setSystems(Systems systems) { this.systems = systems; }
    public Todos getTodos() { return todos; }
    public void setTodos(Todos todos) { this.todos = todos; }

    public static class Oidc {
        private boolean enabled = true;
        private String issuer;
        private String clientId = "portal";
        private String redirectUri;
        private String postLogoutRedirectUri;
        private String scope = "openid profile email";
        // 静默刷新提前量（秒）：access token 距到期不足此值时先刷新再聚合；不申请 offline_access
        private int refreshSkewSeconds = 30;
        // token 端点刷新调用超时（毫秒）：超时按暂时不可用降级，不误报登录过期
        private int refreshTimeoutMs = 3000;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getIssuer() { return issuer; }
        public void setIssuer(String issuer) { this.issuer = issuer; }
        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getRedirectUri() { return redirectUri; }
        public void setRedirectUri(String redirectUri) { this.redirectUri = redirectUri; }
        public String getPostLogoutRedirectUri() { return postLogoutRedirectUri; }
        public void setPostLogoutRedirectUri(String v) { this.postLogoutRedirectUri = v; }
        public String getScope() { return scope; }
        public void setScope(String scope) { this.scope = scope; }
        public int getRefreshSkewSeconds() { return refreshSkewSeconds; }
        public void setRefreshSkewSeconds(int v) { this.refreshSkewSeconds = v; }
        public int getRefreshTimeoutMs() { return refreshTimeoutMs; }
        public void setRefreshTimeoutMs(int v) { this.refreshTimeoutMs = v; }
    }

    public static class Demo {
        private boolean enabled = false;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class Systems {
        private String orderingBaseUrl;
        private String erpBaseUrl;
        // 中央厨房 MES：后端 8084（待办 API），前端入口 5176
        private String mesBaseUrl;
        // 人事考勤排班 HR：后端 8085（待办 API），入口默认同址 8085（前端独立部署时改 HR_ENTRY_URL）
        private String hrBaseUrl;
        // 物流配送 TMS：后端 8086（待办 API），前端入口 5178
        private String tmsBaseUrl;
        // 仓储作业 WMS：后端 8087（待办 API），前端入口 5179
        private String wmsBaseUrl;
        private String financeBaseUrl;
        private String orderingEntryUrl;
        private String erpEntryUrl;
        private String mesEntryUrl;
        private String hrEntryUrl;
        private String tmsEntryUrl;
        private String wmsEntryUrl;
        private String financeEntryUrl;
        public String getOrderingBaseUrl() { return orderingBaseUrl; }
        public void setOrderingBaseUrl(String v) { this.orderingBaseUrl = v; }
        public String getErpBaseUrl() { return erpBaseUrl; }
        public void setErpBaseUrl(String v) { this.erpBaseUrl = v; }
        public String getMesBaseUrl() { return mesBaseUrl; }
        public void setMesBaseUrl(String v) { this.mesBaseUrl = v; }
        public String getFinanceBaseUrl() { return financeBaseUrl; }
        public void setFinanceBaseUrl(String v) { this.financeBaseUrl = v; }
        public String getOrderingEntryUrl() { return orderingEntryUrl; }
        public void setOrderingEntryUrl(String v) { this.orderingEntryUrl = v; }
        public String getErpEntryUrl() { return erpEntryUrl; }
        public void setErpEntryUrl(String v) { this.erpEntryUrl = v; }
        public String getMesEntryUrl() { return mesEntryUrl; }
        public void setMesEntryUrl(String v) { this.mesEntryUrl = v; }
        public String getHrBaseUrl() { return hrBaseUrl; }
        public void setHrBaseUrl(String v) { this.hrBaseUrl = v; }
        public String getHrEntryUrl() { return hrEntryUrl; }
        public void setHrEntryUrl(String v) { this.hrEntryUrl = v; }
        public String getTmsBaseUrl() { return tmsBaseUrl; }
        public void setTmsBaseUrl(String v) { this.tmsBaseUrl = v; }
        public String getTmsEntryUrl() { return tmsEntryUrl; }
        public void setTmsEntryUrl(String v) { this.tmsEntryUrl = v; }
        public String getWmsBaseUrl() { return wmsBaseUrl; }
        public void setWmsBaseUrl(String v) { this.wmsBaseUrl = v; }
        public String getWmsEntryUrl() { return wmsEntryUrl; }
        public void setWmsEntryUrl(String v) { this.wmsEntryUrl = v; }
        public String getFinanceEntryUrl() { return financeEntryUrl; }
        public void setFinanceEntryUrl(String v) { this.financeEntryUrl = v; }
    }

    public static class Todos {
        private int connectTimeoutMs = 1000;
        private int readTimeoutMs = 2000;
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int v) { this.connectTimeoutMs = v; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int v) { this.readTimeoutMs = v; }
    }
}
