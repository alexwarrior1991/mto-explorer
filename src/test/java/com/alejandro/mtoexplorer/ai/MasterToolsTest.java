package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.ai.MasterTools.CantileverFacts;
import com.alejandro.mtoexplorer.ai.MasterTools.DisconnectorFacts;
import com.alejandro.mtoexplorer.ai.MasterTools.InsulatorFacts;
import com.alejandro.mtoexplorer.ai.MasterTools.ProfileFacts;
import com.alejandro.mtoexplorer.ai.MasterTools.ProfileList;
import com.alejandro.mtoexplorer.ai.MasterTools.ProfileRow;
import com.alejandro.mtoexplorer.ai.MasterTools.TrackFacts;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.kp.InvalidKpException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import com.alejandro.mtoexplorer.service.model.EpOverview;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Las herramientas llamadas directamente, sin modelo, sobre los maestros de MasterFixtures: lo que
 * devuelven es lo que leería el modelo.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class MasterToolsTest {

    @Inject
    MasterTools tools;

    @Test
    void listsExecutionPackagesWithTheirCounts() {
        assertEquals(List.of(new EpOverview("EP1", "Paquete uno", true, 2, 5),
                        new EpOverview("EP2", "Paquete dos", true, 1, 1)),
                tools.executionPackages());
    }

    @Test
    void acceptsTheCodeAsASmallModelWritesIt() {
        assertEquals(List.of(new TrackFacts("TRACK 1", true, List.of("AAA", "BBB")),
                        new TrackFacts("TRACK 2", true, List.of("AAA"))),
                tools.tracks(" ep1 "));
        assertEquals(1, tools.quality("ep1").profilesToReview());
    }

    @Test
    void profileBringsItsCantileversAndDisconnectors() {
        ProfileFacts second = tools.profile("EP1", "TRACK 1", 2);
        assertEquals("1-1.02", second.profileId());
        assertEquals("12+054.5", second.kp());
        assertEquals(List.of(1, 2), second.cantilevers().stream().map(CantileverFacts::slot).toList());

        assertEquals(List.of("AAA-01"), tools.profile("EP1", "TRACK 1", 1).disconnectors());
    }

    @Test
    void aMissingProfileFailsWithAMessageTheModelCanRepeat() {
        ResourceNotFoundException e = assertThrows(ResourceNotFoundException.class,
                () -> tools.profile("EP1", "TRACK 9", 1));
        assertEquals("No existe el perfil EP1 / TRACK 9 / 1", e.getMessage());
    }

    @Test
    void searchesProfilesBetweenTwoKps() {
        ProfileList list = tools.profiles("EP1", "TRACK 1", "12+050", "13+000", null);
        assertEquals(2, list.total());
        assertEquals(List.of(2, 3), list.first().stream().map(ProfileRow::order).toList());
    }

    @Test
    void emptyOptionalParametersMeanNoFilter() {
        // Un modelo que no quiere filtrar puede mandar "" en vez de no mandar nada.
        assertEquals(5, tools.profiles("EP1", "", "", " ", null).total());
        assertEquals(List.of("1-1.02"),
                tools.profiles("EP1", null, null, null, true).first().stream().map(ProfileRow::profileId).toList());
    }

    @Test
    void aWrongKpFailsWithItsMessage() {
        assertThrows(InvalidKpException.class, () -> tools.profiles("EP1", null, "doce", null, null));
    }

    @Test
    void disconnectorsSayWhereTheyAreAndWhichTrackTheyConnect() {
        List<DisconnectorFacts> all = tools.disconnectors("EP1", null, null);
        assertEquals(List.of("AAA-01", "NS-01"), all.stream().map(DisconnectorFacts::name).toList());

        DisconnectorFacts onPole = all.getFirst();
        assertEquals("1-1.01", onPole.poleProfileId());
        assertEquals("12+000", onPole.kp());
        assertNull(onPole.connectedTrack());

        DisconnectorFacts withoutStation = all.getLast();
        assertEquals("SIN ESTACION", withoutStation.station());
        assertEquals("TRACK 1", withoutStation.connectedTrack());
        assertEquals("-0+250", withoutStation.kp());
        assertNull(withoutStation.normallyOpen());
    }

    @Test
    void sectionInsulatorsBringTheirSwitches() {
        List<InsulatorFacts> aaa = tools.sectionInsulators("EP1", "AAA");
        assertEquals(1, aaa.size());
        assertEquals("TRACK 2", aaa.getFirst().connectedTrack());
        assertEquals(List.of("W1", "W2"), aaa.getFirst().switches());
    }
}
