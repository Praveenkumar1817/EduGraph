package com.project.knowledgegraph.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AuthConfig implements WebMvcConfigurer {

    private final PrincipalResolver principalResolver;
    private final ObjectMapper objectMapper;

    public AuthConfig(PrincipalResolver principalResolver, ObjectMapper objectMapper) {
        this.principalResolver = principalResolver;
        this.objectMapper = objectMapper;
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
