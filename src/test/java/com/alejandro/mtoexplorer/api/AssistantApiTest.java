package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El asistente de punta a punta con {@link ScriptedChatModel} en lugar de Ollama: la petición HTTP,
 * la memoria, la ejecución de las herramientas contra la base de datos y los errores.
 */
@QuarkusTest
@TestSecurity(user = "bob", roles = Roles.USER)
@WithTestResource(MasterFixturesResource.class)
class AssistantApiTest {

    @Inject
    ScriptedChatModel model;

    @Inject
    CircuitBreakerMaintenance breakers;

    @BeforeEach
    void reset() {
        model.reset();
        breakers.resetAll();
    }

    @Test
    void theModelCallsAToolAndAnswersWithItsResult() throws Exception {
        // El modelo pide la herramienta y después contesta con lo que le ha devuelto, tal cual.
        model.callTool("quality", "{\"ep\": \"ep1\"}").answer(ScriptedChatModel::lastMessageText);

        String answer = given().contentType(ContentType.JSON).body(Map.of("question", "¿Cuánto queda por revisar en EP1?"))
                .post("/api/assistant")
                .then().statusCode(200)
                .body("conversation", notNullValue())
                .extract().path("answer");

        // Lo que recibió el modelo: el record EpQuality en JSON, sacado de la base de datos.
        JsonNode quality = new ObjectMapper().readTree(answer);
        assertEquals("EP1", quality.get("ep").asText());
        assertEquals(1, quality.get("profilesToReview").asInt());

        ChatRequest first = model.requests().getFirst();
        assertTrue(first.messages().getFirst() instanceof SystemMessage);
        // Exactamente estas siete: las herramientas del equipo de agentes (fase 9) no son para él.
        assertEquals(List.of("disconnectors", "executionPackages", "profile", "profiles", "quality",
                        "sectionInsulators", "tracks"),
                first.toolSpecifications().stream().map(ToolSpecification::name).sorted().toList());
    }

    @Test
    void aToolThatFailsTellsTheModelWhy() {
        model.callTool("profile", "{\"ep\": \"EP1\", \"track\": \"TRACK 9\", \"order\": 1}")
                .answer(ScriptedChatModel::lastMessageText);

        given().contentType(ContentType.JSON).body(Map.of("question", "Dame el perfil 1 de la TRACK 9"))
                .post("/api/assistant")
                .then().statusCode(200)
                .body("answer", containsString("No existe el perfil EP1 / TRACK 9 / 1"));
    }

    @Test
    void aConversationRemembersUntilItIsForgotten() {
        model.answer(request -> "uno").answer(request -> "dos").answer(request -> "tres");

        String conversation = given().contentType(ContentType.JSON).body(Map.of("question", "primera"))
                .post("/api/assistant")
                .then().statusCode(200).extract().path("conversation");

        given().contentType(ContentType.JSON).body(Map.of("conversation", conversation, "question", "segunda"))
                .post("/api/assistant")
                .then().statusCode(200).body("conversation", equalTo(conversation)).body("answer", equalTo("dos"));
        assertEquals(List.of("primera", "segunda"), userQuestions(model.requests().get(1)));

        given().delete("/api/assistant/" + conversation).then().statusCode(204);
        given().contentType(ContentType.JSON).body(Map.of("conversation", conversation, "question", "tercera"))
                .post("/api/assistant")
                .then().statusCode(200);
        assertEquals(List.of("tercera"), userQuestions(model.requests().get(2)));
    }

    @Test
    void aBlankQuestionIsRejected() {
        given().contentType(ContentType.JSON).body(Map.of("question", " "))
                .post("/api/assistant")
                .then().statusCode(400)
                .body("type", equalTo("/problems/validation"));
    }

    @Test
    void aModelThatIsNotDownloadedIsA503() {
        model.then(request -> {
            throw new ModelNotFoundException("model \"qwen3:8b\" not found, try pulling it first");
        });

        given().contentType(ContentType.JSON).body(Map.of("question", "hola"))
                .post("/api/assistant")
                .then().statusCode(503)
                .body("type", equalTo("/problems/assistant-unavailable"))
                .body("detail", containsString("not found"))
                .body("detail", containsString("ollama pull"));
    }

    @Test
    void ollamaStoppedIsA503() {
        model.then(request -> {
            throw new ProcessingException(new ConnectException("Connection refused"));
        });

        given().contentType(ContentType.JSON).body(Map.of("question", "hola"))
                .post("/api/assistant")
                .then().statusCode(503)
                .body("detail", containsString("Connection refused"));
    }

    private static List<String> userQuestions(ChatRequest request) {
        return request.messages().stream()
                .filter(UserMessage.class::isInstance)
                .map(m -> ((UserMessage) m).singleText())
                .toList();
    }
}
