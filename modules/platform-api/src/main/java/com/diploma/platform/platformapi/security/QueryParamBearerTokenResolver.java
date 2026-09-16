package com.diploma.platform.platformapi.security;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.util.StringUtils;

/**
 * Resolves JWT from the Authorization header first; falls back to {@code ?token=} for SSE clients
 * (EventSource cannot set custom headers).
 */
class QueryParamBearerTokenResolver implements BearerTokenResolver {

    private static final String TOKEN_PARAM = "token";

    private final BearerTokenResolver headerResolver = new DefaultBearerTokenResolver();

    @Override
    public String resolve(HttpServletRequest request) {
        String token = headerResolver.resolve(request);
        if (StringUtils.hasText(token)) {
            return token;
        }
        return request.getParameter(TOKEN_PARAM);
    }
}
