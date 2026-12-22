package com.alejandro.mtoexplorer.observability;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.api.Roles;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.data.PointData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lo que la aplicación exporta por OpenTelemetry, leído de {@link InMemoryTelemetry} en lugar de
 * Grafana: la forma de las trazas, el sampler, la relación entre un log y su traza, y las métricas.
 */
@QuarkusTest
@TestSecurity(user = "alice", roles = {Roles.ADMIN, Roles.USER})
@WithTestResource(MasterFixturesResource.class)
class TelemetryTest {

    private static final AttributeKey<String> MASTER_TAG = AttributeKey.stringKey("master");

    @Inject
    InMemoryTelemetry telemetry;

    @Inject
    ScriptedChatModel model;

    @Inject
    CircuitBreakerMaintenance breakers;

    @BeforeEach
    void reset() {
        telemetry.reset();
        model.reset();
        breakers.resetAll();
    }

    @Test
    void anImportIsOneTraceWithASpanPerMaster() {
        given().post("/api/loads").then().statusCode(200);

        List<SpanData> spans = telemetry.spans(has("POST /api/loads"));
        SpanData request = span(spans, "POST /api/loads");
        SpanData importAll = span(spans, "MasterImportService.importAll");
        SpanData lov = span(spans, "import LOV");
        SpanData profile = span(spans, "import PROFILE");

        // La petición, el @WithSpan del servicio y los dos spans a mano, uno dentro de otro.
        assertEquals(request.getSpanId(), importAll.getParentSpanId());
        assertEquals(importAll.getSpanId(), lov.getParentSpanId());
        assertEquals(importAll.getSpanId(), profile.getParentSpanId());
        assertEquals(request.getTraceId(), profile.getTraceId());

        assertEquals("lov-master.xlsx", lov.getAttributes().get(ImportTelemetry.FILE));
        assertEquals("LOADED", lov.getAttributes().get(ImportTelemetry.STATUS));
        assertEquals(4L, lov.getAttributes().get(ImportTelemetry.ROWS));
        assertEquals(25L, profile.getAttributes().get(ImportTelemetry.ROWS));
        assertEquals("Excel leído", profile.getEvents().getFirst().getName());

        // Las sentencias SQL de los maestros no se guardan (ImportSampler); las demás, sí: vaciar la
        // caché al acabar (Redis) cuelga del span del servicio.
        assertTrue(spans.stream().noneMatch(s -> s.getParentSpanId().equals(lov.getSpanId())
                || s.getParentSpanId().equals(profile.getSpanId())), () -> names(spans));
        assertTrue(spans.stream().anyMatch(s -> s.getKind() == SpanKind.CLIENT
                && s.getParentSpanId().equals(importAll.getSpanId())), () -> names(spans));
    }

    @Test
    void theImportLogCarriesTheSpanOfItsMaster() {
        given().post("/api/loads").then().statusCode(200);

        SpanData lov = span(telemetry.spans(has("import LOV")), "import LOV");
        LogRecordData log = telemetry.logs(logs -> logs.stream().anyMatch(isImportLog())).stream()
                .filter(isImportLog()).findFirst().orElseThrow();

        // Es lo que pone traceId= en la consola, y con lo que Grafana salta de Loki a Tempo.
        assertEquals(lov.getTraceId(), log.getSpanContext().getTraceId());
        assertEquals(lov.getSpanId(), log.getSpanContext().getSpanId());
    }

    @Test
    void aQuestionIsOneTraceWithItsTools() {
        model.callTool("quality", "{\"ep\": \"ep1\"}").answer(ScriptedChatModel::lastMessageText);

        given().contentType(ContentType.JSON).body(Map.of("question", "¿Cuánto queda por revisar en EP1?"))
                .post("/api/assistant")
                .then().statusCode(200);

        List<SpanData> spans = telemetry.spans(has("POST /api/assistant"));
        SpanData request = span(spans, "POST /api/assistant");
        SpanData chat = span(spans, "langchain4j.aiservices.MasterAssistant.chat");
        SpanData tool = span(spans, "langchain4j.tools.quality");

        assertEquals(request.getSpanId(), chat.getParentSpanId());
        assertEquals(chat.getSpanId(), tool.getParentSpanId());
        // Lo que entra y sale de la herramienta no va en la traza (quarkus.langchain4j.tracing.*).
        assertTrue(tool.getAttributes().asMap().keySet().stream()
                .noneMatch(key -> key.getKey().contains("argument") || key.getKey().contains("result")),
                () -> tool.getAttributes().toString());
    }

    @Test
    void theMetricsReachOpenTelemetry() {
        given().post("/api/loads").then().statusCode(200);
        model.callTool("quality", "{\"ep\": \"ep1\"}").answer(ScriptedChatModel::lastMessageText);
        given().contentType(ContentType.JSON).body(Map.of("question", "¿Y EP1?"))
                .post("/api/assistant")
                .then().statusCode(200);

        List<MetricData> metrics = telemetry.metrics(
                all -> metric(all, "mto.assistant.tool.calls").isPresent() && metric(all, "mto.import.rows").isPresent());

        // Las propias (ImportMetrics, AssistantMetrics), con su etiqueta.
        assertTrue(hasPoint(metrics, "mto.import.loads", MASTER_TAG, "LOV"));
        assertTrue(hasPoint(metrics, "mto.import.duration", MASTER_TAG, "PROFILE"));
        assertTrue(hasPoint(metrics, "mto.import.rows", MASTER_TAG, "PROFILE"));
        assertTrue(hasPoint(metrics, "mto.assistant.tool.calls", AttributeKey.stringKey("tool"), "quality"));
        // Las de las extensiones: Micrometer (HTTP, por la plantilla de la ruta) y LangChain4j.
        assertTrue(hasPoint(metrics, "http.server.requests", AttributeKey.stringKey("uri"), "/api/loads"));
        assertTrue(hasPoint(metrics, "langchain4j.aiservices.counted", AttributeKey.stringKey("aiservice"),
                "MasterAssistant"));
    }

    private static Predicate<List<SpanData>> has(String name) {
        return spans -> spans.stream().anyMatch(s -> s.getName().equals(name));
    }

    private static SpanData span(List<SpanData> spans, String name) {
        return spans.stream().filter(s -> s.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("Falta el span " + name + " en " + names(spans)));
    }

    private static String names(List<SpanData> spans) {
        return spans.stream().map(s -> s.getName() + "(" + s.getKind() + ")").toList().toString();
    }

    private static Predicate<LogRecordData> isImportLog() {
        return log -> log.getBodyValue() != null && log.getBodyValue().asString().startsWith("Importado lov-master.xlsx");
    }

    private static Optional<MetricData> metric(List<MetricData> metrics, String name) {
        // Cada exportación añade una copia; la última es la más reciente.
        return metrics.stream().filter(m -> m.getName().equals(name)).reduce((first, second) -> second);
    }

    private static boolean hasPoint(List<MetricData> metrics, String name, AttributeKey<String> key, String value) {
        return metric(metrics, name).stream()
                .flatMap(m -> m.getData().getPoints().stream())
                .map(PointData::getAttributes)
                .map((Attributes attributes) -> attributes.get(key))
                .anyMatch(value::equals);
    }
}
