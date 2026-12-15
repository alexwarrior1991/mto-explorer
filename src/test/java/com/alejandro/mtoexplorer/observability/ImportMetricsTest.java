package com.alejandro.mtoexplorer.observability;

import com.alejandro.mtoexplorer.imports.FileImportResult;
import com.alejandro.mtoexplorer.imports.FileImportResult.Status;
import com.alejandro.mtoexplorer.imports.event.MastersImported;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link ImportMetrics} con un {@link SimpleMeterRegistry}: el registro de Micrometer que guarda los
 * valores en memoria y deja leerlos. El de la aplicación (el puente a OpenTelemetry) no deja: sus
 * {@code count()} devuelven NaN, porque los valores viven en OpenTelemetry. Lo que llega a
 * OpenTelemetry lo comprueba {@code TelemetryTest}.
 */
class ImportMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ImportMetrics metrics = new ImportMetrics(registry);

    @Test
    void countsEachLoadByMaster() {
        metrics.onImport(event(result("LOV", Status.LOADED, 765, 500), result("PROFILE", Status.LOADED, 30215, 14000)));
        metrics.onImport(event(result("LOV", Status.LOADED, 770, 700), result("PROFILE", Status.UNCHANGED, 0, 0)));

        assertEquals(2, registry.get("mto.import.loads").tag("master", "LOV").counter().count());
        assertEquals(1, registry.get("mto.import.loads").tag("master", "PROFILE").counter().count());
        assertEquals(1200, registry.get("mto.import.duration").tag("master", "LOV").timer()
                .totalTime(TimeUnit.MILLISECONDS));
    }

    @Test
    void theGaugeHasTheRowsOfTheLastLoad() {
        metrics.onImport(event(result("PROFILE", Status.LOADED, 30215, 14000)));
        metrics.onImport(event(result("PROFILE", Status.LOADED, 30300, 14100)));

        assertEquals(30300, registry.get("mto.import.rows").tag("master", "PROFILE").gauge().value());
    }

    @Test
    void whatWasNotLoadedIsNotCounted() {
        metrics.onImport(event(result("LOV", Status.UNCHANGED, 0, 0), result("PROFILE", Status.MISSING, 0, 0)));

        assertNull(registry.find("mto.import.loads").counter());
        assertNull(registry.find("mto.import.rows").gauge());
    }

    private static MastersImported event(FileImportResult... results) {
        return new MastersImported(Instant.now(), List.of(results));
    }

    private static FileImportResult result(String master, Status status, int rows, long durationMs) {
        return new FileImportResult(master, master.toLowerCase() + "-master.xlsx", status, rows, durationMs, null);
    }
}
