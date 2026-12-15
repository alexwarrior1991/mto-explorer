package com.alejandro.mtoexplorer.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricExporter;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Los exportadores de OpenTelemetry en los tests: guardan en memoria lo que en dev va por OTLP a
 * Grafana LGTM.
 *
 * <p>Quarkus elige los exportadores por CDI ({@code quarkus.otel.*.exporter=cdi}, el valor por
 * defecto): si hay un bean {@code SpanExporter}, {@code MetricExporter} o {@code LogRecordExporter},
 * usa ese en lugar del de OTLP. Como está en {@code src/test}, vale para todos los {@code @QuarkusTest}:
 * ningún test intenta mandar nada a un colector que no existe.
 *
 * <p>Los exportadores trabajan por lotes (las trazas cada pocos segundos, las métricas cada minuto).
 * {@link #flush()} los vacía ya, para que un test no tenga que esperar.
 *
 * <p>{@link OpenTelemetry} se pide con {@link Instance}, al usarlo: para crearlo, Quarkus necesita los
 * exportadores que produce esta clase, y pedirlo en el constructor sería un ciclo.
 */
@ApplicationScoped
public class InMemoryTelemetry {

    private final InMemorySpanExporter spans = InMemorySpanExporter.create();
    private final InMemoryMetricExporter metrics = InMemoryMetricExporter.create();
    private final InMemoryLogRecordExporter logs = InMemoryLogRecordExporter.create();

    private final Instance<OpenTelemetry> openTelemetry;

    InMemoryTelemetry(Instance<OpenTelemetry> openTelemetry) {
        this.openTelemetry = openTelemetry;
    }

    @Produces
    @Singleton
    InMemorySpanExporter spanExporter() {
        return spans;
    }

    @Produces
    @Singleton
    InMemoryMetricExporter metricExporter() {
        return metrics;
    }

    @Produces
    @Singleton
    InMemoryLogRecordExporter logExporter() {
        return logs;
    }

    /** Olvida lo exportado hasta ahora. */
    public void reset() {
        flush();
        spans.reset();
        metrics.reset();
        logs.reset();
    }

    /** Exporta ya lo que esté pendiente en los tres. */
    public void flush() {
        OpenTelemetrySdk sdk = (OpenTelemetrySdk) openTelemetry.get();
        sdk.getSdkTracerProvider().forceFlush().join(10, TimeUnit.SECONDS);
        sdk.getSdkMeterProvider().forceFlush().join(10, TimeUnit.SECONDS);
        sdk.getSdkLoggerProvider().forceFlush().join(10, TimeUnit.SECONDS);
    }

    /**
     * Los spans exportados, en cuanto cumplan {@code ready}. El del servidor HTTP se cierra cuando la
     * respuesta ya ha salido: el test puede tenerla antes de que el span exista.
     */
    public List<SpanData> spans(Predicate<List<SpanData>> ready) {
        return until(spans::getFinishedSpanItems, ready);
    }

    public List<MetricData> metrics(Predicate<List<MetricData>> ready) {
        return until(metrics::getFinishedMetricItems, ready);
    }

    public List<LogRecordData> logs(Predicate<List<LogRecordData>> ready) {
        return until(logs::getFinishedLogRecordItems, ready);
    }

    private <T> List<T> until(Supplier<List<T>> items, Predicate<List<T>> ready) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        List<T> current;
        do {
            flush();
            current = items.get();
            if (ready.test(current)) {
                return current;
            }
            Thread.onSpinWait();
        } while (System.nanoTime() < deadline);
        return current;
    }
}
