package com.project.knowledgegraph.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AuthConfig implements WebMvcConfigurer {

    private final PrincipalResolver principalResolver;
    private final ObjectMapper objectMapper;
    private final String[] allowedOrigins;

    public AuthConfig(
            PrincipalResolver principalResolver,
            ObjectMapper objectMapper,
            @Value("${edugraph.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}") String[] allowedOrigins) {
        this.principalResolver = principalResolver;
        this.objectMapper = objectMapper;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RoleGuardInterceptor(principalResolver, objectMapper, Role.FACULTY))
                .addPathPatterns("/api/governance/**");
        registry.addInterceptor(new RoleGuardInterceptor(principalResolver, objectMapper, Role.STUDENT))
                .addPathPatterns("/api/intelligence/**", "/api/interview/**", "/api/placement/**");
        registry.addInterceptor(new RoleGuardInterceptor(principalResolver, objectMapper, null))
                .addPathPatterns("/api/learning/**");
    }
}
