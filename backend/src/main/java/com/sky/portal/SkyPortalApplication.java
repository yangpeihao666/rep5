package com.sky.portal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 餐饮集团统一门户 BFF 入口（端口 8083）。
 * 职责：OIDC 授权码 + PKCE 登录、用户信息、按角色的系统入口卡片、
 * 跨系统待办聚合、统一退出。不做微前端，三系统保持独立部署、独立登录态（SSO 共享）。
 */
@SpringBootApplication
public class SkyPortalApplication {
    public static void main(String[] args) {
        SpringApplication.run(SkyPortalApplication.class, args);
    }
}
