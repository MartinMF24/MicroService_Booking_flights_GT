package com.uade.microservices.flights.scheduler;

import com.uade.microservices.flights.dto.response.FlightSyncAllSummaryDto;
import com.uade.microservices.flights.service.FlightSyncService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Programador de tareas periódicas (CRON) para la sincronización automática de vuelos y stock.
 * Se ejecuta automáticamente una vez al día según la expresión cron configurada.
 * Permanece inactivo por defecto (matchIfMissing = false) para proteger la cuota de peticiones de RapidAPI.
 */
@Component
@ConditionalOnProperty(name = "flights.sync.cron.enabled", havingValue = "true", matchIfMissing = false)
public class FlightSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(FlightSyncScheduler.class);

    private final FlightSyncService flightSyncService;

    public FlightSyncScheduler(FlightSyncService flightSyncService) {
        this.flightSyncService = flightSyncService;
    }

    /**
     * Tarea programada diaria.
     * Expresión CRON por defecto: "0 0 3 * * ?" (todos los días a las 03:00 AM UTC).
     * Puede personalizarse mediante la propiedad 'flights.sync.cron.expression' o FLIGHTS_CRON_EXPRESSION.
     */
    @Scheduled(cron = "${flights.sync.cron.expression:0 0 3 * * ?}", zone = "${flights.sync.cron.timezone:UTC}")
    public void executeDailyFlightsSync() {
        log.info("⏰ [CRON DIARIO] Iniciando sincronización programada de vuelos y stock para todos los Grandes Premios...");
        try {
            FlightSyncAllSummaryDto summary = flightSyncService.syncAllFlightData();
            log.info("✅ [CRON DIARIO] Sincronización completada exitosamente: {} destinos exitosos de {}, {} vuelos creados, {} actualizados.",
                    summary.destinosExitosos(), summary.totalDestinosProcesados(),
                    summary.totalVuelosCreados(), summary.totalVuelosActualizados());
        } catch (Exception ex) {
            log.error("❌ [CRON DIARIO] Error crítico durante la ejecución de la sincronización programada: {}", ex.getMessage(), ex);
        }
    }
}
