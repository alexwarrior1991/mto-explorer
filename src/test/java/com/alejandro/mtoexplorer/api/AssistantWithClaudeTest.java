package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import dev.langchain4j.exception.AuthenticationException;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

/**
 * La aplicación con Claude como proveedor ({@code mto.ai.provider=anthropic}): arranca con la
 * extensión de Anthropic elegida y el 503 habla de la clave, no de Ollama. El modelo sigue siendo
 * {@link ScriptedChatModel}: ningún test llama a la API de Anthropic.
 *
 * <p>{@code @TestProfile} reinicia Quarkus, y hace falta: el proveedor es una propiedad de build.
 */
@QuarkusTest
@TestSecurity(user = "bob", roles = Roles.USER)
@TestProfile(AssistantWithClaudeTest.Claude.class)
class AssistantWithClaudeTest {

    public static class Claude implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("mto.ai.provider", "anthropic");
        }
    }

    @Inject
    ScriptedChatModel model;

    @Test
    void aBadKeyIsA503ThatTalksAboutTheKey() {
        model.reset().then(request -> {
            throw new AuthenticationException("invalid x-api-key");
        });

        given().contentType(ContentType.JSON).body(Map.of("question", "hola"))
                .post("/api/assistant")
                .then().statusCode(503)
                .body("type", equalTo("/problems/assistant-unavailable"))
                .body("detail", containsString("(anthropic, modelo claude-haiku-5-5): invalid x-api-key"))
                .body("detail", containsString("ANTHROPIC_API_KEY"))
                .body("detail", not(containsString("ollama pull")));
    }
}
