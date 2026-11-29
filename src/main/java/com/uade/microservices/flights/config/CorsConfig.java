package com.uade.microservices.flights.config;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private static final String[] DEFAULT_SAFE_ORIGINS = {
            "http://localhost:3000",
            "http://localhost:5173",
            "http://localhost:8080"
    };

    @Value("${cors.allowed-origins:http://localhost:3000,http://localhost:5173,http://localhost:8080}")
    private String[] allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(sanitizeOrigins(allowedOrigins))
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("Content-Type", "Accept", "Authorization", "X-API-Key", "Idempotency-Key", "X-User-Role")
                .maxAge(3600);
    }

    public String[] sanitizeOrigins(String[] origins) {
        if (origins == null || origins.length == 0) {
            return DEFAULT_SAFE_ORIGINS.clone();
        }
        String[] safe = Arrays.stream(origins)
                .filter(origin -> origin != null && !origin.isBlank())
                .map(String::trim)
                .filter(origin -> !origin.contains("*"))
                .toArray(String[]::new);
        return safe.length > 0 ? safe : DEFAULT_SAFE_ORIGINS.clone();
    }
}
