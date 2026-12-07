package com.alejandro.mtoexplorer.imports.event;

import com.alejandro.mtoexplorer.imports.FileImportResult.Status;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.imports.MasterImportService;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * El {@code Multi} caliente de las importaciones, probado con {@link AssertSubscriber}, el
 * suscriptor de pruebas de Mutiny: pide elementos, los guarda y deja esperar a que lleguen.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class ImportFeedTest {

    @Inject
    ImportFeed feed;

    @Inject
    MasterImportService imports;

    @Test
    void everySubscriberReceivesOneEventPerImportedFile() {
        AssertSubscriber<ImportEvent> first = feed.events().subscribe().withSubscriber(AssertSubscriber.create(10));
        AssertSubscriber<ImportEvent> second = feed.events().subscribe().withSubscriber(AssertSubscriber.create(10));

        imports.importAll();

        for (AssertSubscriber<ImportEvent> subscriber : List.of(first, second)) {
            List<ImportEvent> events = subscriber.awaitItems(2).getItems();
            assertEquals(List.of("LOV", "PROFILE"), events.stream().map(e -> e.result().master()).toList());
            assertEquals(List.of(Status.LOADED, Status.LOADED),
                    events.stream().map(e -> e.result().status()).toList());
            // Los dos ficheros de una importación llevan la misma hora: la de la importación.
            assertEquals(events.get(0).at(), events.get(1).at());
            subscriber.cancel();
        }
    }

    @Test
    void aLateSubscriberDoesNotReceiveWhatHappenedBefore() {
        imports.importAll();

        AssertSubscriber<ImportEvent> late = feed.events().subscribe().withSubscriber(AssertSubscriber.create(10));
        imports.importAll();

        List<ImportEvent> events = late.awaitItems(2).getItems();
        assertEquals(2, events.size(), "solo los de la segunda importación");
        late.cancel();
    }

    /** El vigilante de la fase 4 pregunta cada 30 s: si nada ha cambiado, no se avisa a nadie. */
    @Test
    void anImportThatLoadsNothingPublishesNothing() {
        AssertSubscriber<ImportEvent> subscriber = feed.events().subscribe().withSubscriber(AssertSubscriber.create(10));

        assertEquals(List.of(Status.UNCHANGED, Status.UNCHANGED),
                imports.importIfChanged().stream().map(r -> r.status()).toList());

        // El evento se publica en el mismo hilo que importa: si lo hubiera, ya habría llegado.
        subscriber.assertHasNotReceivedAnyItem();
        subscriber.cancel();
    }
}
