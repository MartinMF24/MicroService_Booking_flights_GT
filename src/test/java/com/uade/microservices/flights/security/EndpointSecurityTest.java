package com.uade.microservices.flights.security;

import com.uade.microservices.flights.config.CorsConfig;
import com.uade.microservices.flights.config.EndpointSecurityFilter;
import com.uade.microservices.flights.controller.FlightSyncController;
import com.uade.microservices.flights.dto.response.FlightSyncAllSummaryDto;
import com.uade.microservices.flights.dto.response.FlightSyncResultDto;
import com.uade.microservices.flights.model.GranPremioTarget;
import com.uade.microservices.flights.service.FlightSyncService;
import com.uade.microservices.flights.shared.exception.GlobalExceptionHandler;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class EndpointSecurityTest {

    private MockMvc mockMvc;
    private EndpointSecurityFilter securityFilter;

    @Mock
    private FlightSyncService flightSyncService;

    @BeforeEach
    void setUp() {
        securityFilter = new EndpointSecurityFilter("");
        FlightSyncController controller = new FlightSyncController(flightSyncService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(securityFilter)
                .build();
    }

    @Test
    @DisplayName("Todos los endpoints (GET y POST) deben incluir las cabeceras de seguridad HTTP obligatorias")
    void shouldIncludeSecurityHeadersInAllEndpoints() throws Exception {
        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                19, 19, 0, 38, 38, 0, OffsetDateTime.now(), List.of()
        );
        FlightSyncResultDto singleResult = new FlightSyncResultDto(
                GranPremioTarget.MADRID, "Madrid", "MAD",
                LocalDate.parse("2026-09-11"), LocalDate.parse("2026-09-10"), LocalDate.parse("2026-09-13"),
                6, 6, 0, 3, 3, "SUCCESS", "OK", OffsetDateTime.now(), List.of()
        );

        when(flightSyncService.syncAllFlightData()).thenReturn(summary);
        when(flightSyncService.syncNewDestinationsFlightData()).thenReturn(summary);
        when(flightSyncService.syncFlightData(GranPremioTarget.MADRID)).thenReturn(singleResult);

        assertSecurityHeaders(mockMvc.perform(get("/api/microservicios/sync-flights/targets")).andExpect(status().isOk()));
        assertSecurityHeaders(mockMvc.perform(post("/api/microservicios/sync-flights/all").header("X-User-Role", "ADMIN")).andExpect(status().isOk()));
        assertSecurityHeaders(mockMvc.perform(post("/api/microservicios/sync-flights/new-destinations").header("X-User-Role", "ADMIN")).andExpect(status().isOk()));
        assertSecurityHeaders(mockMvc.perform(post("/api/microservicios/sync-flights/MADRID").header("X-User-Role", "ADMIN")).andExpect(status().isOk()));
    }

    @Test
    @DisplayName("Cuando flights.security.api-key está configurada, peticiones POST sin X-API-Key o con clave inválida deben retornar 401 Unauthorized")
    void shouldRejectPostRequestsWithoutValidApiKeyWhenConfigured() throws Exception {
        securityFilter.setConfiguredApiKey("super-secret-flights-key-2026");

        // Sin header X-API-Key ni Authorization Bearer
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/all"))
                        .andExpect(status().isUnauthorized())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Unauthorized"))
                        .andExpect(jsonPath("$.status").value(401))
                        .andExpect(jsonPath("$.detail").value("Acceso no autorizado: API Key inválida o ausente."))
                        .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/all"))
                        .andExpect(jsonPath("$.message").value("Acceso no autorizado: API Key inválida o ausente."))
        );

        // Con header X-API-Key incorrecto
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/MADRID")
                                .header("X-API-Key", "clave-incorrecta"))
                        .andExpect(status().isUnauthorized())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Unauthorized"))
                        .andExpect(jsonPath("$.status").value(401))
        );

        // Con header Authorization Bearer incorrecto
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/MADRID")
                                .header("Authorization", "Bearer token-invalido"))
                        .andExpect(status().isUnauthorized())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.status").value(401))
        );

        verify(flightSyncService, never()).syncAllFlightData();
        verify(flightSyncService, never()).syncFlightData(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Cuando flights.security.api-key está configurada y se envía X-API-Key o Authorization Bearer válido, el POST debe autorizarse con 200 OK")
    void shouldAllowPostRequestsWithValidApiKeyWhenConfigured() throws Exception {
        securityFilter.setConfiguredApiKey("super-secret-flights-key-2026");

        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                10, 10, 0, 20, 20, 0, OffsetDateTime.now(), List.of()
        );
        when(flightSyncService.syncNewDestinationsFlightData()).thenReturn(summary);

        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/new-destinations")
                                .header("X-API-Key", "super-secret-flights-key-2026")
                                .header("X-User-Role", "ADMIN"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.success").value(true))
                        .andExpect(jsonPath("$.data.totalDestinosProcesados").value(10))
        );

        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/new-destinations")
                                .header("Authorization", "Bearer super-secret-flights-key-2026")
                                .header("X-User-Role", "ROLE_ADMIN"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.success").value(true))
        );

        verify(flightSyncService, org.mockito.Mockito.times(2)).syncNewDestinationsFlightData();
    }

    @Test
    @DisplayName("Control BFLA (403 Forbidden): debe rechazar peticiones POST cuando X-User-Role es no administrativo (USER, CLIENT, GUEST)")
    void shouldRejectNonAdminUserRolesWith403Forbidden() throws Exception {
        securityFilter.setConfiguredApiKey("super-secret-flights-key-2026");

        for (String role : List.of("USER", "CLIENT", "ROLE_USER", "GUEST", "   ")) {
            assertSecurityHeaders(
                    mockMvc.perform(post("/api/microservicios/sync-flights/MADRID")
                                    .header("X-API-Key", "super-secret-flights-key-2026")
                                    .header("X-User-Role", role))
                            .andExpect(status().isForbidden())
                            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                            .andExpect(jsonPath("$.success").value(false))
                            .andExpect(jsonPath("$.type").value("about:blank"))
                            .andExpect(jsonPath("$.title").value("Forbidden"))
                            .andExpect(jsonPath("$.status").value(403))
                            .andExpect(jsonPath("$.detail").value("Acceso denegado: se requieren privilegios administrativos para ejecutar la sincronización de vuelos."))
                            .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/MADRID"))
            );
        }

        // BFLA deny-by-default: sin cabecera X-User-Role -> 403 Forbidden
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/MADRID")
                                .header("X-API-Key", "super-secret-flights-key-2026"))
                        .andExpect(status().isForbidden())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Forbidden"))
                        .andExpect(jsonPath("$.status").value(403))
                        .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/MADRID"))
        );

        verify(flightSyncService, never()).syncFlightData(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Rate Limiting (429 Too Many Requests): debe bloquear ráfagas que excedan el umbral configurado por ventana")
    void shouldReturn429TooManyRequestsWhenRateLimitExceeded() throws Exception {
        securityFilter.clearState();
        securityFilter.setMaxRequestsPerWindow(2);

        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                19, 19, 0, 38, 38, 0, OffsetDateTime.now(), List.of()
        );
        when(flightSyncService.syncAllFlightData()).thenReturn(summary);

        mockMvc.perform(post("/api/microservicios/sync-flights/all").header("X-User-Role", "ADMIN"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/microservicios/sync-flights/all").header("X-User-Role", "ADMIN"))
                .andExpect(status().isOk());

        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/all").header("X-User-Role", "ADMIN"))
                        .andExpect(status().isTooManyRequests())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(header().string("Retry-After", "60"))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Too Many Requests"))
                        .andExpect(jsonPath("$.status").value(429))
                        .andExpect(jsonPath("$.detail").value("Límite de peticiones excedido. Intente nuevamente más tarde."))
                        .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/all"))
        );
    }

    @Test
    @DisplayName("Idempotencia completa: mismo endpoint/payload retorna 200 cacheado (1 ejecución), distinto endpoint o payload retorna 409 Conflict, clave malformada 400")
    void shouldEnforceIdempotencyKeyAndRejectDuplicateOrMalformedKeys() throws Exception {
        securityFilter.clearState();
        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                19, 19, 0, 38, 38, 0, OffsetDateTime.now(), List.of()
        );
        when(flightSyncService.syncAllFlightData()).thenReturn(summary);

        // Primera petición con Idempotency-Key válida -> 200 OK
        String firstBody = mockMvc.perform(post("/api/microservicios/sync-flights/all")
                        .header("X-User-Role", "ADMIN")
                        .header("Idempotency-Key", "sync-op-2026-0001")
                        .contentType("application/json")
                        .content("{\"source\":\"manual\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalDestinosProcesados").value(19))
                .andReturn().getResponse().getContentAsString();

        // Segunda petición con la misma Idempotency-Key, mismo endpoint y mismo payload -> 200 OK cacheado sin re-invocar el servicio
        ResultActions replayActions = mockMvc.perform(post("/api/microservicios/sync-flights/all")
                        .header("X-User-Role", "ADMIN")
                        .header("Idempotency-Key", "sync-op-2026-0001")
                        .contentType("application/json")
                        .content("{\"source\":\"manual\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalDestinosProcesados").value(19));
        assertSecurityHeaders(replayActions);
        String replayBody = replayActions.andReturn().getResponse().getContentAsString();

        org.junit.jupiter.api.Assertions.assertEquals(firstBody, replayBody);

        // Misma Idempotency-Key con distinto endpoint -> 409 Conflict (RFC 9457)
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/MADRID")
                                .header("X-User-Role", "ADMIN")
                                .header("Idempotency-Key", "sync-op-2026-0001")
                                .contentType("application/json")
                                .content("{\"source\":\"manual\"}"))
                        .andExpect(status().isConflict())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Conflict"))
                        .andExpect(jsonPath("$.status").value(409))
                        .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/MADRID"))
        );

        // Misma Idempotency-Key con mismo endpoint pero distinto payload -> 409 Conflict (RFC 9457)
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/all")
                                .header("X-User-Role", "ADMIN")
                                .header("Idempotency-Key", "sync-op-2026-0001")
                                .contentType("application/json")
                                .content("{\"source\":\"cron\"}"))
                        .andExpect(status().isConflict())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Conflict"))
                        .andExpect(jsonPath("$.status").value(409))
                        .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/all"))
        );

        // Petición con Idempotency-Key malformada / inyección -> 400 Bad Request (RFC 9457)
        assertSecurityHeaders(
                mockMvc.perform(post("/api/microservicios/sync-flights/all")
                                .header("X-User-Role", "ADMIN")
                                .header("Idempotency-Key", "<script>alert(1)</script>"))
                        .andExpect(status().isBadRequest())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.type").value("about:blank"))
                        .andExpect(jsonPath("$.title").value("Bad Request"))
                        .andExpect(jsonPath("$.status").value(400))
        );

        verify(flightSyncService, org.mockito.Mockito.times(1)).syncAllFlightData();
        verify(flightSyncService, never()).syncFlightData(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Seguridad (SEC-H01): la caché de idempotencia debe acotar su tamaño a MAX_IDEMPOTENCY_ENTRIES evitando crecimiento sin límite")
    void shouldBoundIdempotencyStoreSizeToMaxEntries() throws Exception {
        securityFilter.clearState();
        securityFilter.setMaxRequestsPerWindow(EndpointSecurityFilter.MAX_IDEMPOTENCY_ENTRIES + 50);

        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                19, 19, 0, 38, 38, 0, OffsetDateTime.now(), List.of()
        );
        when(flightSyncService.syncAllFlightData()).thenReturn(summary);

        int totalRequests = EndpointSecurityFilter.MAX_IDEMPOTENCY_ENTRIES + 5;
        for (int i = 0; i < totalRequests; i++) {
            mockMvc.perform(post("/api/microservicios/sync-flights/all")
                            .header("X-User-Role", "ADMIN")
                            .header("Idempotency-Key", "bounded-flights-key-" + i))
                    .andExpect(status().isOk());
        }

        org.junit.jupiter.api.Assertions.assertTrue(
                securityFilter.getIdempotencyStoreSize() <= EndpointSecurityFilter.MAX_IDEMPOTENCY_ENTRIES,
                "El tamaño de idempotencyStore no debe exceder MAX_IDEMPOTENCY_ENTRIES"
        );
        org.junit.jupiter.api.Assertions.assertEquals(5, securityFilter.getIdempotencyStoreSize());
    }

    @Test
    @DisplayName("CorsConfig.sanitizeOrigins debe rechazar wildcards (*) y caer a defaults seguros cuando queda vacío")
    void shouldSanitizeCorsOriginsRejectingWildcards() {
        CorsConfig corsConfig = new CorsConfig();

        String[] filtered = corsConfig.sanitizeOrigins(new String[]{"*", "https://*.evil.com", "  ", null, "https://grandprixtracker.com"});
        assertEquals(1, filtered.length);
        assertEquals("https://grandprixtracker.com", filtered[0]);

        String[] fallback = corsConfig.sanitizeOrigins(new String[]{"*", "   "});
        assertEquals(3, fallback.length);
        assertFalse(Arrays.asList(fallback).contains("*"));
        assertTrue(Arrays.asList(fallback).contains("http://localhost:3000"));

        String[] nullFallback = corsConfig.sanitizeOrigins(null);
        assertEquals(3, nullFallback.length);
    }

    @Test
    @DisplayName("El endpoint de lectura GET /targets debe seguir accesible incluso cuando flights.security.api-key está activa")
    void shouldAllowGetTargetsWhenApiKeyIsConfigured() throws Exception {
        securityFilter.setConfiguredApiKey("super-secret-flights-key-2026");

        assertSecurityHeaders(
                mockMvc.perform(get("/api/microservicios/sync-flights/targets"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.success").value(true))
                        .andExpect(jsonPath("$.data.length()").value(19))
        );
    }

    private void assertSecurityHeaders(ResultActions actions) throws Exception {
        actions.andExpect(header().string("Strict-Transport-Security", "max-age=31536000; includeSubDomains"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-XSS-Protection", "0"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(header().string("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0"));
    }
}
