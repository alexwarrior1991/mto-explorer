package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.grpc.v1.GetExecutionPackageRequest;
import com.alejandro.mtoexplorer.grpc.v1.Infrastructure;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.quarkus.grpc.GrpcClient;
import io.quarkus.grpc.GrpcClientUtils;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.oidc.server.OidcWiremockTestResource;
import io.restassured.http.ContentType;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Con tokens de verdad (fase 8): {@link OidcWiremockTestResource} levanta un servidor OIDC falso
 * (WireMock) que firma tokens, y el perfil vuelve a encender la validación que {@code %test} apaga.
 * Prueba lo que {@code @TestSecurity} se salta: la firma, el 401 de un token inventado, el token en
 * los metadatos de gRPC, y dos usuarios en el mismo test.
 *
 * <p>El perfil reinicia Quarkus para esta clase, como {@code AssistantWithClaudeTest}: con una basta.
 */
@QuarkusTest
@TestProfile(RealTokensTest.RealOidc.class)
@WithTestResource(MasterFixturesResource.class)
@WithTestResource(OidcWiremockTestResource.class)
class RealTokensTest {

    /** {@code keycloak.url} lo publica {@link OidcWiremockTestResource} al arrancar. */
    public static class RealOidc implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.oidc.tenant-enabled", "true",
                    "quarkus.oidc.auth-server-url", "${keycloak.url}/realms/quarkus/");
        }
    }

    private static final String ALICE = OidcWiremockTestResource.getAccessToken("alice", Set.of(Roles.ADMIN, Roles.USER));
    private static final String BOB = OidcWiremockTestResource.getAccessToken("bob", Set.of(Roles.USER));

    @Inject
    ScriptedChatModel model;

    @Inject
    CircuitBreakerMaintenance breakers;

    @GrpcClient("infrastructure")
    Infrastructure grpc;

    @BeforeEach
    void reset() {
        model.reset();
        breakers.resetAll();
    }

    @Test
    void theRolesComeFromTheToken() {
        given().auth().oauth2(BOB).get("/api/eps").then().statusCode(200);
        given().auth().oauth2(BOB).post("/api/loads?force=false").then().statusCode(403);
        given().auth().oauth2(ALICE).post("/api/loads?force=false").then().statusCode(200);
    }

    /** El {@code detail} no dice por qué no vale; {@code WWW-Authenticate} dice qué esquema se espera. */
    @Test
    void aMadeUpTokenIsA401ThatDoesNotSayWhy() {
        given().auth().oauth2("abc.def.ghi").get("/api/eps")
                .then().statusCode(401)
                .contentType("application/problem+json")
                .header("WWW-Authenticate", containsString("Bearer"))
                .body("type", equalTo("/problems/unauthenticated"))
                .body("detail", equalTo("El token no es válido o ha caducado"));
    }

    /** Quarkus mira el token antes que la ruta: uno malo falla también donde no hace falta ninguno. */
    @Test
    void aMadeUpTokenFailsEvenWhereNoneIsNeeded() {
        given().get("/q/health/ready").then().statusCode(200);
        given().auth().oauth2("abc.def.ghi").get("/q/health/ready").then().statusCode(401);
    }

    @Test
    void grpcReadsTheTokenFromTheMetadata() {
        assertEquals("Paquete uno", executionPackageName(BOB));
    }

    /** No pasa por GrpcExceptionMapper: Quarkus responde un 401 de HTTP y el cliente lo traduce. */
    @Test
    void aMadeUpTokenIsUnauthenticatedInGrpc() {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class,
                () -> executionPackageName("abc.def.ghi"));

        assertEquals(Status.Code.UNAUTHENTICATED, e.getStatus().getCode());
    }

    /**
     * Bob sigue la conversación de alice con su id: el modelo recibe una conversación nueva, sin la
     * pregunta de alice. Y el {@code DELETE} de bob no borra la de alice.
     */
    @Test
    void aConversationBelongsToWhoeverStartedIt() {
        model.answer(request -> "vale").answer(request -> "vale").answer(request -> "vale");

        String conversation = ask(ALICE, null, "secreto de alice");
        ask(BOB, conversation, "¿qué dijo alice?");
        given().auth().oauth2(BOB).delete("/api/assistant/" + conversation).then().statusCode(204);
        ask(ALICE, conversation, "¿te acuerdas?");

        List<ChatRequest> requests = model.requests();
        assertEquals(List.of("¿qué dijo alice?"), userQuestions(requests.get(1)));
        assertEquals(List.of("secreto de alice", "¿te acuerdas?"), userQuestions(requests.get(2)));
    }

    /** Lo mismo con el equipo, que tiene su propia memoria ({@code Conversations}). */
    @Test
    void aConversationWithTheTeamBelongsToWhoeverStartedIt() {
        theTeamAnswers();
        String conversation = askTeam(ALICE, null, "secreto de alice");

        // Para el equipo, bob empieza una nueva: al modelo no le llega nada de la de alice.
        model.reset();
        theTeamAnswers();
        askTeam(BOB, conversation, "¿y ahora?");
        assertFalse(model.requests().toString().contains("secreto de alice"));

        // Ni bob puede borrarla: la siguiente de alice todavía se apoya en la suya.
        given().auth().oauth2(BOB).delete("/api/team/" + conversation).then().statusCode(204);
        model.reset().answer(request -> "{\"dependsOnPrevious\": true, \"question\": \"¿Qué perfiles hay ahora?\"}");
        theTeamAnswers();
        askTeam(ALICE, conversation, "¿y ahora?");
        assertTrue(model.requests().getFirst().toString().contains("secreto de alice"));
    }

    private void theTeamAnswers() {
        model.answer(request -> """
                {"offTopic": false, "tasks": [{"specialist": "PROFILES", "task": "x", "usesPrevious": false}]}""")
                .answer(request -> "vale");
    }

    private String executionPackageName(String token) {
        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        return GrpcClientUtils.attachHeaders(grpc, headers)
                .getExecutionPackage(GetExecutionPackageRequest.newBuilder().setCode("EP1").build())
                .await().atMost(Duration.ofSeconds(10))
                .getName();
    }

    private static String ask(String token, String conversation, String question) {
        return post("/api/assistant", token, conversation, question);
    }

    private static String askTeam(String token, String conversation, String question) {
        return post("/api/team", token, conversation, question);
    }

    private static String post(String path, String token, String conversation, String question) {
        Map<String, String> body = conversation == null
                ? Map.of("question", question)
                : Map.of("conversation", conversation, "question", question);
        return given().auth().oauth2(token).contentType(ContentType.JSON).body(body)
                .post(path)
                .then().statusCode(200)
                .extract().path("conversation");
    }

    private static List<String> userQuestions(ChatRequest request) {
        return request.messages().stream()
                .filter(UserMessage.class::isInstance)
                .map(m -> ((UserMessage) m).singleText())
                .toList();
    }
}
