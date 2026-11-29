package com.uade.microservices.flights.contract;

import com.uade.microservices.flights.config.EndpointSecurityFilter;
import com.uade.microservices.flights.controller.FlightSyncController;
import com.uade.microservices.flights.dto.response.FlightSyncResultDto;
import com.uade.microservices.flights.model.GranPremioTarget;
import com.uade.microservices.flights.service.FlightSyncService;
import com.uade.microservices.flights.shared.exception.GlobalExceptionHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class FlightContractTest {

    @Mock
    private FlightSyncService flightSyncService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        EndpointSecurityFilter filter = new EndpointSecurityFilter("");
        mockMvc = MockMvcBuilders.standaloneSetup(new FlightSyncController(flightSyncService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(filter)
                .build();
    }

    @Test
    @DisplayName("Contrato OpenAPI: docs/openapi.yaml existe y documenta todos los endpoints, cabeceras y RFC 9457")
    void shouldValidateOpenApiContractDocument() throws Exception {
        Path openApiPath = Path.of("docs/openapi.yaml");
        assertTrue(Files.exists(openApiPath), "docs/openapi.yaml debe existir");

        String content = Files.readString(openApiPath);
        assertTrue(content.contains("openapi: 3.0.3"));
        assertTrue(content.contains("/api/microservicios/sync-flights/targets:"));
        assertTrue(content.contains("/api/microservicios/sync-flights/all:"));
        assertTrue(content.contains("/api/microservicios/sync-flights/new-destinations:"));
        assertTrue(content.contains("/api/microservicios/sync-flights/{target}:"));
        assertTrue(content.contains("/actuator/health:"));
        assertTrue(content.contains("X-API-Key"));
        assertTrue(content.contains("X-User-Role"));
        assertTrue(content.contains("Idempotency-Key"));
        assertTrue(content.contains("ProblemDetailResponse"));
    }

    @Test
    @DisplayName("Contrato REST: endpoints cumplen estructura ApiResponse y RFC 9457 Problem Details")
    void shouldComplyWithApiResponseAndProblemDetailsContract() throws Exception {
        FlightSyncResultDto dto = new FlightSyncResultDto(
                GranPremioTarget.MADRID, "Madrid", "MAD",
                LocalDate.parse("2026-09-11"), LocalDate.parse("2026-09-10"), LocalDate.parse("2026-09-13"),
                6, 6, 0, 3, 3, "SUCCESS", "OK", OffsetDateTime.now(), List.of()
        );
        when(flightSyncService.syncFlightData(GranPremioTarget.MADRID)).thenReturn(dto);

        mockMvc.perform(get("/api/microservicios/sync-flights/targets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(post("/api/microservicios/sync-flights/MADRID")
                        .header("X-User-Role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.target").value("MADRID"));

        mockMvc.perform(post("/api/microservicios/sync-flights/DESTINO_INEXISTENTE")
                        .header("X-User-Role", "ADMIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").isString())
                .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/DESTINO_INEXISTENTE"));
    }
}
