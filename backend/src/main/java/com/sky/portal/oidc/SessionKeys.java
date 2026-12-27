package com.sky.portal.oidc;

/** Session 属性键：令牌与 PKCE 材料只存服务端 Session，永不下发浏览器。 */
public final class SessionKeys {
    public static final String USER = "portal.user";
    public static final String ACCESS_TOKEN = "portal.accessToken";
    public static final String ID_TOKEN = "portal.idToken";
    // refresh_token 与 access 到期时刻（epoch 毫秒）：静默刷新用，同样只存服务端
    public static final String REFRESH_TOKEN = "portal.oidc.refreshToken";
    public static final String ACCESS_TOKEN_EXPIRES_AT = "portal.oidc.accessTokenExpiresAt";
    public static final String STATE = "portal.oidc.state";
    public static final String NONCE = "portal.oidc.nonce";
    public static final String CODE_VERIFIER = "portal.oidc.codeVerifier";

    private SessionKeys() {}
}
