package com.uade.microservices.flights.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Filtro de seguridad HTTP para protección de los endpoints del microservicio de vuelos.
 * Aplica cabeceras de endurecimiento HTTP (incluyendo HSTS) en todas las respuestas y valida:
 * - Autenticación por X-API-Key o Authorization: Bearer (401 Unauthorized)
 * - Autorización por rol administrativo X-User-Role contra BFLA (403 Forbidden)
 * - Control de tasa de peticiones Rate Limiting (429 Too Many Requests)
 * - Control de idempotencia completa mediante Idempotency-Key (replay 200 cacheado / 400 Bad Request / 409 Conflict)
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
    public static final int MAX_IDEMPOTENCY_ENTRIES = 1000;

    private String configuredApiKey;
    private int maxRequestsPerWindow;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ConcurrentHashMap<String, RateLimitWindow> rateLimitStore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, IdempotencyEntry> idempotencyStore = new ConcurrentHashMap<>();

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

    public int getIdempotencyStoreSize() {
        return this.idempotencyStore.size();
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

            // 3. Control de Autorización a Nivel de Función (BFLA deny-by-default) mediante X-User-Role -> 403
            String userRole = request.getHeader(USER_ROLE_HEADER);
            if (userRole == null || userRole.isBlank()
                    || !ALLOWED_ADMIN_ROLES.contains(userRole.trim().toUpperCase(Locale.ROOT))) {
                log.warn("Intento de acceso prohibido (BFLA) a endpoint mutador POST [{}] con rol ausente o no autorizado.", safeUri);
                writeProblemResponse(
                        response,
                        HttpStatus.FORBIDDEN,
                        "Forbidden",
                        "Acceso denegado: se requieren privilegios administrativos para ejecutar la sincronización de vuelos.",
                        safeUri
                );
                return;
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

            // 5. Control de Idempotencia completa (Idempotency-Key) -> 400 / replay 200 / 409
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

                CachedBodyHttpServletRequest cachedRequest = new CachedBodyHttpServletRequest(request);
                String fingerprint = buildRequestFingerprint(cachedRequest, cachedRequest.getCachedBody());
                long now = System.currentTimeMillis();
                purgeExpiredIdempotencyEntries(now);

                IdempotencyEntry existing = idempotencyStore.get(trimmedIdempotencyKey);
                if (existing != null && (now - existing.createdAtMs) < IDEMPOTENCY_TTL_MS) {
                    if (existing.requestFingerprint.equals(fingerprint)) {
                        log.info("Idempotency-Key reutilizada con igual payload en POST [{}]: devolviendo respuesta cacheada (HTTP {}).",
                                safeUri, existing.status);
                        response.setStatus(existing.status);
                        response.setContentType(existing.contentType != null ? existing.contentType : MediaType.APPLICATION_JSON_VALUE);
                        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                        if (existing.bodyBytes != null && existing.bodyBytes.length > 0) {
                            response.getOutputStream().write(existing.bodyBytes);
                        }
                        return;
                    }

                    log.warn("Conflicto de idempotencia detectado para Idempotency-Key en POST [{}]: payload o endpoint diferente.", safeUri);
                    writeProblemResponse(
                            response,
                            HttpStatus.CONFLICT,
                            "Conflict",
                            "Conflicto de idempotencia: la clave Idempotency-Key ya fue utilizada para una operación o payload diferente.",
                            safeUri
                    );
                    return;
                }

                ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(response);
                filterChain.doFilter(cachedRequest, responseWrapper);

                int status = responseWrapper.getStatus();
                byte[] bodyBytes = responseWrapper.getContentAsByteArray();
                String contentType = responseWrapper.getContentType();
                if (status < 500) {
                    storeIdempotencyEntry(
                            trimmedIdempotencyKey,
                            new IdempotencyEntry(fingerprint, status, contentType, bodyBytes, System.currentTimeMillis())
                    );
                }
                responseWrapper.copyBodyToResponse();
                return;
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

    private void purgeExpiredIdempotencyEntries(long now) {
        idempotencyStore.entrySet().removeIf(entry -> (now - entry.getValue().createdAtMs) >= IDEMPOTENCY_TTL_MS);
    }

    private void storeIdempotencyEntry(String key, IdempotencyEntry entry) {
        purgeExpiredIdempotencyEntries(entry.createdAtMs);
        if (!idempotencyStore.containsKey(key) && idempotencyStore.size() >= MAX_IDEMPOTENCY_ENTRIES) {
            idempotencyStore.clear();
        }
        idempotencyStore.put(key, entry);
    }

    private String buildRequestFingerprint(HttpServletRequest request, byte[] bodyBytes) {
        String method = request.getMethod() != null ? request.getMethod().toUpperCase(Locale.ROOT) : "";
        String uri = request.getRequestURI() != null ? request.getRequestURI() : "";
        String query = request.getQueryString() != null ? request.getQueryString() : "";
        String bodySha256 = sha256Hex(bodyBytes);
        return method + "|" + uri + "|" + query + "|" + bodySha256;
    }

    private String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes != null ? bytes : new byte[0]);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible en la JVM", e);
        }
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
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        Map<String, Object> problemBody = new LinkedHashMap<>();
        problemBody.put("success", false);
        problemBody.put("message", detail);
        problemBody.put("data", null);
        problemBody.put("type", "about:blank");
        problemBody.put("title", title);
        problemBody.put("status", status.value());
        problemBody.put("detail", detail);
        problemBody.put("instance", instance);
        response.getWriter().write(jsonMapper.writeValueAsString(problemBody));
    }

    private static final class RateLimitWindow {
        private final long windowStartMs;
        private final AtomicInteger counter;

        private RateLimitWindow(long windowStartMs, AtomicInteger counter) {
            this.windowStartMs = windowStartMs;
            this.counter = counter;
        }
    }

    private static final class IdempotencyEntry {
        private final String requestFingerprint;
        private final int status;
        private final String contentType;
        private final byte[] bodyBytes;
        private final long createdAtMs;

        private IdempotencyEntry(String requestFingerprint, int status, String contentType, byte[] bodyBytes, long createdAtMs) {
            this.requestFingerprint = requestFingerprint;
            this.status = status;
            this.contentType = contentType;
            this.bodyBytes = bodyBytes;
            this.createdAtMs = createdAtMs;
        }
    }

    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
        private final byte[] cachedBody;

        private CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
            super(request);
            this.cachedBody = request.getInputStream().readAllBytes();
        }

        private byte[] getCachedBody() {
            return cachedBody;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(cachedBody);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return inputStream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // No-op for synchronous cached body reads
                }

                @Override
                public int read() {
                    return inputStream.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
