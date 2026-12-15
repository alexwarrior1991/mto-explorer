package com.alejandro.mtoexplorer.observability;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * El sampler sin Quarkus: un {@link SdkTracerProvider} montado a mano con él y un exportador en
 * memoria. {@link SimpleSpanProcessor} exporta cada span al cerrarlo, sin lotes.
 */
class ImportSamplerTest {

    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final SdkTracerProvider provider = SdkTracerProvider.builder()
            .setSampler(new ImportSampler())
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build();
    private final Tracer tracer = provider.get("test");

    @AfterEach
    void close() {
        provider.close();
    }

    @Test
    void dropsTheQueriesOfAMasterImport() {
        Span master = tracer.spanBuilder("import PROFILE").setAttribute(ImportTelemetry.MASTER, "PROFILE").startSpan();
        try (Scope ignored = master.makeCurrent()) {
            child("INSERT profile", SpanKind.CLIENT);
            child("leer el Excel", SpanKind.INTERNAL);
        } finally {
            master.end();
        }

        assertEquals(List.of("leer el Excel", "import PROFILE"), names());
    }

    @Test
    void keepsTheQueriesOfEverythingElse() {
        Span request = tracer.spanBuilder("GET /api/quality").setSpanKind(SpanKind.SERVER).startSpan();
        try (Scope ignored = request.makeCurrent()) {
            child("SELECT profile", SpanKind.CLIENT);
        } finally {
            request.end();
        }
        child("SELECT master_load", SpanKind.CLIENT);

        assertEquals(List.of("SELECT profile", "GET /api/quality", "SELECT master_load"), names());
    }

    @Test
    void onlyLooksAtTheDirectParent() {
        // Lo que cuelga de un hijo del maestro (no del maestro) se guarda: el sampler solo ve al padre.
        Span master = tracer.spanBuilder("import LOV").setAttribute(ImportTelemetry.MASTER, "LOV").startSpan();
        try (Scope ignored = master.makeCurrent()) {
            Span step = tracer.spanBuilder("guardar").startSpan();
            try (Scope inner = step.makeCurrent()) {
                child("INSERT lov", SpanKind.CLIENT);
            } finally {
                step.end();
            }
        } finally {
            master.end();
        }

        assertEquals(List.of("INSERT lov", "guardar", "import LOV"), names());
    }

    private void child(String name, SpanKind kind) {
        tracer.spanBuilder(name).setSpanKind(kind).startSpan().end();
    }

    private List<String> names() {
        return exporter.getFinishedSpanItems().stream().map(SpanData::getName).toList();
    }
}
