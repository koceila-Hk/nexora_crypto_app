package com.nexora.nexora_crypto_api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;

/**
 * Limite le nombre de requêtes par IP sur les routes d'authentification sensibles,
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthRateLimitFilter extends OncePerRequestFilter {

    // Tentatives de connexion
    private static final Set<String> SENSITIVE_PATHS = Set.of("/api/auth/login", "/api/auth/verify");
    // Envois d'emai
    private static final Set<String> EMAIL_PATHS = Set.of(
            "/api/auth/signup", "/api/auth/resend", "/api/auth/forgot-password");

    private final TokenBucketRateLimiter sensitiveLimiter;
    private final TokenBucketRateLimiter emailLimiter;

    public AuthRateLimitFilter(
            @Value("${security.ratelimit.sensitive.capacity:10}") long sensitiveCapacity,
            @Value("${security.ratelimit.sensitive.window-seconds:60}") long sensitiveWindow,
            @Value("${security.ratelimit.email.capacity:5}") long emailCapacity,
            @Value("${security.ratelimit.email.window-seconds:60}") long emailWindow) {
        this.sensitiveLimiter = new TokenBucketRateLimiter(sensitiveCapacity, Duration.ofSeconds(sensitiveWindow), System::nanoTime);
        this.emailLimiter = new TokenBucketRateLimiter(emailCapacity, Duration.ofSeconds(emailWindow), System::nanoTime);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        TokenBucketRateLimiter limiter = limiterFor(request.getRequestURI());
        if (limiter != null && !limiter.tryAcquire(clientIp(request))) {
            response.setStatus(429); // Too Many Requests
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"error\":\"Trop de tentatives, reessayez plus tard\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private TokenBucketRateLimiter limiterFor(String path) {
        if (SENSITIVE_PATHS.contains(path)) {
            return sensitiveLimiter;
        }
        if (EMAIL_PATHS.contains(path)) {
            return emailLimiter;
        }
        return null;
    }


    private String clientIp(HttpServletRequest request) {
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}
