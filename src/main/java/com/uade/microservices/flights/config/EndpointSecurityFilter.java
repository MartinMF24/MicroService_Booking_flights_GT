package com.uade.microservices.flights.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Filtro de seguridad HTTP para protección de los endpoints del microservicio de vuelos.
 * Aplica cabeceras de endurecimiento HTTP (incluyendo HSTS) en todas las respuestas y valida:
 * - Autenticación por X-API-Key o Authorization: Bearer (401 Unauthorized)
 * - Autorización por rol administrativo X-User-Role contra BFLA (403 Forbidden)
 * - Control de tasa de peticiones Rate Limiting (429 Too Many Requests)
 * - Control de idempotencia mediante Idempotency-Key (400 Bad Request / 409 Conflict)
 * Todas las respuestas de error cumplen con el estándar RFC 9457 Problem Details.
 */
@Component
public class EndpointSecurityFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(EndpointSecurityFilter.class);

    public static final String API_KEY_HEADER = "X-API-Key";
    public static final String AUTHORIZATION_HEADER = "Authorization";
    public static final String USER_ROLE_HEADER = "X-User-Role";
    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> ALLOWED_ADMIN_ROLES = Set.of("ADMIN", "ROLE_ADMIN", "SYSTEM", "SERVICE");
    private static final Pattern SAFE_IDEMPOTENCY_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_\\-:.]{1,100}$");

    private static final long RATE_LIMIT_WINDOW_MS = 60_000L;
    private static final long IDEMPOTENCY_TTL_MS = 300_000L;

    private String configuredApiKey;
    private int maxRequestsPerWindow;

    private final ConcurrentHashMap<String, RateLimitWindow> rateLimitStore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> idempotencyStore = new ConcurrentHashMap<>();

    public EndpointSecurityFilter(String configuredApiKey) {
        this(configuredApiKey, 20);
    }

    @Autowired
    public EndpointSecurityFilter(
            @Value("${flights.security.api-key:}") String configuredApiKey,
            @Value("${flights.security.rate-limit.max-requests:20}") int maxRequestsPerWindow
    ) {
        this.configuredApiKey = configuredApiKey;
        this.maxRequestsPerWindow = maxRequestsPerWindow > 0 ? maxRequestsPerWindow : 20;
    }

    public void setConfiguredApiKey(String configuredApiKey) {
        this.configuredApiKey = configuredApiKey;
    }

    public void setMaxRequestsPerWindow(int maxRequestsPerWindow) {
        this.maxRequestsPerWindow = maxRequestsPerWindow > 0 ? maxRequestsPerWindow : 20;
    }

    public void clearState() {
        this.rateLimitStore.clear();
        this.idempotencyStore.clear();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        // 1. Cabeceras defensivas en toda respuesta HTTP (incluyendo HSTS)
        response.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("X-XSS-Protection", "0");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");

        String uri = request.getRequestURI();
        String safeUri = uri != null ? uri.replaceAll("[\\r\\n\\t\"\\\\]", "_") : "/api/microservicios/sync-flights";

        if ("POST".equalsIgnoreCase(request.getMethod())
                && uri != null
                && uri.startsWith("/api/microservicios/sync-flights")) {

            // 2. Autenticación por API Key (X-API-Key o Authorization: Bearer) cuando está configurada -> 401
            String trimmedKey = configuredApiKey != null ? configuredApiKey.trim() : "";
            if (!trimmedKey.isEmpty()) {
                String providedKey = extractProvidedCredential(request);
                if (providedKey == null || !isValidApiKey(providedKey, trimmedKey)) {
                    log.warn("Intento de acceso no autorizado a endpoint mutador POST [{}]: API Key inválida o ausente.", safeUri);
                    writeProblemResponse(
                            response,
                            HttpStatus.UNAUTHORIZED,
                            "Unauthorized",
                            "Acceso no autorizado: API Key inválida o ausente.",
                            safeUri
                    );
                    return;
                }
            }

            // 3. Control de Autorización a Nivel de Función (BFLA) mediante X-User-Role -> 403
            String userRole = request.getHeader(USER_ROLE_HEADER);
            if (userRole != null && !userRole.isBlank()) {
                String normalizedRole = userRole.trim().toUpperCase(Locale.ROOT);
                if (!ALLOWED_ADMIN_ROLES.contains(normalizedRole)) {
                    log.warn("Intento de acceso prohibido (BFLA) a endpoint mutador POST [{}] con rol no autorizado.", safeUri);
                    writeProblemResponse(
                            response,
                            HttpStatus.FORBIDDEN,
                            "Forbidden",
                            "Acceso denegado: se requieren privilegios administrativos para ejecutar la sincronización de vuelos.",
                            safeUri
                    );
                    return;
                }
            }

            // 4. Rate Limiting por ventana fija -> 429
            String clientKey = request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
            if (!allowRequest(clientKey)) {
                log.warn("Rate limit excedido para cliente [{}] en endpoint POST [{}].", clientKey, safeUri);
                response.setHeader("Retry-After", "60");
                writeProblemResponse(
                        response,
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too Many Requests",
                        "Límite de peticiones excedido. Intente nuevamente más tarde.",
                        safeUri
                );
                return;
            }

            // 5. Control de Idempotencia (Idempotency-Key) -> 400 / 409
            String rawIdempotencyKey = request.getHeader(IDEMPOTENCY_KEY_HEADER);
            if (rawIdempotencyKey != null) {
                String trimmedIdempotencyKey = rawIdempotencyKey.trim();
                if (trimmedIdempotencyKey.isEmpty() || !SAFE_IDEMPOTENCY_KEY_PATTERN.matcher(trimmedIdempotencyKey).matches()) {
                    log.warn("Cabecera Idempotency-Key inválida rechazada en POST [{}].", safeUri);
                    writeProblemResponse(
                            response,
                            HttpStatus.BAD_REQUEST,
                            "Bad Request",
                            "Cabecera Idempotency-Key inválida: debe contener entre 1 y 100 caracteres alfanuméricos seguros.",
                            safeUri
                    );
                    return;
                }

                if (!registerIdempotencyKey(trimmedIdempotencyKey)) {
                    log.warn("Conflicto de idempotencia detectado para Idempotency-Key en POST [{}].", safeUri);
                    writeProblemResponse(
                            response,
                            HttpStatus.CONFLICT,
                            "Conflict",
                            "Conflicto de idempotencia: la operación con la clave Idempotency-Key indicada ya fue procesada o se encuentra en curso.",
                            safeUri
                    );
                    return;
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private String extractProvidedCredential(HttpServletRequest request) {
        String apiKeyHeader = request.getHeader(API_KEY_HEADER);
        if (apiKeyHeader != null && !apiKeyHeader.isBlank()) {
            return apiKeyHeader.trim();
        }
        String authHeader = request.getHeader(AUTHORIZATION_HEADER);
        if (authHeader != null && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (!token.isEmpty()) {
                return token;
            }
        }
        return null;
    }

    private boolean isValidApiKey(String provided, String expected) {
        byte[] providedBytes = provided.getBytes(StandardCharsets.UTF_8);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(providedBytes, expectedBytes);
    }

    private boolean allowRequest(String clientKey) {
        long now = System.currentTimeMillis();
        RateLimitWindow window = rateLimitStore.compute(clientKey, (key, existing) -> {
            if (existing == null || (now - existing.windowStartMs) >= RATE_LIMIT_WINDOW_MS) {
                return new RateLimitWindow(now, new AtomicInteger(1));
            }
            existing.counter.incrementAndGet();
            return existing;
        });
        return window.counter.get() <= maxRequestsPerWindow;
    }

    private boolean registerIdempotencyKey(String idempotencyKey) {
        long now = System.currentTimeMillis();
        idempotencyStore.entrySet().removeIf(entry -> (now - entry.getValue()) >= IDEMPOTENCY_TTL_MS);
        Long previous = idempotencyStore.putIfAbsent(idempotencyKey, now);
        if (previous == null) {
            return true;
        }
        if ((now - previous) >= IDEMPOTENCY_TTL_MS) {
            idempotencyStore.put(idempotencyKey, now);
            return true;
        }
        return false;
    }

    private void writeProblemResponse(
            HttpServletResponse response,
            HttpStatus status,
            String title,
            String detail,
            String instance
    ) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String body = String.format(
                "{\"success\":false,\"message\":\"%s\",\"data\":null,\"type\":\"about:blank\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\",\"instance\":\"%s\"}",
                detail, title, status.value(), detail, instance
        );
        response.getWriter().write(body);
    }

    private static final class RateLimitWindow {
        private final long windowStartMs;
        private final AtomicInteger counter;

        private RateLimitWindow(long windowStartMs, AtomicInteger counter) {
            this.windowStartMs = windowStartMs;
            this.counter = counter;
        }
    }
}
