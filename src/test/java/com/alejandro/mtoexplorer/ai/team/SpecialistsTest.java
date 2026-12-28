package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agentic.agent.AgentInvocationException;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cada especialista, solo: qué ve, qué hace cuando el modelo se equivoca y qué se reintenta. Todos tienen que
 * comportarse igual, y cada uno lo declara por su cuenta (memoria, errores, reintentos, configuración): uno
 * nuevo se añade a {@link Who} y pasa por todo.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class SpecialistsTest {

    enum Who {
        PROFILES("countProfiles", "POLE_TYPE", List.of("cantileversByMeasure", "cantileversWith", "countCantilevers",
                "countProfiles", "executionPackages", "profile", "profiles", "profilesByMeasure", "profilesWith",
                "quality", "tracks")),
        SECTIONING("countDisconnectors", "STATION", List.of("countDisconnectors", "countSectionInsulators",
                "executionPackages", "listDisconnectors", "listSectionInsulators", "quality", "tracks"));

        final String countTool;
        final String field;
        final List<String> tools;

        Who(String countTool, String field, List<String> tools) {
            this.countTool = countTool;
            this.field = field;
            this.tools = tools;
        }
    }

    @Inject
    ProfileSpecialist profiles;

    @Inject
    SectioningSpecialist sectioning;

    @Inject
    ScriptedChatModel model;

    @BeforeEach
    void reset() {
        model.reset();
    }

    private String ask(Who who, String task) {
        return switch (who) {
            case PROFILES -> profiles.investigate(task);
            case SECTIONING -> sectioning.investigate(task);
        };
    }

    @ParameterizedTest
    @EnumSource
    void itOnlySeesItsOwnToolsAndItsTask(Who who) {
        // Las llaves de una pregunta no son una plantilla: llegan tal cual.
        String task = "¿Cuántos hay en EP1? {ep} {{ep}}";
        model.answer(request -> "5");

        assertEquals("5", ask(who, task));

        ChatRequest request = model.requests().getFirst();
        assertEquals(who.tools, request.toolSpecifications().stream().map(ToolSpecification::name).sorted().toList());
        assertEquals(2, request.messages().size());
        assertInstanceOf(SystemMessage.class, request.messages().getFirst());
        assertEquals(task, ScriptedChatModel.lastMessageText(request));
    }

    @Test
    void profilesAreCountedByTheDatabase() throws Exception {
        model.callTool("countProfiles", "{\"by\": \"POLE_TYPE\", \"ep\": \"ep1\"}")
                .answer(ScriptedChatModel::lastMessageText);

        JsonNode count = new ObjectMapper().readTree(ask(Who.PROFILES, "Postes de EP1 por tipo"));

        assertEquals(5, count.get("total").asInt());
        assertEquals("HEB-200", count.at("/values/0/value").asText());
        assertEquals(4, count.at("/values/0/count").asInt());
    }

    @Test
    void disconnectorsComeWithTheirPoleType() throws Exception {
        model.callTool("listDisconnectors", "{\"ep\": \"ep1\", \"track\": \"TRACK 1\"}")
                .answer(ScriptedChatModel::lastMessageText);

        JsonNode list = new ObjectMapper().readTree(
                ask(Who.SECTIONING, "Seccionadores de TRACK 1 de EP1 y en qué tipo de poste están"));

        assertEquals(2, list.get("total").asInt());
        assertEquals("HEB-200", list.at("/first/0/pole/poleType").asText());
        assertTrue(list.at("/first/1/pole").isNull());
    }

    /** Sin memoria: la segunda pregunta no arrastra la primera, que puede ser de otro usuario. */
    @ParameterizedTest
    @EnumSource
    void itRemembersNothingBetweenTasks(Who who) {
        model.callTool("executionPackages", "{}").answer(request -> "uno").answer(request -> "dos");

        ask(who, "primera");
        ask(who, "segunda");

        ChatRequest second = model.requests().getLast();
        assertEquals(2, second.messages().size());
        assertFalse(second.messages().toString().contains("primera"));
    }

    // --- El modelo se equivoca: recibe por qué y puede corregirse ---------------------------------

    /** Un campo que no está en el enum, en minúsculas, o un opcional vacío: ni se ejecuta. */
    @ParameterizedTest
    @EnumSource
    void wrongArgumentsCanBeCorrected(Who who) {
        String good = "{\"by\": \"%s\"}".formatted(who.field);
        for (String wrong : List.of("{\"by\": \"poste\"}", good.toLowerCase(Locale.ROOT),
                "{\"by\": \"EP\", \"where\": \"\"}")) {
            model.reset();
            model.callTool(who.countTool, wrong).callTool(who.countTool, good)
                    .answer(ScriptedChatModel::lastMessageText);

            String answer = ask(who, "Cuántos hay de cada");

            String complaint = ScriptedChatModel.lastMessageText(model.requests().get(1));
            assertTrue(complaint.startsWith("Los argumentos de " + who.countTool + " no valen: " + wrong), complaint);
            assertTrue(answer.contains("\"total\""), answer);
        }
    }

    @ParameterizedTest
    @CsvSource({"PROFILES, countProfiles", "PROFILES, countCantilevers", "PROFILES, profilesWith",
            "PROFILES, cantileversWith", "PROFILES, profilesByMeasure", "PROFILES, cantileversByMeasure",
            "SECTIONING, countDisconnectors", "SECTIONING, countSectionInsulators"})
    void aMissingRequiredArgumentIsSaid(Who who, String tool) {
        model.callTool(tool, "{\"ep\": \"EP1\"}").answer(ScriptedChatModel::lastMessageText);

        String answer = ask(who, "x");

        assertTrue(answer.startsWith("Falta el parámetro obligatorio "), answer);
    }

    /** Tampoco una herramienta de otro especialista: para él, no existe. */
    @ParameterizedTest
    @CsvSource({"PROFILES, listDisconnectors", "SECTIONING, countProfiles", "SECTIONING, countPoles"})
    void aToolItDoesNotHaveIsNotTheEnd(Who who, String tool) {
        model.callTool(tool, "{\"ep\": \"EP1\"}").answer(ScriptedChatModel::lastMessageText);

        String answer = ask(who, "x");

        assertTrue(answer.startsWith("No existe la herramienta " + tool + "."), answer);
    }

    @ParameterizedTest
    @EnumSource
    void whatDoesNotExistIsSaid(Who who) {
        model.callTool(who.countTool, "{\"by\": \"EP\", \"ep\": \"EP99\"}").answer(ScriptedChatModel::lastMessageText);

        assertEquals("No existe el paquete EP99", ask(who, "Cuántos hay en EP99"));
    }

    // --- El modelo falla --------------------------------------------------------------------------

    /**
     * El tiempo comprueba la clave de application.yml: con la clase equivocada, el {@code delay: 0} de
     * {@code %test} no se aplicaría, y dos reintentos esperarían de 1 a 3 s. Nadie avisa de otro modo.
     */
    @ParameterizedTest
    @EnumSource
    void aSaturatedModelIsRetried(Who who) {
        model.fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos"))
                .answer(request -> "ya");

        assertEquals("ya", assertTimeout(Duration.ofMillis(900), () -> ask(who, "hola")));
        assertEquals(3, model.requests().size());
    }

    /** El fallo llega envuelto: quien llame al equipo tendrá que buscar la causa. */
    @ParameterizedTest
    @EnumSource
    void aModelThatIsNotDownloadedIsNotRetried(Who who) {
        model.fail(() -> new ModelNotFoundException("model \"qwen3:8b\" not found"));

        AgentInvocationException error = assertThrows(AgentInvocationException.class,
                () -> ask(who, "hola"));

        assertInstanceOf(ModelNotFoundException.class, error.getCause().getCause());
        assertEquals(1, model.requests().size());
    }
}
