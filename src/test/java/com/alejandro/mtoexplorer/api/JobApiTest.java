package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Las tareas vistas por HTTP. Con su propio perfil de test: en el resto están apagadas ("off") y
 * no aparecerían en el Scheduler. Aquí están programadas, pero el vigilante empieza dentro de una
 * hora y la foto es a las 6:00: ninguna se ejecuta durante el test.
 */
@QuarkusTest
@TestSecurity(user = "alice", roles = {Roles.ADMIN, Roles.USER})
@TestProfile(JobApiTest.JobsScheduled.class)
@WithTestResource(MasterFixturesResource.class)
class JobApiTest {

    public static class JobsScheduled implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "mto.jobs.watch-every", "1h",
                    "mto.jobs.watch-delay", "1h",
                    "mto.jobs.quality-cron", "0 0 6 * * ?");
        }
    }

    @Test
    void listsBothJobsWithTheirNextRun() {
        given().get("/api/jobs").then().statusCode(200)
                .body("id", contains("master-watch", "quality-snapshot"))
                .body("paused", contains(false, false))
                .body("nextRun", contains(notNullValue(), notNullValue()))
                .body("description[1]", equalTo("Foto diaria de la calidad de cada paquete"));
    }

    @Test
    void theQualitySnapshotRunsAtSixInMadrid() {
        String nextRun = given().get("/api/jobs/quality-snapshot").then().statusCode(200)
                .extract().path("nextRun");

        ZonedDateTime madrid = Instant.parse(nextRun).atZone(ZoneId.of("Europe/Madrid"));
        assertEquals(6, madrid.getHour());
        assertEquals(0, madrid.getMinute());
    }

    @Test
    void aPausedJobHasNoNextRunUntilItIsResumed() {
        given().post("/api/jobs/master-watch/pause").then().statusCode(200)
                .body("paused", equalTo(true))
                .body("nextRun", nullValue());

        given().post("/api/jobs/master-watch/resume").then().statusCode(200)
                .body("paused", equalTo(false))
                .body("nextRun", notNullValue());
    }

    @Test
    void anUnknownJobIsNotFound() {
        given().get("/api/jobs/no-existe").then().statusCode(404)
                .contentType("application/problem+json");
        given().post("/api/jobs/no-existe/pause").then().statusCode(404);
    }
}
