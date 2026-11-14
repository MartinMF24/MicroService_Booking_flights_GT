package com.uade.microservices.flights.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class FlightRestTemplateConfig {

    public static final int MAX_ALLOWED_TIMEOUT_MS = 5000;
    public static final int MIN_ALLOWED_TIMEOUT_MS = 500;

    @Value("${rapidapi.booking.connect-timeout-ms:4000}")
    private int connectTimeoutMs = 4000;

    @Value("${rapidapi.booking.read-timeout-ms:5000}")
    private int readTimeoutMs = 5000;

    @Bean(name = "flightRestTemplate")
    public RestTemplate flightRestTemplate() {
        return buildRestTemplate(connectTimeoutMs, readTimeoutMs);
    }

    public RestTemplate buildRestTemplate(int requestedConnectTimeoutMs, int requestedReadTimeoutMs) {
        int safeConnectTimeout = clampTimeout(requestedConnectTimeoutMs);
        int safeReadTimeout = clampTimeout(requestedReadTimeoutMs);

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(safeConnectTimeout);
        factory.setReadTimeout(safeReadTimeout);
        return new RestTemplate(factory);
    }

    public static int clampTimeout(int timeoutMs) {
        return Math.max(MIN_ALLOWED_TIMEOUT_MS, Math.min(timeoutMs, MAX_ALLOWED_TIMEOUT_MS));
    }

    public int getEffectiveConnectTimeoutMs() {
        return clampTimeout(connectTimeoutMs);
    }

    public int getEffectiveReadTimeoutMs() {
        return clampTimeout(readTimeoutMs);
    }
}
