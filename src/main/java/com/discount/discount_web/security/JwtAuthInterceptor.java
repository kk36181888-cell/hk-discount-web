package com.discount.discount_web.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class JwtAuthInterceptor implements HandlerInterceptor {

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${daybuy.admin.username}")
    private String adminUsername;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        response.setHeader("X-Robots-Tag", "noindex, nofollow");
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if ("DAYBUY_ADMIN_TOKEN".equals(cookie.getName())) {
                    try {
                        String subject = jwtUtil.validateTokenAndGetUsername(cookie.getValue());
                        if (JwtUtil.constantTimeEquals(adminUsername, subject)) {
                            return true; // Token 合法且帳號仍吻合，放行入 CMS
                        }
                        break;
                    } catch (Exception e) {
                        break; // Token 無效、已吊銷或已過期
                    }
                }
            }
        }
        
        // 冇 Cookie 或者無效，踢返去登入頁
        response.sendRedirect("/daybuy-hq/login");
        return false;
    }
}