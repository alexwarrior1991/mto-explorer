package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import com.alejandro.mtoexplorer.repository.QualitySnapshotRepository;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Sin Quarkus, como {@link QualityServiceTest}: {@code @WithTransaction} no actúa al llamar al
 * constructor directamente. Basta para el caso sin datos, que no llega a tocar la sesión.
 *
 * <p>El caso con datos (borrar la foto de hoy y escribir la nueva) necesita la base de datos:
 * {@code QualitySnapshotJobTest}.
 */
class QualityHistoryServiceTest {

    private final QualityService quality = mock(QualityService.class);
    private final QualitySnapshotRepository snapshots = mock(QualitySnapshotRepository.class);
    private final ExplorerConfig config = mock(ExplorerConfig.class);
    private final ExplorerConfig.Jobs jobs = mock(ExplorerConfig.Jobs.class);

    @Test
    void withoutDataTodaysSnapshotIsLeftAlone() {
        when(config.jobs()).thenReturn(jobs);
        when(jobs.timeZone()).thenReturn(ZoneId.of("Europe/Madrid"));
        when(quality.perExecutionPackage()).thenReturn(Uni.createFrom().item(List.of()));
        QualityHistoryService service = new QualityHistoryService(quality, snapshots, config);

        assertEquals(List.of(), service.takeSnapshot().await().indefinitely());

        // Borrar la foto de hoy para no escribir nada dejaría el día vacío.
        verify(snapshots, never()).deleteDay(any());
    }
}
