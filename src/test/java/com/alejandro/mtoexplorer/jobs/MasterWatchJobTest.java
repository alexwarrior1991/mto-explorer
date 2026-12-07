package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import com.alejandro.mtoexplorer.imports.FileImportResult.Status;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.imports.event.ImportEvent;
import com.alejandro.mtoexplorer.imports.event.ImportFeed;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * El vigilante, llamado a mano: en los tests las tareas están apagadas ("off" en %test), así que
 * nada se ejecuta solo y el test decide cuándo. Un método {@code @Scheduled} es un método normal de
 * un bean: se inyecta y se llama.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class MasterWatchJobTest {

    @Inject
    MasterWatchJob job;

    @Inject
    ImportFeed feed;

    @Inject
    ExplorerConfig config;

    @Test
    void reloadsAMasterOnlyWhenItsFileChanges() throws IOException {
        AssertSubscriber<ImportEvent> events = feed.events().subscribe().withSubscriber(AssertSubscriber.create(10));

        job.checkMasters();
        events.assertHasNotReceivedAnyItem();

        // Alguien guarda el Excel de perfiles: cambia su fecha de modificación.
        Path profileFile = config.dataDir().orElseThrow().resolve(config.profileFile());
        Files.setLastModifiedTime(profileFile, FileTime.from(Instant.now().plusSeconds(7200)));

        job.checkMasters();
        List<ImportEvent> received = events.awaitItems(2).getItems();
        assertEquals(List.of(Status.UNCHANGED, Status.LOADED), received.stream().map(e -> e.result().status()).toList());

        // Ya está cargado: la siguiente vuelta no hace nada.
        job.checkMasters();
        assertEquals(2, events.getItems().size());
        events.cancel();
    }
}
