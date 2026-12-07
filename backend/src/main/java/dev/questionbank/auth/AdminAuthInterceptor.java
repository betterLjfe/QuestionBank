package dev.questionbank.auth;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class AdminAuthInterceptor implements HandlerInterceptor {
    private final AuthService authService;

    public AdminAuthInterceptor(AuthService authService) {
        this.authService = authService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        // LearningController authenticates every private read and write with learner
        // credentials.
        if (request.getRequestURI().startsWith("/api/v1/learning/"))
            return true;
        if (!request.getRequestURI().startsWith("/api/v1/") || request.getRequestURI().startsWith("/api/v1/auth/"))
            return true;
        if ("GET".equalsIgnoreCase(request.getMethod()))
            return true;
        if (authService.isValid(AuthController.token(request.getHeader("Authorization"))))
            return true;
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"Yêu cầu đăng nhập quản trị.\"}");
        return false;
    }
}
