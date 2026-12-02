package com.example.propertyauction.auth.session;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class SessionAuthorization {
    public Long requireRole(HttpServletRequest request, String role) {
        return requireAnyRole(request, Set.of(role));
    }

    public Long requireAnyRole(HttpServletRequest request, Set<String> roles) {
        HttpSession session = request.getSession(false);
        if (session == null || session.getAttribute("role") == null || session.getAttribute("userId") == null) {
            throw new SessionAccessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录");
        }

        if (!roles.contains(session.getAttribute("role"))) {
            throw new SessionAccessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "当前角色无权访问");
        }

        return (Long) session.getAttribute("userId");
    }
}
