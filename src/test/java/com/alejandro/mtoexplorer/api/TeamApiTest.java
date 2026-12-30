package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.observability.InMemoryTelemetry;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import io.opentelemetry.sdk.trace.data.SpanData;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El equipo por HTTP: qué se ve de él, y qué recibe el cliente cuando el modelo no puede. */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
@TestSecurity(user = "alice", roles = Roles.USER)
class TeamApiTest {

    private static final String PLAN = """
            {"offTopic": false, "tasks": [{"specialist": "SECTIONING", "task": "x", "usesPrevious": false}]}""";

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

    /** El plan, una consulta de verdad (en EP1 hay 2 seccionadores) y la respuesta. */
    private void theTeamAnswers(String text) {
        model.answer(request -> PLAN).callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}")
                .answer(request -> text);
    }

    private static ValidatableResponse ask(String conversation, String question) {
        Map<String, String> body = new HashMap<>(Map.of("question", question));
        body.put("conversation", conversation);
        return given().contentType(ContentType.JSON).body(body).post("/api/team").then();
    }

    @Test
    void anAnswerSaysWhatWasUnderstoodAndWhoWasAsked() {
        theTeamAnswers("Hay 2");

        ask(null, "¿Cuántos seccionadores hay?").statusCode(200)
                .body("conversation", notNullValue())
                .body("question", equalTo("¿Cuántos seccionadores hay?"))
                .body("answer", equalTo("Hay 2"))
                .body("warning", nullValue())
                .body("consulted.size()", equalTo(1))
                .body("consulted[0].specialist", equalTo("SECTIONING"))
                .body("consulted[0].task", equalTo("¿Cuántos seccionadores hay?"))
                // Lo que devolvieron las herramientas se queda dentro.
                .body(not(containsString("valuesNotShown")));
    }

    @Test
    void aConversationGoesOnUntilItIsDeleted() {
        theTeamAnswers("Hay 2");
        String conversation = ask(null, "¿Cuántos seccionadores hay en total?").extract().path("conversation");
        model.answer(request -> "{\"dependsOnPrevious\": true, \"question\": \"¿Cuántos aisladores hay?\"}");
        theTeamAnswers("Hay 2");

        ask(conversation, "¿y aisladores?").statusCode(200)
                .body("conversation", equalTo(conversation)).body("question", equalTo("¿Cuántos aisladores hay?"));

        given().delete("/api/team/" + conversation).then().statusCode(204);
        theTeamAnswers("Hay 2");
        ask(conversation, "¿y aisladores?").statusCode(200).body("question", equalTo("¿y aisladores?"));
    }

    @Test
    void anEmptyQuestionIsNotValid() {
        ask(null, " ").statusCode(400).body("type", equalTo("/problems/validation"));
    }

    /** No es que falle nada: es la pregunta, y quien la ha hecho puede escribirla mejor. */
    @Test
    void aQuestionNobodyUnderstandsIsNotAServerError() {
        for (int i = 0; i < 6; i++) {
            model.answer(request -> "SECRETO");
        }

        ask(null, "x").statusCode(422)
                .contentType("application/problem+json")
                .body("type", equalTo("/problems/question-not-understood"))
                .body("detail", containsString("de otra forma"))
                .body("detail", not(containsString("SECRETO")));
    }

    @Test
    void aMissingModelSaysHowToGetIt() {
        model.fail(() -> new ModelNotFoundException("model \"qwen3:8b\" not found"));

        ask(null, "hola").statusCode(503).body("type", equalTo("/problems/assistant-unavailable"))
                .body("detail", containsString("ollama pull"));
        assertEquals(1, model.requests().size());
    }

    /**
     * Cuenta preguntas, no llamadas. En la ventana de cuatro hay una que ha salido bien, aunque con dos reintentos, y
     * tres que no: el 75 %. Si contase los reintentos, se abriría antes.
     */
    @Test
    void theCircuitOpensWhenThreeOfFourQuestionsFailAndClosesAgain() throws InterruptedException {
        model.fail(() -> new RateLimitException("a")).fail(() -> new RateLimitException("b"));
        theTeamAnswers("Hay 2");
        ask(null, "¿Cuántos hay?").statusCode(200);
        for (int i = 0; i < 3; i++) {
            model.fail(() -> new ProcessingException(new ConnectException("Connection refused")));
            ask(null, "pregunta " + i).statusCode(503).body("type", equalTo("/problems/assistant-unavailable"));
        }
        int before = model.requests().size();

        ask(null, "otra").statusCode(503).header("Retry-After", "1")
                .body("type", equalTo("/problems/assistant-paused"));
        assertEquals(before, model.requests().size());

        // El delay de %test es 1 s. Si la clave de application.yml no se aplicase, serían 5.
        Thread.sleep(1500);
        theTeamAnswers("Hay 2");
        ask(null, "¿Cuántos hay?").statusCode(200);
    }

    /** Por separado: lo que está en {@code skipOn} cuenta como un acierto, y mezclados se taparían uno a otro. */
    @Test
    void whatIsNotTheModelsFaultDoesNotOpenTheCircuit() {
        for (int i = 0; i < 5; i++) {
            model.fail(() -> new ModelNotFoundException("model not found"));
            ask(null, "pregunta " + i).statusCode(503).body("type", equalTo("/problems/assistant-unavailable"));
        }
        breakers.resetAll();
        for (int i = 0; i < 5; i++) {
            model.reset().answer(request -> "?").answer(request -> "?").answer(request -> "?");
            ask(null, "pregunta " + i).statusCode(422);
        }
    }

    /** Un equipo son muchas llamadas al modelo: el límite se pone a la entrada, una vez por pregunta. */
    @Test
    void aSecondQuestionWhileTheTeamWorksIsBusy() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.answerWhenReleased(started, release, PLAN).answer(request -> "primera");
        CompletableFuture<String> first = CompletableFuture.supplyAsync(
                () -> ask(null, "primera").statusCode(200).extract().path("answer"));
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS), "El modelo no ha recibido la primera pregunta");
            // Más que la ventana del circuito: estar ocupado no lo abre.
            for (int i = 0; i < 5; i++) {
                ask(null, "segunda").statusCode(503).header("Retry-After", "10")
                        .body("type", equalTo("/problems/assistant-busy"));
            }
        } finally {
            release.countDown();
        }
        assertEquals("primera", first.get(30, TimeUnit.SECONDS));
        theTeamAnswers("Hay 2");
        ask(null, "¿Cuántos hay?").statusCode(200);
    }

    /** Fase 6: las trazas dicen quién ha trabajado, no de qué se ha hablado. */
    @Test
    void theTraceShowsWhoWorkedAndNotWhatWasSaid() {
        telemetry.reset();
        theTeamAnswers("Hay 2, RESPUESTA");

        ask(null, "PREGUNTA").statusCode(200);

        List<SpanData> spans = telemetry.spans(all -> all.stream().anyMatch(s -> s.getName().equals("POST /api/team")));
        List<String> names = spans.stream().map(SpanData::getName).toList();
        assertTrue(names.stream().anyMatch(name -> name.contains("Coordinator.plan")), names::toString);
        assertTrue(names.stream().anyMatch(name -> name.contains("SectioningSpecialist.investigate")), names::toString);
        String request = spans.stream().filter(s -> s.getName().equals("POST /api/team")).findFirst().orElseThrow()
                .getTraceId();
        for (SpanData span : spans) {
            assertEquals(request, span.getTraceId(), () -> span.getName() + " va en otra traza");
            String content = span.getAttributes() + " " + span.getEvents();
            for (String said : List.of("PREGUNTA", "RESPUESTA", "valuesNotShown", "Eres el")) {
                assertFalse(content.contains(said), () -> span.getName() + " lleva " + said + ": " + content);
            }
        }
    }
}
