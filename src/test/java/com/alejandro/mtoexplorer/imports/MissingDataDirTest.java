package com.alejandro.mtoexplorer.imports;

import com.alejandro.mtoexplorer.api.Roles;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;

/** Una carpeta de datos que no tiene los maestros: la aplicación arranca vacía y lo dice. */
@QuarkusTest
@TestSecurity(user = "alice", roles = {Roles.ADMIN, Roles.USER})
@TestProfile(MissingDataDirTest.EmptyDataDir.class)
class MissingDataDirTest {

    private static final String DATA_DIR = "/carpeta/que/no/existe";

    public static class EmptyDataDir implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("mto.data-dir", DATA_DIR);
        }
    }

    @Test
    void startsEmptyAndReportsBothMastersAsMissing() {
        given().get("/api/eps").then().statusCode(200).body("$", empty());

        given().queryParam("force", false).post("/api/loads")
                .then().statusCode(200)
                .body("file", contains("lov-master.xlsx", "profile-master.xlsx"))
                .body("status", contains("MISSING", "MISSING"))
                // Path.of y no el texto: el mensaje lleva el separador del sistema ("\" en Windows).
                .body("detail", everyItem(containsString(Path.of(DATA_DIR).toString())));
    }
}
