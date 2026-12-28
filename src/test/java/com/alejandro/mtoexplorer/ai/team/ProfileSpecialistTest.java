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
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El primer agente, solo: qué ve, qué hace cuando el modelo se equivoca y qué se reintenta. */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class ProfileSpecialistTest {

    @Inject
    ProfileSpecialist specialist;

    @Inject
    ScriptedChatModel model;

    @BeforeEach
    void reset() {
        model.reset();
    }

    @Test
    void itOnlySeesItsOwnToolsAndItsTask() {
        // Las llaves de una pregunta no son una plantilla: llegan tal cual.
        String task = "¿Cuántos postes hay en EP1? {ep} {{ep}}";
        model.answer(request -> "5");

        assertEquals("5", specialist.investigate(task));

        ChatRequest request = model.requests().getFirst();
        assertEquals(List.of("cantileversByMeasure", "cantileversWith", "countCantilevers", "countProfiles",
                        "executionPackages", "profile", "profiles", "profilesByMeasure", "profilesWith", "quality",
                        "tracks"),
                request.toolSpecifications().stream().map(ToolSpecification::name).sorted().toList());
        assertEquals(2, request.messages().size());
        assertInstanceOf(SystemMessage.class, request.messages().getFirst());
        assertEquals(task, ScriptedChatModel.lastMessageText(request));
    }

    @Test
    void itAnswersWithWhatTheDatabaseCounted() throws Exception {
        model.callTool("countProfiles", "{\"by\": \"POLE_TYPE\", \"ep\": \"ep1\"}")
                .answer(ScriptedChatModel::lastMessageText);

        JsonNode count = new ObjectMapper().readTree(specialist.investigate("Postes de EP1 por tipo"));

        assertEquals(5, count.get("total").asInt());
        assertEquals("HEB-200", count.at("/values/0/value").asText());
        assertEquals(4, count.at("/values/0/count").asInt());
    }

    /** Sin memoria: la segunda pregunta no arrastra la primera, que puede ser de otro usuario. */
    @Test
    void itRemembersNothingBetweenTasks() {
        model.callTool("executionPackages", "{}").answer(request -> "uno").answer(request -> "dos");

        specialist.investigate("primera");
        specialist.investigate("segunda");

        ChatRequest second = model.requests().getLast();
        assertEquals(2, second.messages().size());
        assertFalse(second.messages().toString().contains("primera"));
    }

    // --- El modelo se equivoca: recibe por qué y puede corregirse ---------------------------------

    /** Un campo que no está en el enum, en minúsculas, o un opcional vacío: ni se ejecuta. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"by\": \"poste\"}", "{\"by\": \"pole_type\"}", "{\"by\": \"EP\", \"where\": \"\"}"})
    void wrongArgumentsCanBeCorrected(String arguments) {
        model.callTool("countProfiles", arguments)
                .callTool("countProfiles", "{\"by\": \"POLE_TYPE\"}")
                .answer(ScriptedChatModel::lastMessageText);

        String answer = specialist.investigate("Postes por tipo");

        String complaint = ScriptedChatModel.lastMessageText(model.requests().get(1));
        assertTrue(complaint.startsWith("Los argumentos de countProfiles no valen: " + arguments), complaint);
        assertTrue(answer.contains("HEB-200"), answer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"countProfiles", "countCantilevers", "profilesWith", "cantileversWith",
            "profilesByMeasure", "cantileversByMeasure"})
    void aMissingRequiredArgumentIsSaid(String tool) {
        model.callTool(tool, "{\"ep\": \"EP1\"}").answer(ScriptedChatModel::lastMessageText);

        String answer = specialist.investigate("x");

        assertTrue(answer.startsWith("Falta el parámetro obligatorio "), answer);
    }

    @Test
    void anInventedToolIsNotTheEnd() {
        model.callTool("countPoles", "{\"ep\": \"EP1\"}").answer(ScriptedChatModel::lastMessageText);

        String answer = specialist.investigate("Postes de EP1");

        assertTrue(answer.startsWith("No existe la herramienta countPoles."), answer);
    }

    @Test
    void whatDoesNotExistIsSaid() {
        model.callTool("countProfiles", "{\"by\": \"POLE_TYPE\", \"ep\": \"EP99\"}")
                .answer(ScriptedChatModel::lastMessageText);

        assertEquals("No existe el paquete EP99", specialist.investigate("Postes de EP99"));
    }

    // --- El modelo falla --------------------------------------------------------------------------

    /**
     * El tiempo comprueba la clave de application.yml: con la clase equivocada, el {@code delay: 0} de
     * {@code %test} no se aplicaría, y dos reintentos esperarían de 1 a 3 s. Nadie avisa de otro modo.
     */
    @Test
    void aSaturatedModelIsRetried() {
        model.fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos"))
                .answer(request -> "ya");

        assertEquals("ya", assertTimeout(Duration.ofMillis(900), () -> specialist.investigate("hola")));
        assertEquals(3, model.requests().size());
    }

    /** El fallo llega envuelto: quien llame al equipo tendrá que buscar la causa. */
    @Test
    void aModelThatIsNotDownloadedIsNotRetried() {
        model.fail(() -> new ModelNotFoundException("model \"qwen3:8b\" not found"));

        AgentInvocationException error = assertThrows(AgentInvocationException.class,
                () -> specialist.investigate("hola"));

        assertInstanceOf(ModelNotFoundException.class, error.getCause().getCause());
        assertEquals(1, model.requests().size());
    }
}
