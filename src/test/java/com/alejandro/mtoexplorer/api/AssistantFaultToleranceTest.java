package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.observability.InMemoryTelemetry;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La tolerancia a fallos de {@code MasterAssistant.chat} (fase 7) de punta a punta: qué se reintenta,
 * cuándo se abre el circuito y qué pasa con la segunda pregunta mientras el modelo piensa la primera.
 *
 * <p>En {@code %test} el reintento no espera ({@code delay} y {@code jitter} a 0) y el circuito se
 * queda abierto 1 s en lugar de 30. El circuito y el bulkhead son de la aplicación, no de cada test:
 * {@link #reset()} cierra el circuito para que un test no herede los fallos del anterior.
 */
@QuarkusTest
@TestSecurity(user = "bob", roles = Roles.USER)
@WithTestResource(MasterFixturesResource.class)
class AssistantFaultToleranceTest {

    /** El nombre con el que SmallRye conoce el método: la clase que genera LangChain4j, no la interfaz. */
    private static final String CHAT = "com.alejandro.mtoexplorer.ai.MasterAssistant$$QuarkusImpl.chat";

    @Inject
    ScriptedChatModel model;

    @Inject
    CircuitBreakerMaintenance breakers;

    @Inject
    InMemoryTelemetry telemetry;

    @BeforeEach
    void reset() {
        model.reset();
        breakers.resetAll();
    }

    @Test
    void aSaturatedModelIsRetried() {
        model.fail(() -> new RateLimitException("too many requests")).answer(request -> "ya");

        ask("hola").statusCode(200).body("answer", equalTo("ya"));

        assertEquals(2, model.requests().size());
    }

    @Test
    void aModelThatIsNotDownloadedIsNotRetried() {
        model.fail(() -> new ModelNotFoundException("model \"qwen3:8b\" not found"));

        ask("hola").statusCode(503)
                .body("type", equalTo("/problems/assistant-unavailable"))
                .body("detail", containsString("ollama pull"));

        assertEquals(1, model.requests().size());
    }

    @Test
    void theRetriesHaveALimit() {
        model.fail(() -> new RateLimitException("uno"))
                .fail(() -> new RateLimitException("dos"))
                .fail(() -> new RateLimitException("tres"));

        ask("hola").statusCode(503)
                .body("type", equalTo("/problems/assistant-unavailable"))
                .body("detail", containsString("tres"));

        // La primera llamada y maxRetries = 2.
        assertEquals(3, model.requests().size());
    }

    @Test
    void theCircuitOpensAfterFourFailuresAndClosesAgain() throws InterruptedException {
        for (int i = 0; i < 4; i++) {
            model.fail(() -> new ProcessingException(new ConnectException("Connection refused")));
            ask("pregunta " + i).statusCode(503).body("type", equalTo("/problems/assistant-unavailable"));
        }

        // Abierto: la quinta ni llega al modelo.
        ask("quinta").statusCode(503)
                .header("Retry-After", "1")
                .body("type", equalTo("/problems/assistant-paused"))
                .body("detail", containsString("ollama pull"));
        assertEquals(4, model.requests().size());

        // Pasado el delay (1 s en %test) deja pasar una de prueba, y si va bien se cierra. Si la clave
        // de application.yml no se aplicase, serían los 5 s por defecto y esto daría otro 503.
        Thread.sleep(1500);
        model.answer(request -> "vuelvo");
        ask("sexta").statusCode(200).body("answer", equalTo("vuelvo"));
    }

    @Test
    void aMissingModelDoesNotOpenTheCircuit() {
        for (int i = 0; i < 5; i++) {
            model.fail(() -> new ModelNotFoundException("model \"qwen3:8b\" not found"));
            ask("pregunta " + i).statusCode(503).body("type", equalTo("/problems/assistant-unavailable"));
        }

        // skipOn: las cinco llegaron al modelo, ninguna se cortó en el circuito.
        assertEquals(5, model.requests().size());
    }

    @Test
    void aSecondQuestionWhileTheModelThinksIsBusy() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.answerWhenReleased(started, release, "primera");

        CompletableFuture<String> first = CompletableFuture.supplyAsync(
                () -> ask("primera").statusCode(200).extract().path("answer"));
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS), "El modelo no ha recibido la primera pregunta");

            // max-concurrent = 1: la segunda no espera, se rechaza al momento. Si la clave de
            // application.yml no se aplicase, el bulkhead sería de 10 y llegaría al modelo.
            ask("segunda").statusCode(503)
                    .header("Retry-After", "10")
                    .body("type", equalTo("/problems/assistant-busy"));
        } finally {
            release.countDown();
        }

        assertEquals("primera", first.get(30, TimeUnit.SECONDS));
        assertEquals(1, model.requests().size());
    }

    @Test
    void aBusyModelDoesNotOpenTheCircuit() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.answerWhenReleased(started, release, "primera").answer(request -> "después");

        CompletableFuture<String> first = CompletableFuture.supplyAsync(
                () -> ask("primera").statusCode(200).extract().path("answer"));
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS), "El modelo no ha recibido la primera pregunta");

            // Más rechazos que la ventana del circuito: si contasen como fallos, lo abrirían.
            for (int i = 0; i < 5; i++) {
                ask("ocupado " + i).statusCode(503).body("type", equalTo("/problems/assistant-busy"));
            }
        } finally {
            release.countDown();
        }
        assertEquals("primera", first.get(30, TimeUnit.SECONDS));

        // Estar ocupado no es estar caído: la siguiente llega al modelo.
        ask("después").statusCode(200).body("answer", equalTo("después"));
        assertEquals(2, model.requests().size());
    }

    @Test
    void resetAllClosesTheCircuitBetweenTests() {
        for (int i = 0; i < 4; i++) {
            model.fail(() -> new ProcessingException(new ConnectException("Connection refused")));
            ask("pregunta " + i).statusCode(503);
        }
        ask("abierto").statusCode(503).body("type", equalTo("/problems/assistant-paused"));

        // Lo que hace el @BeforeEach de cada test que pregunta: sin él, el siguiente heredaría el circuito
        // abierto. El circuito de chat no tiene nombre (ver MasterAssistant), así que solo vale resetAll().
        breakers.resetAll();
        model.answer(request -> "cerrado");
        ask("cerrado").statusCode(200).body("answer", equalTo("cerrado"));
    }

    @Test
    void theRetriesReachOpenTelemetry() {
        telemetry.reset();
        model.fail(() -> new RateLimitException("too many requests")).answer(request -> "ya");

        ask("hola").statusCode(200);

        List<MetricData> metrics = telemetry.metrics(all -> all.stream()
                .anyMatch(m -> m.getName().equals("ft.retry.retries.total")));
        assertTrue(metrics.stream()
                .filter(m -> m.getName().equals("ft.retry.retries.total"))
                .flatMap(m -> m.getData().getPoints().stream())
                .anyMatch(p -> CHAT.equals(p.getAttributes().get(AttributeKey.stringKey("method")))));
    }

    private static ValidatableResponse ask(String question) {
        return given().contentType(ContentType.JSON).body(Map.of("question", question))
                .post("/api/assistant")
                .then();
    }
}
