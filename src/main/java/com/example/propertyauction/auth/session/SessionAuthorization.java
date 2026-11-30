package com.example.propertyauction.auth.session;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Component 
public class SessionAuthorization {
    public Long requireRole(HttpServletRequest request, String role){
        HttpSession session = request.getSession(false);
        if(session == null || session.getAttribute("role") == null || session.getAttribute("userId") == null){
            throw new SessionAccessException(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请先登录");
        }

        if (!role.equals(session.getAttribute("role"))){
            throw new SessionAccessException(HttpStatus.FORBIDDEN,"FORBIDDEN","当前角色无权访问");
        }

        return (Long)session.getAttribute("userId");

    }
}
