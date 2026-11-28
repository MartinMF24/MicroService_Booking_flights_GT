package com.uade.microservices.flights.repository;

import com.uade.microservices.flights.model.Ciudad;
import com.uade.microservices.flights.model.Vuelo;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
class FlightSyncRepositoryIT {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("flights_it")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    @Autowired
    private CiudadRepository ciudadRepository;

    @Autowired
    private VueloRepository vueloRepository;

    @Test
    @DisplayName("Debe persistir y actualizar (upsert) Ciudad y Vuelo contra PostgreSQL 17 real")
    void shouldPersistAndUpsertCiudadAndVuelo() {
        Ciudad origen = new Ciudad();
        origen.setNombre("Buenos Aires");
        origen = ciudadRepository.saveAndFlush(origen);

        Ciudad destino = new Ciudad();
        destino.setNombre("Madrid");
        destino = ciudadRepository.saveAndFlush(destino);

        assertNotNull(origen.getIdCiudad());
        assertNotNull(destino.getIdCiudad());
        assertTrue(ciudadRepository.findFirstByNombreIgnoreCase("madrid").isPresent());
        assertEquals(1, ciudadRepository.searchByTermIgnoreCase("aires").size());

        OffsetDateTime salida = OffsetDateTime.of(2026, 9, 10, 14, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime llegada = OffsetDateTime.of(2026, 9, 11, 2, 0, 0, 0, ZoneOffset.UTC);

        Vuelo vuelo = new Vuelo();
        vuelo.setAerolinea("Iberia");
        vuelo.setOrigenIdCiudad(origen.getIdCiudad());
        vuelo.setDestinoIdCiudad(destino.getIdCiudad());
        vuelo.setFechaSalida(salida);
        vuelo.setFechaLlegada(llegada);
        vuelo.setPrecioUsd(new BigDecimal("820.00"));
        vuelo.setStockAsientos(15);
        vuelo = vueloRepository.saveAndFlush(vuelo);

        Optional<Vuelo> found = vueloRepository.findFlightForUpsert(
                "iberia", origen.getIdCiudad(), destino.getIdCiudad(), salida
        );
        assertTrue(found.isPresent());
        assertEquals(vuelo.getIdVuelo(), found.get().getIdVuelo());

        // Simular upsert (actualización de precio y stock)
        Vuelo existing = found.get();
        existing.setPrecioUsd(new BigDecimal("799.50"));
        existing.setStockAsientos(22);
        vueloRepository.saveAndFlush(existing);

        Vuelo updated = vueloRepository.findById(vuelo.getIdVuelo()).orElseThrow();
        assertEquals(0, new BigDecimal("799.50").compareTo(updated.getPrecioUsd()));
        assertEquals(22, updated.getStockAsientos());
        assertEquals(1, vueloRepository.count());
    }
}
