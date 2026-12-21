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
    }

    public static class Demo {
        private boolean enabled = false;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class Systems {
        private String orderingBaseUrl;
        private String erpBaseUrl;
        private String financeBaseUrl;
        private String orderingEntryUrl;
        private String erpEntryUrl;
        private String financeEntryUrl;
        public String getOrderingBaseUrl() { return orderingBaseUrl; }
        public void setOrderingBaseUrl(String v) { this.orderingBaseUrl = v; }
        public String getErpBaseUrl() { return erpBaseUrl; }
        public void setErpBaseUrl(String v) { this.erpBaseUrl = v; }
        public String getFinanceBaseUrl() { return financeBaseUrl; }
        public void setFinanceBaseUrl(String v) { this.financeBaseUrl = v; }
        public String getOrderingEntryUrl() { return orderingEntryUrl; }
        public void setOrderingEntryUrl(String v) { this.orderingEntryUrl = v; }
        public String getErpEntryUrl() { return erpEntryUrl; }
        public void setErpEntryUrl(String v) { this.erpEntryUrl = v; }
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
