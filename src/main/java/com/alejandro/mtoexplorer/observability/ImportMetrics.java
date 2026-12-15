package com.alejandro.mtoexplorer.observability;

import com.alejandro.mtoexplorer.imports.FileImportResult;
import com.alejandro.mtoexplorer.imports.event.MastersImported;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Las métricas de la importación, una serie por maestro (etiqueta {@code master}). Escucha
 * {@link MastersImported}, igual que la caché y el SSE: el importador no sabe que existen.
 *
 * <ul>
 *   <li>{@code mto.import.loads} (Counter): cuántas veces se ha cargado. Solo sube.
 *   <li>{@code mto.import.duration} (Timer): cuánto tardó cada carga. Da la cuenta, la suma y el máximo,
 *       y con ellos la media; OpenTelemetry lo exporta como histograma.
 *   <li>{@code mto.import.rows} (Gauge): las filas de la última carga. Sube y baja; se lee cuando se
 *       exporta, no cuando cambia.
 * </ul>
 *
 * <p>Solo cuenta lo que se cargó: {@code MastersImported} no sale si los dos ficheros están
 * UNCHANGED, y el vigilante pregunta cada 30 s. Tras un reinicio sin cambios, {@code mto.import.rows}
 * no aparece hasta la siguiente carga: el valor vive en memoria.
 */
@ApplicationScoped
public class ImportMetrics {

    private final MeterRegistry registry;

    /**
     * Micrometer guarda el número de un Gauge con una referencia débil: si nadie más lo guarda, el
     * recolector de basura se lo lleva y la métrica pasa a valer NaN. Este mapa es esa referencia.
     */
    private final Map<String, AtomicInteger> rows = new ConcurrentHashMap<>();

    ImportMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    void onImport(@Observes MastersImported event) {
        for (FileImportResult result : event.results()) {
            if (result.loaded()) {
                record(result);
            }
        }
    }

    private void record(FileImportResult result) {
        Tags tags = Tags.of("master", result.master());
        registry.counter("mto.import.loads", tags).increment();
        registry.timer("mto.import.duration", tags).record(Duration.ofMillis(result.durationMs()));
        rows.computeIfAbsent(result.master(), master -> registry.gauge("mto.import.rows", tags, new AtomicInteger()))
                .set(result.rows());
    }
}
