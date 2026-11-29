package com.uade.microservices.flights.controller;

import com.uade.microservices.flights.dto.response.FlightSyncAllSummaryDto;
import com.uade.microservices.flights.dto.response.FlightSyncResultDto;
import com.uade.microservices.flights.model.GranPremioTarget;
import com.uade.microservices.flights.service.FlightSyncService;
import com.uade.microservices.flights.shared.exception.GlobalExceptionHandler;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class FlightSyncControllerTest {

    private MockMvc mockMvc;

    @Mock
    private FlightSyncService flightSyncService;

    @InjectMocks
    private FlightSyncController flightSyncController;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(flightSyncController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("POST /api/microservicios/sync-flights y sus alias (/all, /sync-all) deben responder 200 OK y ejecutar masivo completo")
    void shouldExecuteSyncAllAndAliases() throws Exception {
        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                19, 19, 0, 38, 38, 0, OffsetDateTime.now(), List.of()
        );

        when(flightSyncService.syncAllFlightData()).thenReturn(summary);

        for (String path : List.of(
                "/api/microservicios/sync-flights",
                "/api/microservicios/sync-flights/all",
                "/api/microservicios/sync-flights/sync-all"
        )) {
            mockMvc.perform(post(path))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.totalDestinosProcesados").value(19))
                    .andExpect(jsonPath("$.data.destinosExitosos").value(19));
        }

        verify(flightSyncService, times(3)).syncAllFlightData();
    }

    @Test
    @DisplayName("POST /api/microservicios/sync-flights/new-destinations y sus alias (/nuevos-destinos, /sync-new, /new) deben responder 200 OK")
    void shouldExecuteSyncNewDestinationsAndAliases() throws Exception {
        FlightSyncAllSummaryDto summary = new FlightSyncAllSummaryDto(
                10, 10, 0, 20, 20, 0, OffsetDateTime.now(), List.of()
        );

        when(flightSyncService.syncNewDestinationsFlightData()).thenReturn(summary);

        for (String path : List.of(
                "/api/microservicios/sync-flights/new-destinations",
                "/api/microservicios/sync-flights/nuevos-destinos",
                "/api/microservicios/sync-flights/sync-new",
                "/api/microservicios/sync-flights/new"
        )) {
            mockMvc.perform(post(path))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.totalDestinosProcesados").value(10))
                    .andExpect(jsonPath("$.data.destinosExitosos").value(10));
        }

        verify(flightSyncService, times(4)).syncNewDestinationsFlightData();
    }

    @Test
    @DisplayName("POST /api/microservicios/sync-flights/{target} debe procesar destino individual")
    void shouldExecuteSingleTarget() throws Exception {
        FlightSyncResultDto result = new FlightSyncResultDto(
                GranPremioTarget.SAKHIR,
                "Sakhir",
                "BAH",
                LocalDate.parse("2027-03-14"),
                LocalDate.parse("2027-03-11"),
                LocalDate.parse("2027-03-15"),
                6, 6, 0, 3, 3,
                "SUCCESS",
                "Sincronización completada",
                OffsetDateTime.now(),
                List.of()
        );

        when(flightSyncService.syncFlightData(GranPremioTarget.SAKHIR)).thenReturn(result);

        mockMvc.perform(post("/api/microservicios/sync-flights/SAKHIR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.codigoAeropuertoDestino").value("BAH"))
                .andExpect(jsonPath("$.data.nombreCiudad").value("Sakhir"));

        verify(flightSyncService).syncFlightData(GranPremioTarget.SAKHIR);
    }

    @Test
    @DisplayName("POST /api/microservicios/sync-flights/{target} con target inválido debe responder 400 Bad Request con RFC 9457 Problem Details")
    void shouldReturn400OnInvalidTarget() throws Exception {
        mockMvc.perform(post("/api/microservicios/sync-flights/DESTINO_INEXISTENTE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/DESTINO_INEXISTENTE"))
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    @DisplayName("Seguridad: debe rechazar con 400 Bad Request payloads de SQLi, XSS, CRLF Log Injection y longitud excesiva sin reflejar el payload y cumpliendo RFC 9457")
    void shouldRejectMaliciousPayloadsWithoutReflectingInput() throws Exception {
        List<String> maliciousPayloads = List.of(
                "' OR 1=1--",
                "MADRID'; DROP TABLE vuelos;--",
                "<script>alert(1)",
                "<img src=x onerror=alert(1)>",
                "MADRID\r\nINFO: Fake log entry",
                "A".repeat(65)
        );

        for (String payload : maliciousPayloads) {
            mockMvc.perform(post("/api/microservicios/sync-flights/{target}", payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.type").value("about:blank"))
                    .andExpect(jsonPath("$.title").value("Bad Request"))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.detail").exists())
                    .andExpect(jsonPath("$.instance").exists())
                    .andExpect(content().string(not(containsString("<script>"))))
                    .andExpect(content().string(not(containsString("onerror"))))
                    .andExpect(content().string(not(containsString("DROP TABLE"))))
                    .andExpect(content().string(not(containsString("Fake log entry"))));
        }

        // Payloads con '/' que alteran segmentos de URI deben ser rechazados con 404 sin reflejar el script
        mockMvc.perform(post("/api/microservicios/sync-flights/<script>alert(1)</script>"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(content().string(not(containsString("<script>"))));

        verify(flightSyncService, never()).syncFlightData(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("Seguridad: métodos HTTP no permitidos (DELETE, PUT, GET en ruta POST) deben retornar 405 Method Not Allowed con estructura RFC 9457")
    void shouldReturn405OnUnsupportedHttpMethods() throws Exception {
        mockMvc.perform(delete("/api/microservicios/sync-flights/MADRID"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Method Not Allowed"))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.detail").value("Método HTTP no permitido para este endpoint."))
                .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/MADRID"))
                .andExpect(jsonPath("$.message").value("Método HTTP no permitido para este endpoint."));

        mockMvc.perform(put("/api/microservicios/sync-flights/all"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(405));

        mockMvc.perform(get("/api/microservicios/sync-flights/all"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(405));
    }

    @Test
    @DisplayName("Seguridad: GlobalExceptionHandler no debe filtrar detalles internos SQL ni mensajes de RuntimeException en errores 409, 422, 500 y 503 (RFC 9457)")
    void shouldNotLeakInternalDetailsOnExceptions() throws Exception {
        when(flightSyncService.syncFlightData(GranPremioTarget.MADRID))
                .thenThrow(new DataIntegrityViolationException("ERROR: duplicate key value violates unique constraint \"uk_vuelos_secret_table\""));

        mockMvc.perform(post("/api/microservicios/sync-flights/MADRID"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/MADRID"))
                .andExpect(content().string(not(containsString("uk_vuelos_secret_table"))));

        when(flightSyncService.syncFlightData(GranPremioTarget.BAKU))
                .thenThrow(new RuntimeException("Secret internal stack trace or credentials paths /etc/passwd"));

        mockMvc.perform(post("/api/microservicios/sync-flights/BAKU"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("Ha ocurrido un error interno en el microservicio."))
                .andExpect(jsonPath("$.instance").value("/api/microservicios/sync-flights/BAKU"))
                .andExpect(jsonPath("$.message").value("Ha ocurrido un error interno en el microservicio."))
                .andExpect(content().string(not(containsString("/etc/passwd"))));

        when(flightSyncService.syncFlightData(GranPremioTarget.AUSTIN))
                .thenThrow(new CannotCreateTransactionException("Pool exhausted"));

        mockMvc.perform(post("/api/microservicios/sync-flights/AUSTIN"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Service Unavailable"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.detail").value("Servicio temporalmente no disponible"))
                .andExpect(content().string(not(containsString("Supabase"))))
                .andExpect(content().string(not(containsString("6543"))))
                .andExpect(content().string(not(containsString("5432"))));

        when(flightSyncService.syncFlightData(GranPremioTarget.LUSAIL))
                .thenThrow(new IllegalStateException("Ciudad destino no configurada"));

        mockMvc.perform(post("/api/microservicios/sync-flights/LUSAIL"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").value("Ciudad destino no configurada"));
    }

    @Test
    @DisplayName("GET /api/microservicios/sync-flights/targets debe devolver catálogo informativo con 19 destinos")
    void shouldReturnTargetsList() throws Exception {
        mockMvc.perform(get("/api/microservicios/sync-flights/targets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(19));
    }

    @Test
    @DisplayName("syncFlightData invocado directamente debe soportar todos los alias y rechazar null o blank")
    void shouldHandleDirectTargetAliasesAndNullOrBlankTarget() {
        FlightSyncAllSummaryDto allSummary = new FlightSyncAllSummaryDto(
                19, 19, 0, 38, 38, 0, OffsetDateTime.now(), List.of()
        );
        FlightSyncAllSummaryDto newSummary = new FlightSyncAllSummaryDto(
                10, 10, 0, 20, 20, 0, OffsetDateTime.now(), List.of()
        );
        when(flightSyncService.syncAllFlightData()).thenReturn(allSummary);
        when(flightSyncService.syncNewDestinationsFlightData()).thenReturn(newSummary);

        assertEquals(HttpStatus.BAD_REQUEST, flightSyncController.syncFlightData(null).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, flightSyncController.syncFlightData("   ").getStatusCode());

        for (String alias : List.of("all", "sync-all")) {
            ResponseEntity<?> res = flightSyncController.syncFlightData(alias);
            assertEquals(HttpStatus.OK, res.getStatusCode());
        }

        for (String alias : List.of("new-destinations", "nuevos-destinos", "sync-new", "new")) {
            ResponseEntity<?> res = flightSyncController.syncFlightData(alias);
            assertEquals(HttpStatus.OK, res.getStatusCode());
        }

        verify(flightSyncService, times(2)).syncAllFlightData();
        verify(flightSyncService, times(4)).syncNewDestinationsFlightData();
    }

    @Test
    @DisplayName("GlobalExceptionHandler debe cubrir todos los handlers y fallback de request/mensaje nulo")
    void shouldCoverAllGlobalExceptionHandlerBranches() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        MockHttpServletRequest requestWithNullUri = new MockHttpServletRequest();
        requestWithNullUri.setRequestURI(null);

        var badArgWithMsg = handler.handleIllegalArgumentException(new IllegalArgumentException("Parametro malo"), requestWithNullUri);
        assertEquals(HttpStatus.BAD_REQUEST, badArgWithMsg.getStatusCode());
        assertNotNull(badArgWithMsg.getBody());
        assertEquals("Parametro malo", badArgWithMsg.getBody().getDetail());
        assertEquals("/api/microservicios/sync-flights", badArgWithMsg.getBody().getInstance());

        var badArgNullMsg = handler.handleIllegalArgumentException(new IllegalArgumentException((String) null), null);
        assertEquals(HttpStatus.BAD_REQUEST, badArgNullMsg.getStatusCode());
        assertNotNull(badArgNullMsg.getBody());
        assertEquals("Argumento de petición inválido.", badArgNullMsg.getBody().getDetail());
        assertEquals("/api/microservicios/sync-flights", badArgNullMsg.getBody().getInstance());

        var badStateNullMsg = handler.handleIllegalStateException(new IllegalStateException((String) null), null);
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, badStateNullMsg.getStatusCode());
        assertNotNull(badStateNullMsg.getBody());
        assertEquals("Estado inválido para procesar la operación.", badStateNullMsg.getBody().getDetail());

        var typeMismatch = handler.handleMethodArgumentTypeMismatchException(
                new MethodArgumentTypeMismatchException("abc", Integer.class, "id", null, new NumberFormatException("abc")),
                new MockHttpServletRequest("GET", "/api/microservicios/sync-flights/test")
        );
        assertEquals(HttpStatus.BAD_REQUEST, typeMismatch.getStatusCode());
        assertNotNull(typeMismatch.getBody());
        assertFalse(typeMismatch.getBody().isSuccess());
        assertEquals("/api/microservicios/sync-flights/test", typeMismatch.getBody().getInstance());

        var txFail = handler.handleCannotCreateTransactionException(
                new CannotCreateTransactionException("Connection refused to pooler 6543"),
                new MockHttpServletRequest("POST", "/api/microservicios/sync-flights/MADRID")
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, txFail.getStatusCode());
        assertNotNull(txFail.getBody());
        assertEquals("Servicio temporalmente no disponible", txFail.getBody().getDetail());
        assertTrue(!txFail.getBody().getDetail().contains("Supabase"));
    }
}
