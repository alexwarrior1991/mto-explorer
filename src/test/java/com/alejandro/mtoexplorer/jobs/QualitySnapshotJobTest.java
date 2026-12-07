package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.entity.QualitySnapshot;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.service.QualityHistoryService;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.vertx.RunOnVertxContext;
import io.quarkus.test.vertx.UniAsserter;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * La tarea reactiva, llamada a mano. Devuelve un {@code Uni} que abre una transacción, así que
 * necesita un contexto de Vert.x, como un repositorio ({@code ProfileRepositoryTest}):
 * {@code @RunOnVertxContext} y {@link UniAsserter}.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class QualitySnapshotJobTest {

    @Inject
    QualitySnapshotJob job;

    @Inject
    QualityHistoryService history;

    @Test
    @RunOnVertxContext
    void takesOneSnapshotPerPackageAndDayEvenIfItRunsTwice(UniAsserter asserter) {
        asserter.execute(() -> job.takeSnapshot());
        asserter.execute(() -> job.takeSnapshot());

        asserter.assertThat(() -> history.history("EP1", 1), (List<QualitySnapshot> snapshots) -> {
            assertEquals(1, snapshots.size(), "la segunda foto del día sustituye a la primera");
            QualitySnapshot today = snapshots.getFirst();
            assertEquals(LocalDate.now(ZoneId.of("Europe/Madrid")), today.snapshotDate);
            assertEquals(5, today.profiles);
            assertEquals(1, today.profilesToReview);
        });
    }
}
