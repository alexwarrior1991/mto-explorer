package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;

/** La foto de calidad por HTTP: sacarla a mano y leer el histórico. */
@QuarkusTest
@TestSecurity(user = "alice", roles = {Roles.ADMIN, Roles.USER})
@WithTestResource(MasterFixturesResource.class)
class QualityHistoryApiTest {

    @Test
    void aSnapshotTakenNowShowsUpInTheHistoryOfEachPackage() {
        String today = LocalDate.now(ZoneId.of("Europe/Madrid")).toString();

        given().post("/api/quality/snapshots").then().statusCode(200)
                .body("ep", contains("EP1", "EP2"))
                .body("date", contains(today, today));

        given().get("/api/quality/EP1/history").then().statusCode(200)
                .body("$", hasSize(1))
                .body("[0].date", org.hamcrest.Matchers.equalTo(today))
                .body("[0].profiles", org.hamcrest.Matchers.equalTo(5))
                .body("[0].cantilevers", org.hamcrest.Matchers.equalTo(3));
    }

    @Test
    void aPackageWithoutSnapshotsHasAnEmptyHistory() {
        given().get("/api/quality/EP9/history").then().statusCode(200).body("$", empty());
    }

    @Test
    void daysMustBeBetweenOneAndAYear() {
        given().queryParam("days", 0).get("/api/quality/EP1/history").then().statusCode(400);
        given().queryParam("days", 400).get("/api/quality/EP1/history").then().statusCode(400);
    }
}
