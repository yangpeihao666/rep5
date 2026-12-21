package com.sky.portal.oidc;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 门户会话中的登录用户（存服务端 Session，不含令牌明文下发前端）。
 * roles 为 Keycloak realm roles；storeCode/regionCode/costCenter 为用户属性，
 * 三系统据此做数据范围过滤（门店/区域/成本中心）。
 */
public class PortalUser implements Serializable {
    private static final long serialVersionUID = 1L;

    private String username;
    private String displayName;
    private String email;
    private List<String> roles = new ArrayList<>();
    private String storeCode;
    private String regionCode;
    private String costCenter;
    /** 是否演示模式用户（OIDC 关闭 + demo 开关时构造，生产不存在）。 */
    private boolean demo;

    public PortalUser() {}

    public PortalUser(String username, String displayName, List<String> roles) {
        this.username = username;
        this.displayName = displayName;
        this.roles = roles == null ? new ArrayList<>() : new ArrayList<>(roles);
    }

    public boolean hasRole(String role) {
        return roles != null && roles.contains(role);
    }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public List<String> getRoles() { return roles; }
    public void setRoles(List<String> roles) { this.roles = roles; }
    public String getStoreCode() { return storeCode; }
    public void setStoreCode(String storeCode) { this.storeCode = storeCode; }
    public String getRegionCode() { return regionCode; }
    public void setRegionCode(String regionCode) { this.regionCode = regionCode; }
    public String getCostCenter() { return costCenter; }
    public void setCostCenter(String costCenter) { this.costCenter = costCenter; }
    public boolean isDemo() { return demo; }
    public void setDemo(boolean demo) { this.demo = demo; }
}
