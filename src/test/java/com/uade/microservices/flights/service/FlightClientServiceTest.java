package com.uade.microservices.flights.service;

import com.uade.microservices.flights.config.FlightRapidApiProperties;
import com.uade.microservices.flights.dto.rapidapi.FlightRawDto;
import com.uade.microservices.flights.model.FlightDirection;
import com.uade.microservices.flights.model.GranPremioTarget;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FlightClientServiceTest {

    @Mock
    private RestTemplate restTemplate;

    private FlightRapidApiProperties properties;
    private ObjectMapper objectMapper;
    private FlightClientService clientService;

    @BeforeEach
    void setUp() {
        properties = new FlightRapidApiProperties();
        objectMapper = new ObjectMapper();
        clientService = new FlightClientService(restTemplate, properties, objectMapper);
    }

    private FlightClientService createFastResilientClient(CircuitBreaker circuitBreaker, Retry retry) {
        return new FlightClientService(restTemplate, properties, objectMapper, circuitBreaker, retry);
    }

    @Test
    @DisplayName("Debe activar el fallback de simulación si no se definieron credenciales de RapidAPI")
    void shouldReturnSimulatedFlightsWhenNoCredentials() {
        properties.setKey("");

        List<FlightRawDto> result = clientService.extractFlights(
                "EZE", "MAD", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals(3, result.size());
        assertEquals("EZE", result.get(0).getDepartureAirport());
        assertEquals("MAD", result.get(0).getArrivalAirport());
    }

    @Test
    @DisplayName("Debe activar fallback ante error HTTP 429 (Cuota excedida) sin lanzar excepción")
    void shouldHandleHttp429GracefullyWithFallback() {
        properties.setKey("valid_rapidapi_key_test");
        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS, "Quota Exceeded"));

        List<FlightRawDto> result = clientService.extractFlights(
                "EZE", "GRU", LocalDate.parse("2026-11-05"),
                GranPremioTarget.SAO_PAULO, FlightDirection.IDA
        );

        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals(3, result.size());
    }

    @Test
    @DisplayName("Resiliencia (Retry): debe reintentar exactamente 2 veces ante ResourceAccessException y activar fallback si persiste")
    void shouldRetryExactlyTwiceOnTimeoutAndFallback() {
        properties.setKey("valid_rapidapi_key_test");
        CircuitBreaker cb = CircuitBreaker.of("test-flights-cb-retry", CircuitBreakerConfig.custom()
                .slidingWindowSize(10).minimumNumberOfCalls(10).failureRateThreshold(50.0f).build());
        Retry retry = Retry.of("test-flights-retry", RetryConfig.custom()
                .maxAttempts(2).waitDuration(Duration.ofMillis(1))
                .ignoreExceptions(CallNotPermittedException.class, IllegalArgumentException.class).build());
        FlightClientService fastClient = createFastResilientClient(cb, retry);

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        List<FlightRawDto> result = fastClient.extractFlights(
                "SIN", "EZE", LocalDate.parse("2026-10-11"),
                GranPremioTarget.SINGAPUR, FlightDirection.VUELTA
        );

        assertNotNull(result);
        assertEquals(3, result.size());
        verify(restTemplate, times(2)).exchange(any(), eq(HttpMethod.GET), any(), eq(String.class));
    }

    @Test
    @DisplayName("Resiliencia (Retry): debe recuperarse exitosamente en el segundo intento tras un timeout transitorio")
    void shouldRecoverOnSecondRetryAttempt() {
        properties.setKey("valid_rapidapi_key_test");
        CircuitBreaker cb = CircuitBreaker.of("test-flights-cb-recover", CircuitBreakerConfig.custom()
                .slidingWindowSize(10).minimumNumberOfCalls(10).failureRateThreshold(50.0f).build());
        Retry retry = Retry.of("test-flights-retry-recover", RetryConfig.custom()
                .maxAttempts(2).waitDuration(Duration.ofMillis(1))
                .ignoreExceptions(CallNotPermittedException.class, IllegalArgumentException.class).build());
        FlightClientService fastClient = createFastResilientClient(cb, retry);

        String json = """
        {
          "flights": [
            {
              "airline": "LATAM Airlines",
              "flightNumber": "LA-8001",
              "departureAirport": "EZE",
              "arrivalAirport": "GRU",
              "departureTime": "2026-11-05T08:00:00Z",
              "arrivalTime": "2026-11-05T11:00:00Z",
              "price": 340.0,
              "availableSeats": 12
            }
          ]
        }
        """;

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenThrow(new ResourceAccessException("Temporary timeout"))
                .thenReturn(new ResponseEntity<>(json, HttpStatus.OK));

        List<FlightRawDto> result = fastClient.extractFlights(
                "EZE", "GRU", LocalDate.parse("2026-11-05"),
                GranPremioTarget.SAO_PAULO, FlightDirection.IDA
        );

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("LATAM Airlines", result.get(0).getAirline());
        assertEquals(340.0, result.get(0).getPrice());
        verify(restTemplate, times(2)).exchange(any(), eq(HttpMethod.GET), any(), eq(String.class));
    }

    @Test
    @DisplayName("Resiliencia (CircuitBreaker): fallos consecutivos abren el circuito y la siguiente llamada corta circuito hacia fallback sin invocar RestTemplate")
    void shouldOpenCircuitBreakerAndShortCircuitToFallback() {
        properties.setKey("valid_rapidapi_key_test");
        CircuitBreaker cb = CircuitBreaker.of("test-flights-cb-open", CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .build());
        Retry retry = Retry.of("test-flights-retry-open", RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(1))
                .ignoreExceptions(CallNotPermittedException.class, IllegalArgumentException.class)
                .build());
        FlightClientService fastClient = createFastResilientClient(cb, retry);

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenThrow(new ResourceAccessException("Connection refused"));

        // 2 llamadas x 2 intentos = 4 fallos -> abre el Circuit Breaker
        fastClient.extractFlights("EZE", "MAD", LocalDate.parse("2026-09-10"), GranPremioTarget.MADRID, FlightDirection.IDA);
        fastClient.extractFlights("EZE", "MAD", LocalDate.parse("2026-09-10"), GranPremioTarget.MADRID, FlightDirection.IDA);

        assertEquals(CircuitBreaker.State.OPEN, cb.getState());
        verify(restTemplate, times(4)).exchange(any(), eq(HttpMethod.GET), any(), eq(String.class));

        // 3ra llamada: circuito OPEN -> no debe invocar restTemplate y debe retornar fallback
        List<FlightRawDto> fallbackResult = fastClient.extractFlights(
                "EZE", "MAD", LocalDate.parse("2026-09-10"), GranPremioTarget.MADRID, FlightDirection.IDA
        );

        assertNotNull(fallbackResult);
        assertEquals(3, fallbackResult.size());
        verify(restTemplate, times(4)).exchange(any(), eq(HttpMethod.GET), any(), eq(String.class));
    }

    @Test
    @DisplayName("Debe parsear correctamente una respuesta JSON válida de RapidAPI (variante data.flightOffers con nanos)")
    void shouldParseValidApiResponse() {
        properties.setKey("valid_rapidapi_key_test");
        String json = """
        {
          "data": {
            "flightOffers": [
              {
                "segments": [
                  {
                    "departureTime": "2026-09-10T14:00:00Z",
                    "arrivalTime": "2026-09-11T06:00:00Z",
                    "legs": [
                      {
                        "flightInfo": {
                          "carrierInfo": {
                            "operatingCarrierName": "Iberia"
                          }
                        }
                      }
                    ]
                  }
                ],
                "priceBreakdown": {
                  "total": {
                    "units": 820.0,
                    "nanos": 500000000
                  }
                },
                "availableSeats": 18
              }
            ]
          }
        }
        """;

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenReturn(new ResponseEntity<>(json, HttpStatus.OK));

        List<FlightRawDto> result = clientService.extractFlights(
                "EZE", "MAD", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals("Iberia", result.get(0).getAirline());
        assertEquals(820.5, result.get(0).getPrice(), 0.001);
        assertEquals(18, result.get(0).getAvailableSeats());
    }

    @Test
    @DisplayName("Debe parsear variante result[] y activar fallback cuando la respuesta no tiene vuelos o no es 2xx")
    void shouldParseResultVariantAndFallbackOnEmptyOrNon2xx() {
        properties.setKey("valid_rapidapi_key_test");
        String resultJson = """
        {
          "result": [
            {
              "airline": "Air Europa",
              "flightNumber": "UX-042",
              "departureAirport": "EZE",
              "arrivalAirport": "MAD",
              "departureTime": "2026-09-10T10:00:00Z",
              "arrivalTime": "2026-09-10T22:00:00Z",
              "price": 760.0,
              "availableSeats": 9
            }
          ]
        }
        """;

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenReturn(new ResponseEntity<>(resultJson, HttpStatus.OK));

        List<FlightRawDto> parsed = clientService.extractFlights(
                "EZE.AIRPORT", "MAD.AIRPORT", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );
        assertEquals(1, parsed.size());
        assertEquals("Air Europa", parsed.get(0).getAirline());

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenReturn(new ResponseEntity<>("{\"data\":{}}", HttpStatus.OK));
        List<FlightRawDto> emptyFallback = clientService.extractFlights(
                "EZE", "MAD", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );
        assertEquals(3, emptyFallback.size());

        when(restTemplate.exchange(any(), eq(HttpMethod.GET), any(), eq(String.class)))
                .thenReturn(ResponseEntity.status(HttpStatus.NO_CONTENT).build());
        List<FlightRawDto> noContentFallback = clientService.extractFlights(
                "EZE", "MAD", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );
        assertEquals(3, noContentFallback.size());
    }

    @ParameterizedTest
    @EnumSource(GranPremioTarget.class)
    @DisplayName("Debe generar vuelos simulados coherentes (IDA y VUELTA) para cada sede del catálogo GranPremioTarget")
    void shouldGenerateSimulatedFlightsForAllTargets(GranPremioTarget target) {
        List<FlightRawDto> ida = clientService.generateSimulatedFlights(
                target, "EZE", target.getCodigoAeropuerto(), target.getFechaIda(), FlightDirection.IDA
        );
        List<FlightRawDto> vuelta = clientService.generateSimulatedFlights(
                target, target.getCodigoAeropuerto(), "EZE", null, FlightDirection.VUELTA
        );

        assertEquals(3, ida.size());
        assertEquals(3, vuelta.size());
        assertEquals("EZE", ida.get(0).getDepartureAirport());
        assertEquals(target.getCodigoAeropuerto(), ida.get(0).getArrivalAirport());
        assertTrue(ida.get(0).getPrice() > 0);
        assertTrue(vuelta.get(0).getPrice() > ida.get(0).getPrice());
        assertTrue(ida.get(0).getAvailableSeats() >= 15);
    }

    @Test
    @DisplayName("Seguridad (Prevención SSRF): debe rechazar baseUrl sin esquema https:// y códigos de aeropuerto inválidos sin invocar HTTP")
    void shouldRejectInsecureBaseUrlAndInvalidAirportCode() {
        properties.setKey("valid_rapidapi_key_test");
        properties.setBaseUrl("http://169.254.169.254/latest/meta-data");

        List<FlightRawDto> result = clientService.extractFlights(
                "EZE", "MAD", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );

        assertNotNull(result);
        assertEquals(3, result.size());
        verifyNoInteractions(restTemplate);

        properties.setBaseUrl("https://booking-com15.p.rapidapi.com");
        List<FlightRawDto> badAirportResult = clientService.extractFlights(
                "EZE;DROP", "MAD", LocalDate.parse("2026-09-10"),
                GranPremioTarget.MADRID, FlightDirection.IDA
        );
        assertEquals(3, badAirportResult.size());
        verifyNoInteractions(restTemplate);
    }

    @Test
    @DisplayName("Resiliencia: FlightRestTemplateConfig debe acotar connectTimeout y readTimeout a <= 5000 ms")
    void shouldEnforceTimeoutsUnderFiveSecondsInRestTemplateConfig() {
        com.uade.microservices.flights.config.FlightRestTemplateConfig config =
                new com.uade.microservices.flights.config.FlightRestTemplateConfig();

        RestTemplate template = config.flightRestTemplate();
        assertNotNull(template);
        assertTrue(config.getEffectiveConnectTimeoutMs() <= 5000);
        assertTrue(config.getEffectiveReadTimeoutMs() <= 5000);

        assertEquals(5000, com.uade.microservices.flights.config.FlightRestTemplateConfig.clampTimeout(15000));
        assertEquals(500, com.uade.microservices.flights.config.FlightRestTemplateConfig.clampTimeout(100));
    }
}
