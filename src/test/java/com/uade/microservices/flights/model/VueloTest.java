package com.uade.microservices.flights.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class VueloTest {

    @Test
    @DisplayName("prePersist debe inicializar createdAt y stockAsientos cuando son nulos, y preservarlos cuando ya existen")
    void shouldInitializeDefaultsInPrePersistAndPreserveExistingValues() {
        Vuelo vuelo = new Vuelo();
        vuelo.setCreatedAt(null);
        vuelo.setStockAsientos(null);

        vuelo.prePersist();

        assertNotNull(vuelo.getCreatedAt());
        assertEquals(0, vuelo.getStockAsientos());

        OffsetDateTime existingTime = OffsetDateTime.parse("2026-09-10T10:00:00Z");
        vuelo.setCreatedAt(existingTime);
        vuelo.setStockAsientos(25);

        vuelo.prePersist();

        assertEquals(existingTime, vuelo.getCreatedAt());
        assertEquals(25, vuelo.getStockAsientos());
    }

    @Test
    @DisplayName("equals y hashCode deben basarse en idVuelo y constructor completo debe asignar todos los campos")
    void shouldSupportFullConstructorEqualsAndHashCode() {
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID origen = UUID.randomUUID();
        UUID destino = UUID.randomUUID();
        OffsetDateTime salida = OffsetDateTime.parse("2026-09-10T10:00:00Z");
        OffsetDateTime llegada = OffsetDateTime.parse("2026-09-10T22:00:00Z");

        Vuelo v1 = new Vuelo(id1, "Iberia", origen, destino, salida, llegada, new BigDecimal("850.00"), 12);
        Vuelo v1Copy = new Vuelo();
        v1Copy.setIdVuelo(id1);
        Vuelo v2 = new Vuelo();
        v2.setIdVuelo(id2);

        assertEquals(id1, v1.getIdVuelo());
        assertEquals("Iberia", v1.getAerolinea());
        assertEquals(origen, v1.getOrigenIdCiudad());
        assertEquals(destino, v1.getDestinoIdCiudad());
        assertEquals(salida, v1.getFechaSalida());
        assertEquals(llegada, v1.getFechaLlegada());
        assertEquals(new BigDecimal("850.00"), v1.getPrecioUsd());
        assertEquals(12, v1.getStockAsientos());

        assertEquals(v1, v1);
        assertEquals(v1, v1Copy);
        assertEquals(v1.hashCode(), v1Copy.hashCode());
        assertNotEquals(v1, v2);
        assertNotEquals(v1, "not-a-vuelo");
        assertNotEquals(v1, null);
    }
}
