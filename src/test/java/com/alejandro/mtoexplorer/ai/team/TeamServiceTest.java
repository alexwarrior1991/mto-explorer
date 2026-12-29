package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import dev.langchain4j.agentic.agent.AgentInvocationException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.guardrail.OutputGuardrailException;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.output.JsonSchemas;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El reparto: a quién llega la pregunta, qué parte ve cada uno y qué pasa si el plan no vale. */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class TeamServiceTest {

    @Inject
    TeamService team;

    @Inject
    ScriptedChatModel model;

    @BeforeEach
    void reset() {
        model.reset();
    }

    private static String assignment(Specialist specialist, String task) {
        return "{\"specialist\": \"%s\", \"task\": \"%s\"}".formatted(specialist, task);
    }

    private static String plan(String... assignments) {
        return "{\"offTopic\": %s, \"assignments\": [%s]}".formatted(assignments.length == 0, String.join(", ", assignments));
    }

    @Test
    void onlyTheSpecialistInThePlanWorks() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "¿Cuántos seccionadores hay en EP1?")))
                .callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}")
                .answer(request -> "Hay 2");

        List<Finding> findings = team.ask("¿Cuántos seccionadores hay en EP1?");

        assertEquals(List.of(new Finding(Specialist.SECTIONING, "¿Cuántos seccionadores hay en EP1?", "Hay 2")),
                findings);
        // El coordinador no tiene herramientas: no puede contestar él.
        assertTrue(model.requests().getFirst().toolSpecifications().isEmpty());
        assertEquals(3, model.requests().size());
    }

    /** Con la pregunta entera, el de perfiles contestaba por los seccionadores: "no hay". Había nueve. */
    @Test
    void eachSpecialistSeesOnlyItsPart() {
        model.answer(request -> plan(
                        assignment(Specialist.SECTIONING, "¿Cuántos seccionadores hay en TRACK 2 de EP1?"),
                        assignment(Specialist.PROFILES, "¿Cuántos perfiles tiene TRACK 2 de EP1?")))
                .answer(request -> "201").answer(request -> "9");

        List<Finding> findings = team.ask("¿Cuántos perfiles tiene TRACK 2 de EP1 y cuántos seccionadores?");

        // En el orden de Specialist, no en el del plan.
        assertEquals(List.of(Specialist.PROFILES, Specialist.SECTIONING), findings.stream().map(Finding::specialist).toList());
        assertEquals(List.of("201", "9"), findings.stream().map(Finding::text).toList());
        ChatRequest profiles = model.requests().get(1);
        assertEquals("¿Cuántos perfiles tiene TRACK 2 de EP1?", ScriptedChatModel.lastMessageText(profiles));
        ChatRequest sectioning = model.requests().get(2);
        assertEquals("¿Cuántos seccionadores hay en TRACK 2 de EP1?", ScriptedChatModel.lastMessageText(sectioning));
        assertFalse(sectioning.messages().toString().contains("201"));
    }

    /** En un solo {@code @ConditionalAgent}, los tres irían a la vez y en hilos ajenos a Quarkus. */
    @Test
    void theyWorkOneAfterAnotherOnTheCallingThread() {
        Set<Thread> threads = ConcurrentHashMap.newKeySet();
        Function<String, Function<ChatRequest, String>> answer = text -> request -> {
            threads.add(Thread.currentThread());
            return text;
        };
        model.answer(answer.apply(plan(assignment(Specialist.PROFILES, "a"), assignment(Specialist.SECTIONING, "b"),
                        assignment(Specialist.CATALOG, "c"))))
                .answer(answer.apply("1")).answer(answer.apply("2")).answer(answer.apply("3"));

        assertEquals(List.of("1", "2", "3"), team.ask("todo").stream().map(Finding::text).toList());
        assertEquals(Set.of(Thread.currentThread()), threads);
    }

    @Test
    void twoTasksForTheSameSpecialistAreOne() {
        model.answer(request -> plan(assignment(Specialist.CATALOG, "Qué es MP"), assignment(Specialist.CATALOG, "Qué es S/A")))
                .answer(ScriptedChatModel::lastMessageText);

        assertEquals("Qué es MP\nQué es S/A", team.ask("¿Qué son MP y S/A?").getFirst().text());
        assertEquals(2, model.requests().size());
    }

    @Test
    void aQuestionAboutSomethingElseBothersNobody() {
        model.answer(request -> plan());

        assertTrue(team.ask("¿Qué tiempo hace?").isEmpty());
        assertEquals(1, model.requests().size());
    }

    /** Con algo opcional en el esquema, el modelo real contestó {@code {}} a una pregunta buena. Y el orden importa. */
    @Test
    void theSchemaLeavesNothingOptional() {
        JsonObjectSchema plan = (JsonObjectSchema) JsonSchemas.jsonSchemaFrom(Plan.class).orElseThrow().rootElement();
        assertEquals(List.of("offTopic", "assignments"), plan.required());
        assertEquals(List.of("offTopic", "assignments"), List.copyOf(plan.properties().keySet()));
        JsonObjectSchema assignment = (JsonObjectSchema) ((JsonArraySchema) plan.properties().get("assignments")).items();
        assertEquals(List.of("specialist", "task"), assignment.required());
    }

    // --- El plan no vale --------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"Hay SECRETO postes", "", "{}", "{\"offTopic\": false, \"assignments\": []}", "{\"assignments\": [{\"specialist\": \"POSTES\", \"task\": \"x\"}]}",
            "{\"assignments\": [{\"specialist\": \"CATALOG\", \"task\": \" \"}]}", "{\"assignments\": [{\"task\": \"x\"}]}"})
    void aBadPlanIsAskedAgain(String bad) {
        model.answer(request -> bad)
                .answer(request -> plan(assignment(Specialist.CATALOG, "Qué es MP")))
                .answer(request -> "Punto fijo");

        assertEquals("Punto fijo", team.ask("¿Qué es MP?").getFirst().text());
        // Al repetir, el modelo sigue teniendo la pregunta.
        assertTrue(model.requests().get(1).messages().toString().contains("¿Qué es MP?"));
    }

    /** Añadir o quitar un paquete cambia la respuesta sin que se note. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "¿Qué cimentaciones hay?        | ¿Qué cimentaciones hay en EP6?       | false",
            "¿Qué cimentaciones hay en EP6? | ¿Qué cimentaciones hay?              | false",
            "Compara EP6 con EP7            | ¿Cuántos perfiles hay en EP6?        | false",
            "¿Cuántas vías tiene EP11A?     | ¿Cuántas vías tiene EP11B?           | false",
            "¿Cuántas vías tiene ep 11a?    | ¿Cuántas vías tiene EP11A?           | true",
            "Vías de los EP 4, 5 y 6        | ¿Cuántas vías tienen EP4, EP5 y EP6? | true"})
    void thePackagesOfTheTasksAreTheOnesInTheQuestion(String question, String task, boolean valid) {
        model.answer(request -> plan(assignment(Specialist.PROFILES, task)))
                .answer(request -> valid ? "de los especialistas" : plan(assignment(Specialist.PROFILES, question)))
                .answer(request -> "de los especialistas");

        assertEquals(valid ? task : question, team.ask(question).getFirst().task());
    }

    /** Lo que ha escrito el modelo no sale en ninguna excepción: acabaría en el log y en la traza. */
    @Test
    void aPlanThatIsNeverValidFailsWithoutQuotingIt() {
        for (int i = 0; i < 5; i++) {
            model.answer(request -> "Hay SECRETO postes");
        }

        AgentInvocationException error = assertThrows(AgentInvocationException.class, () -> team.ask("x"));

        Throwable root = error;
        while (root.getCause() != null) {
            assertFalse(String.valueOf(root.getMessage()).contains("SECRETO"));
            root = root.getCause();
        }
        assertFalse(String.valueOf(root.getMessage()).contains("SECRETO"));
        assertEquals(OutputGuardrailException.class, root.getClass());
        assertEquals(2, model.requests().size());
    }

    /** El tiempo comprueba la clave de application.yml, como en {@link SpecialistsTest}. */
    @Test
    void aSaturatedModelIsRetried() {
        model.fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos")).answer(request -> plan());

        assertTrue(assertTimeout(Duration.ofMillis(900), () -> team.ask("hola")).isEmpty());
        assertEquals(3, model.requests().size());
    }

    // --- Dos preguntas a la vez ---------------------------------------------------------------------

    @Test
    void twoQuestionsAtOnceDoNotMix() throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        for (int i = 0; i < 4; i++) {
            model.answer(request -> {
                await(together);
                String all = request.messages().toString();
                String ep = all.contains("PREGUNTA-A") ? "PREGUNTA-A" : "PREGUNTA-B";
                return all.contains("Eres el coordinador") ? plan(assignment(Specialist.PROFILES, ep)) : "de " + ep;
            });
        }
        try (ExecutorService users = Executors.newFixedThreadPool(2)) {
            Future<List<Finding>> a = users.submit(() -> team.ask("PREGUNTA-A"));
            Future<List<Finding>> b = users.submit(() -> team.ask("PREGUNTA-B"));

            assertEquals(List.of(new Finding(Specialist.PROFILES, "PREGUNTA-A", "de PREGUNTA-A")), a.get());
            assertEquals(List.of(new Finding(Specialist.PROFILES, "PREGUNTA-B", "de PREGUNTA-B")), b.get());
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("La otra pregunta no ha llegado", e);
        }
    }
}
