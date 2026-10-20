package com.uade.microservices.flights.scheduler;

import com.uade.microservices.flights.dto.response.FlightSyncAllSummaryDto;
import com.uade.microservices.flights.service.FlightSyncService;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FlightSyncSchedulerTest {

    @Mock
    private FlightSyncService flightSyncService;

    @InjectMocks
    private FlightSyncScheduler scheduler;

    @Test
    @DisplayName("El programador CRON debe invocar syncAllFlightData en su ejecución programada")
    void shouldCallSyncAllFlights() {
        FlightSyncAllSummaryDto mockSummary = new FlightSyncAllSummaryDto(
                19, 19, 0, 76, 50, 26, OffsetDateTime.now(), List.of()
        );

        when(flightSyncService.syncAllFlightData()).thenReturn(mockSummary);

        scheduler.executeDailyFlightsSync();

        verify(flightSyncService, times(1)).syncAllFlightData();
    }
}
