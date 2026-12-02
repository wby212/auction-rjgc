package com.example.propertyauction.auth.session;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class SessionRoleConfiguration implements WebMvcConfigurer {
    public static final String USER_ID_ATTRIBUTE = "authorizedUserId";

    private final SessionAuthorization authorization;

    public SessionRoleConfiguration(SessionAuthorization authorization) {
        this.authorization = authorization;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RoleInterceptor(authorization, "SELLER")).addPathPatterns("/api/seller/**");
        registry.addInterceptor(new RoleInterceptor(authorization, "REVIEWER")).addPathPatterns("/api/reviews/**");
        registry.addInterceptor(new RoleInterceptor(authorization, "BIDDER", Set.of("SELLER", "REVIEWER", "BIDDER")))
                .addPathPatterns("/api/auctions/**");
    }

    private record RoleInterceptor(SessionAuthorization authorization, String writeRole, Set<String> readRoles)
            implements HandlerInterceptor {
        RoleInterceptor(SessionAuthorization authorization, String role) {
            this(authorization, role, Set.of(role));
        }

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            if (handler instanceof HandlerMethod) {
                boolean read = HttpMethod.GET.matches(request.getMethod()) || HttpMethod.HEAD.matches(request.getMethod());
                Long userId = read ? authorization.requireAnyRole(request, readRoles)
                        : authorization.requireRole(request, writeRole);
                request.setAttribute(USER_ID_ATTRIBUTE, userId);
            }
            return true;
        }
    }
}
