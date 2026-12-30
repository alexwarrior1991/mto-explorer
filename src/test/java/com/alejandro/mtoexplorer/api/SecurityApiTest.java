package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.grpc.v1.GetExecutionPackageRequest;
import com.alejandro.mtoexplorer.grpc.v1.Infrastructure;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.quarkus.grpc.GrpcClient;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Quién puede qué (fase 8). La identidad la pone {@code @TestSecurity}: aquí no hay tokens
 * ({@code %test} apaga OIDC). Los de verdad están en {@link RealTokensTest}.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class SecurityApiTest {

    private static final Set<String> HTTP_METHODS = Set.of("get", "post", "put", "delete", "patch");

    @GrpcClient("infrastructure")
    Infrastructure grpc;

    @Test
    void withoutIdentityTheApiIsA401ProblemJson() {
        given().get("/api/eps")
                .then().statusCode(401)
                .contentType("application/problem+json")
                .header("WWW-Authenticate", equalTo("Bearer"))
                .body("type", equalTo("/problems/unauthenticated"))
                .body("status", equalTo(401))
                .body("instance", equalTo("/api/eps"));
    }

    /** Lo de Quarkus no es JAX-RS: ni las anotaciones ni deny-unannotated-endpoints le afectan. */
    @Test
    void quarkusEndpointsStayOpen() {
        given().get("/q/health/ready").then().statusCode(200);
        given().get("/q/openapi").then().statusCode(200);
    }

    @Test
    @TestSecurity(user = "bob", roles = Roles.USER)
    void aUserReadsButDoesNotChangeAnything() {
        given().get("/api/eps").then().statusCode(200);

        forbidden(given().post("/api/loads?force=false"));
        forbidden(given().post("/api/jobs/master-watch/pause"));
        forbidden(given().post("/api/jobs/master-watch/resume"));
        forbidden(given().post("/api/quality/snapshots"));
    }

    /** Un administrador que no es {@code user} no pregunta al asistente: los roles no se heredan. */
    @Test
    @TestSecurity(user = "carol", roles = Roles.ADMIN)
    void theAssistantNeedsTheUserRole() {
        forbidden(given().contentType(ContentType.JSON).body(Map.of("question", "hola")).post("/api/assistant"));
        forbidden(given().delete("/api/assistant/c1"));
        forbidden(given().contentType(ContentType.JSON).body(Map.of("question", "hola")).post("/api/team"));
        forbidden(given().delete("/api/team/c1"));
    }

    @Test
    void withoutIdentityGrpcIsUnauthenticatedNotInternal() {
        StatusRuntimeException e = assertThrows(StatusRuntimeException.class, () -> grpc
                .getExecutionPackage(GetExecutionPackageRequest.newBuilder().setCode("EP1").build())
                .await().atMost(Duration.ofSeconds(10)));

        assertEquals(Status.Code.UNAUTHENTICATED, e.getStatus().getCode());
    }

    /**
     * Guardián de los endpoints que vengan. Lee {@code /q/openapi}, donde Quarkus escribe la seguridad
     * de cada operación a partir de sus anotaciones o las de su clase:
     * <ul>
     *   <li>Sin {@code security}, no está anotada: quedaría cerrada para todos
     *       (deny-unannotated-endpoints), y este test dice cuál es.
     *   <li>Una que cambia algo (no es GET) y no pide un rol estaría abierta a cualquiera con sesión:
     *       es lo que pasa al añadir un POST a una clase {@code @Authenticated} y olvidar el suyo.
     * </ul>
     */
    @Test
    void everyApiOperationDeclaresItsSecurity() throws Exception {
        JsonNode paths = new ObjectMapper()
                .readTree(given().accept(ContentType.JSON).get("/q/openapi?format=json").asString())
                .get("paths");

        List<String> open = new ArrayList<>();
        List<String> writesWithoutRole = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        paths.properties().forEach(path -> {
            if (!path.getKey().startsWith("/api/")) {
                return;
            }
            path.getValue().properties().forEach(op -> {
                if (HTTP_METHODS.contains(op.getKey())) {
                    String name = op.getKey().toUpperCase() + " " + path.getKey();
                    checked.add(name);
                    JsonNode security = op.getValue().get("security");
                    if (security == null) {
                        open.add(name);
                    } else if (!op.getKey().equals("get") && security.findValues("token").stream()
                            .allMatch(JsonNode::isEmpty)) {
                        writesWithoutRole.add(name);
                    }
                }
            });
        });

        assertTrue(checked.size() > 20, () -> "Muy pocas operaciones: " + checked);
        assertEquals(List.of(), open, "Operaciones sin @Authenticated ni @RolesAllowed");
        assertEquals(List.of(), writesWithoutRole, "Operaciones que cambian algo sin @RolesAllowed");
    }

    private static void forbidden(Response response) {
        response.then().statusCode(403)
                .contentType("application/problem+json")
                .body("type", equalTo("/problems/forbidden"));
    }
}
