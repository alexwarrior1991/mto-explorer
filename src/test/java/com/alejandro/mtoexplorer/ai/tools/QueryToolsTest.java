package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.ai.tools.CantileverQueryTools.CantileverMatch;
import com.alejandro.mtoexplorer.ai.tools.CantileverQueryTools.MeasuredCantilever;
import com.alejandro.mtoexplorer.ai.tools.CatalogTools.CodeFacts;
import com.alejandro.mtoexplorer.ai.tools.CatalogTools.CodeList;
import com.alejandro.mtoexplorer.ai.tools.CatalogTools.CodeMatches;
import com.alejandro.mtoexplorer.ai.tools.CatalogTools.CodeRow;
import com.alejandro.mtoexplorer.ai.tools.CatalogTools.FamilyFacts;
import com.alejandro.mtoexplorer.ai.tools.CatalogTools.UseFacts;
import com.alejandro.mtoexplorer.ai.tools.ProfileQueryTools.MeasuredProfile;
import com.alejandro.mtoexplorer.ai.tools.ProfileQueryTools.ProfileMatches;
import com.alejandro.mtoexplorer.ai.tools.SectioningQueryTools.DisconnectorMatch;
import com.alejandro.mtoexplorer.ai.tools.SectioningQueryTools.DisconnectorMatches;
import com.alejandro.mtoexplorer.ai.tools.SectioningQueryTools.InsulatorMatches;
import com.alejandro.mtoexplorer.ai.tools.SectioningQueryTools.SwitchFacts;
import com.alejandro.mtoexplorer.entity.Lov;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.CantileverMeasure;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.InsulatorField;
import com.alejandro.mtoexplorer.repository.criteria.ProfileField;
import com.alejandro.mtoexplorer.repository.criteria.ProfileMeasure;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import com.alejandro.mtoexplorer.service.model.Breakdown;
import com.alejandro.mtoexplorer.service.model.LovFamily;
import com.alejandro.mtoexplorer.service.model.Page;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Las herramientas de la fase 9 (contar, medir y consultar el catálogo), sin modelo. */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class QueryToolsTest {

    @Inject
    ProfileQueryTools profiles;

    @Inject
    CantileverQueryTools cantilevers;

    @Inject
    SectioningQueryTools sectioning;

    @Inject
    CatalogTools catalog;

    // --- Perfiles -------------------------------------------------------------------------------

    @Test
    void profilesWithoutAPoleTypeAreCountedToo() {
        CountFacts count = profiles.countProfiles(ProfileField.POLE_TYPE, "ep1", null, null, null);

        assertEquals(5, count.total());
        assertEquals(List.of(new ValueCount("HEB-200", 4), new ValueCount("(sin dato)", 1)), count.values());
        assertEquals(0, count.valuesNotShown());
    }

    @Test
    void countingByEpComparesTheExecutionPackages() {
        assertEquals(List.of(new ValueCount("EP1", 4), new ValueCount("EP2", 1)),
                profiles.countProfiles(ProfileField.EP, null, null, ProfileField.POLE_TYPE, "heb-200").values());
        // Como lo mandan algunos modelos: los opcionales que no usan, vacíos.
        assertEquals(6, profiles.countProfiles(ProfileField.EP, "", "", null, "").total());
    }

    @Test
    void profilesAreFoundByAValueOrByItsAbsence() {
        ProfileMatches byId = profiles.profilesWith(ProfileField.PROFILE_ID, "1-1.02", "EP1", null);
        assertEquals(2, byId.total());
        assertEquals(List.of(2, 3), byId.first().stream().map(p -> p.order()).toList());

        ProfileMatches withoutPole = profiles.profilesWith(ProfileField.POLE_TYPE, "(sin dato)", "EP1", "TRACK 1");
        assertEquals(1, withoutPole.total());
        assertEquals("12+110", withoutPole.first().getFirst().kp());
        assertNull(withoutPole.first().getFirst().poleType());
    }

    /** Una celda "S/A|A/S" es de los dos códigos; "A" no está en "A/S", que es otro código. */
    @Test
    void aProfileWithTwoCodesCountsInBoth() {
        CountFacts count = profiles.countProfiles(ProfileField.SECTIONING, "EP1", null, null, null);
        assertEquals(5, count.total());
        assertEquals(List.of(new ValueCount("(sin dato)", 2), new ValueCount("A/S", 2), new ValueCount("S/A", 2)),
                count.values());

        assertEquals(List.of(3, 4), profiles.profilesWith(ProfileField.SECTIONING, "s/a", "EP1", null)
                .first().stream().map(p -> p.order()).toList());
        assertEquals(1, profiles.profilesWith(ProfileField.SECTIONING, "S/A|A/S", "EP1", null).total());
        assertNone(() -> profiles.profilesWith(ProfileField.SECTIONING, "A", "EP1", null));
    }

    @Test
    void aSpanLimitIsNotIncluded() {
        MeasureFacts<MeasuredProfile> spans = profiles.profilesByMeasure(ProfileMeasure.SPAN, 54.4, null, "EP1", null);
        assertEquals(5, spans.count());
        assertEquals(54.5, spans.max());
        assertEquals(54.5, spans.average());
        assertEquals(new MeasuredProfile("EP1", "TRACK 1", 1, "1-1.01", "12+000", 54.5), spans.first().getFirst());

        MeasureFacts<MeasuredProfile> none = profiles.profilesByMeasure(ProfileMeasure.SPAN, 54.5, null, "EP1", null);
        assertEquals(0, none.count());
        assertNull(none.max());
        assertTrue(none.first().isEmpty());
    }

    // --- Ménsulas -------------------------------------------------------------------------------

    @Test
    void cantileversAreCountedAndFoundByType() {
        assertEquals(List.of(new ValueCount("EP1", 1)),
                cantilevers.countCantilevers(CantileverField.EP, null, null, CantileverField.TYPE, "EMT-2T").values());
        assertEquals(List.of(new CantileverMatch("EP1", "TRACK 1", 1, "1-1.01", "12+000", 1, "EMT-2T")),
                cantilevers.cantileversWith(CantileverField.TYPE, "EMT-2T", "EP1", null).first());
    }

    /** Con solo "menos de", lo que interesa son los más pequeños: van primero. */
    @Test
    void lessThanShowsTheSmallestFirst() {
        MeasureFacts<MeasuredCantilever> all =
                cantilevers.cantileversByMeasure(CantileverMeasure.STAGGER, null, null, "EP1", "TRACK 1");
        assertEquals(35.0, all.first().getFirst().value());

        MeasureFacts<MeasuredCantilever> negative =
                cantilevers.cantileversByMeasure(CantileverMeasure.STAGGER, null, 35.0, "EP1", "TRACK 1");
        assertEquals(-70.0, negative.min());
        assertEquals(-70.0, negative.first().getFirst().value());
        assertEquals("EMT-TT", negative.first().getFirst().type());
    }

    // --- Seccionamiento -------------------------------------------------------------------------

    @Test
    void disconnectorsWithoutAStationAreCountedToo() {
        assertEquals(List.of(new ValueCount("AAA", 1), new ValueCount("SIN ESTACION", 1)),
                sectioning.countDisconnectors(DisconnectorField.STATION, "EP1", null, null, null).values());
        assertEquals(1, sectioning.countDisconnectors(DisconnectorField.FUNCTION, "EP1", null,
                DisconnectorField.STATION, "SIN ESTACION").total());
    }

    @Test
    void insulatorsAreCountedByInstallationType() {
        assertEquals(2, sectioning.countSectionInsulators(InsulatorField.INSTALLATION_TYPE, "EP1", null, null, null).total());
    }

    /** Los que solo conectan la vía también son suyos, y cada uno dice en qué poste está. */
    @Test
    void theDisconnectorsOfATrackIncludeTheOnesThatConnectIt() {
        DisconnectorMatches found = sectioning.listDisconnectors("EP1", "TRACK 1", null, null);
        assertEquals(2, found.total());
        assertEquals(new DisconnectorMatch("EP1", "AAA-01", "AAA", "TRACK 1", null, "12+000", "LoadB/NS", "CERRADO",
                true, "1-1.01", "HEB-200"), found.first().getFirst());
        assertEquals(new DisconnectorMatch("EP1", "NS-01", "SIN ESTACION", "TRACK 2", "TRACK 1", "-0+250", "Disc/PP",
                null, false, null, "(sin poste)"), found.first().getLast());

        assertEquals(List.of(new ValueCount("(sin poste)", 1), new ValueCount("HEB-200", 1)),
                sectioning.countDisconnectors(DisconnectorField.POLE_TYPE, "EP1", "TRACK 1", null, null).values());
        assertEquals(1, sectioning.listDisconnectors(null, null, DisconnectorField.NORMAL_POSITION, "CERRADO").total());
        assertEquals("NS-01", sectioning.listDisconnectors(null, null, DisconnectorField.POLE_TYPE, "(sin poste)")
                .first().getFirst().name());
        assertThrows(ResourceNotFoundException.class,
                () -> sectioning.listDisconnectors("EP99", null, null, null));
    }

    /** El modelo real repite la vía como filtro: no puede cambiar la cuenta. */
    @Test
    void filteringByTrackIsLookingInTheTrack() {
        for (String track : new String[]{null, "TRACK 1"}) {
            assertEquals(2, sectioning.countDisconnectors(DisconnectorField.TRACK, "EP1", track, DisconnectorField.TRACK, "TRACK 1").total());
            assertEquals(2, sectioning.listDisconnectors("EP1", track, DisconnectorField.TRACK, "TRACK 1").total());
        }
        assertEquals(1, sectioning.listSectionInsulators("EP1", null, InsulatorField.TRACK, "TRACK 2").total());
        // Ni un "TRACK 1: 1" junto al total, que es lo que leería.
        assertEquals(List.of(new ValueCount("TRACK 1", 2)),
                sectioning.countDisconnectors(DisconnectorField.TRACK, "EP1", "TRACK 1", null, null).values());
        assertEquals(2, sectioning.countDisconnectors(DisconnectorField.TRACK, "EP1", null, null, null).values().size());
        // Una vía dentro de otra sí es un filtro: de los que tocan TRACK 1, los que maniobran TRACK 2.
        assertEquals("NS-01", sectioning.listDisconnectors("EP1", "TRACK 1", DisconnectorField.TRACK, "TRACK 2")
                .first().getFirst().name());
        assertThrows(ResourceNotFoundException.class,
                () -> sectioning.listDisconnectors("EP1", null, DisconnectorField.TRACK, "TRACK 9"));
    }

    /** Dos agujas en un aislador: sigue siendo un aislador. */
    @Test
    void insulatorsComeWithTheirSwitches() {
        InsulatorMatches found = sectioning.listSectionInsulators("EP1", "TRACK 2", null, null);
        assertEquals(1, found.total());
        assertEquals(List.of(new SwitchFacts("W1", "12+080", "1:12", true), new SwitchFacts("W2", "12+120", "1:9", false)),
                found.first().getFirst().switches());

        InsulatorMatches all = sectioning.listSectionInsulators(null, null, null, null);
        assertEquals(List.of("AAA", "BBB"), all.first().stream().map(i -> i.station()).toList());
    }

    // --- Catálogo -------------------------------------------------------------------------------

    /** El uso se cuenta en los datos, celdas con dos códigos incluidas; la columna EPS del catálogo no lo dice. */
    @Test
    void aCodeIsLookedUpWithWhereItIsUsed() {
        CodeMatches found = catalog.lookupCode(" heb-200 ");
        assertEquals(List.of(new CodeFacts("POLE_TYPE", "HEB-200", "Poste HEB 200 / Pole HEB 200", 1234, List.of(
                new UseFacts("perfiles", "POLE_TYPE", 5, List.of(new ValueCount("EP1", 4), new ValueCount("EP2", 1)))))),
                found.exact());
        // El que se busca no se repite entre los que lo contienen.
        assertEquals(0, found.othersTotal());
        assertTrue(found.others().isEmpty());

        assertEquals(2, catalog.lookupCode("S/A").exact().getFirst().uses().getFirst().total());
    }

    @Test
    void aWordIsLookedUpToo() {
        CodeMatches byWord = catalog.lookupCode("poste");
        assertTrue(byWord.exact().isEmpty());
        assertEquals(1, byWord.othersTotal());
        assertEquals("HEB-200", byWord.others().getFirst().code());
    }

    /** Con una lista vacía, el modelo real se rindió: buscó el nombre del seccionador, con su función delante. */
    @Test
    void whatIsNotInTheCatalogIsExplained() {
        String message = assertThrows(InvalidSearchException.class, () -> catalog.lookupCode("AAA-01")).getMessage();
        assertTrue(message.contains("AAA-01"), message);
        assertTrue(message.contains("nombre de un seccionador"), message);
    }

    @Test
    void theCodesOfAFamilyAreListed() {
        CodeList sectioningCodes = catalog.listCodes(LovFamily.SECTIONING, null);
        assertEquals(2, sectioningCodes.total());
        assertEquals(new CodeRow("SECTIONING", "A/S", "Overlap Anchorage"), sectioningCodes.first().getFirst());
        assertEquals(1, catalog.listCodes(LovFamily.SECTIONING, "s/a").total());
        assertEquals(0, catalog.listCodes(LovFamily.PORTAL, null).total());

        assertEquals(List.of(new FamilyFacts("POLE_TYPE", 1), new FamilyFacts("SECTIONING", 2)), catalog.codeFamilies());
    }

    /** Sin esto, el modelo se inventa qué significa. */
    @Test
    void aCodeWithoutADescriptionSaysSo() {
        Lov lov = new Lov();
        lov.entity = "Sectioning";
        lov.code = "AnMP";
        assertEquals("(el catálogo no explica este código)", CodeRow.of(lov).description());
        lov.descriptionEn = "Mid Point";
        assertEquals("Mid Point", CodeRow.of(lov).description());
    }

    /** Las familias son las del maestro real: una que falte se queda sin decir dónde se usa. */
    @ParameterizedTest
    @EnumSource
    void everyFamilyKnowsWhereItsCodesGo(LovFamily family) {
        assertFalse(family.usedIn().isEmpty());
        assertEquals(family, LovFamily.of(family.entity()).orElseThrow());
        assertEquals(family.entity().toLowerCase(Locale.ROOT), family.name().replace("_", "").toLowerCase(Locale.ROOT));
    }

    // --- Lo que no se puede contestar se dice ---------------------------------------------------

    /** Contar en un paquete que no existe daría 0, y "hay 0 postes" es una respuesta falsa. */
    @Test
    void aPlaceThatDoesNotExistIsAnErrorNotAZero() {
        ResourceNotFoundException noEp = assertThrows(ResourceNotFoundException.class,
                () -> profiles.countProfiles(ProfileField.POLE_TYPE, "EP99", null, null, null));
        assertEquals("No existe el paquete EP99", noEp.getMessage());

        ResourceNotFoundException noTrack = assertThrows(ResourceNotFoundException.class,
                () -> cantilevers.cantileversByMeasure(CantileverMeasure.STAGGER, null, null, "EP1", "TRACK 9"));
        assertEquals("No existe la vía EP1 / TRACK 9", noTrack.getMessage());

        assertThrows(ResourceNotFoundException.class,
                () -> profiles.profilesWith(ProfileField.POLE_TYPE, "HEB-200", null, "TRACK 9"));
        assertThrows(ResourceNotFoundException.class,
                () -> sectioning.countDisconnectors(DisconnectorField.STATION, "EP99", null, null, null));
    }

    /** El modelo real recibió un 0 por un valor inventado y contestó "no hay seccionadores": había once. */
    @Test
    void aValueNobodyHasIsExplainedNotAZero() {
        InvalidSearchException none = assertThrows(InvalidSearchException.class,
                () -> sectioning.listDisconnectors("EP1", "TRACK 1", DisconnectorField.POLE_TYPE, "DE HORMIGON"));
        assertEquals("Ahí hay 2 seccionadores, pero con POLE_TYPE = DE HORMIGON no hay. Los valores de POLE_TYPE son: "
                + "(sin poste): 1; HEB-200: 1. Si los querías todos, repite la llamada sin where ni value", none.getMessage());
        assertNone(() -> profiles.countProfiles(ProfileField.TRACK, "EP1", null, ProfileField.SECTIONING, "SI"));
    }

    /** En EP2 no hay seccionadores, con filtro o sin él: ese 0 es la respuesta. */
    @Test
    void aRealZeroIsAZero() {
        assertEquals(0, sectioning.listDisconnectors("EP2", null, null, null).total());
        assertEquals(0, sectioning.listDisconnectors("EP2", null, DisconnectorField.NORMAL_POSITION, "ABIERTO").total());
    }

    private static void assertNone(Executable search) {
        String message = assertThrows(InvalidSearchException.class, search).getMessage();
        assertTrue(message.startsWith("Ahí hay "), message);
    }

    /** Sin esto, "cuántos HEB-200" con el campo olvidado contaría todos los perfiles. */
    @Test
    void aFilterNeedsItsFieldAndItsValue() {
        assertThrows(InvalidSearchException.class,
                () -> profiles.countProfiles(ProfileField.EP, null, null, null, "HEB-200"));
        assertThrows(InvalidSearchException.class,
                () -> profiles.countProfiles(ProfileField.EP, null, null, ProfileField.POLE_TYPE, " "));
        assertThrows(InvalidSearchException.class, () -> catalog.lookupCode(" "));
    }

    @Test
    void theValueIsAParameterNotHql() {
        assertNone(() -> profiles.profilesWith(ProfileField.POLE_TYPE, "x') or ('1' = '1", "EP1", null));
    }

    // --- Todos los campos, contra la base de datos ------------------------------------------------

    /** El HQL de cada constante es texto: el compilador no lo comprueba. */
    @ParameterizedTest
    @EnumSource
    void everyProfileFieldWorks(ProfileField field) {
        assertEquals(6, profiles.countProfiles(field, null, null, null, null).total());
        String value = profiles.countProfiles(field, "EP1", null, null, null).values().getFirst().value();
        assertTrue(profiles.profilesWith(field, value, "EP1", null).total() > 0);
        assertNone(() -> profiles.countProfiles(ProfileField.EP, null, null, field, "x"));
    }

    @ParameterizedTest
    @EnumSource
    void everyCantileverFieldWorks(CantileverField field) {
        assertFalse(cantilevers.countCantilevers(field, null, null, null, null).values().isEmpty());
        assertNone(() -> cantilevers.cantileversWith(field, "x", null, null));
    }

    @ParameterizedTest
    @EnumSource
    void everyDisconnectorFieldWorks(DisconnectorField field) {
        assertEquals(2, sectioning.countDisconnectors(field, "EP1", null, null, null).total());
        String value = sectioning.countDisconnectors(field, "EP1", null, null, null).values().getFirst().value();
        assertTrue(sectioning.countDisconnectors(DisconnectorField.EP, null, null, field, value).total() > 0);
        assertNone(() -> sectioning.listDisconnectors(null, "TRACK 1", field, "x"));
    }

    @ParameterizedTest
    @EnumSource
    void everyInsulatorFieldWorks(InsulatorField field) {
        assertEquals(2, sectioning.countSectionInsulators(field, "EP1", null, null, null).total());
        assertNone(() -> sectioning.countSectionInsulators(InsulatorField.EP, null, "TRACK 1", field, "x"));
        assertNone(() -> sectioning.listSectionInsulators(null, "TRACK 1", field, "x"));
    }

    @Test
    void everyMeasureWorks() {
        Arrays.stream(ProfileMeasure.values()).forEach(m -> profiles.profilesByMeasure(m, 0.0, 9999.0, null, null));
        Arrays.stream(CantileverMeasure.values()).forEach(m -> cantilevers.cantileversByMeasure(m, null, null, null, null));
    }

    /** Sin poder buscarlo por su nombre, el modelo real contestó que no estaba en ningún poste. Lo estaba. */
    @Test
    void aDisconnectorAndAnInsulatorAreFoundByName() {
        var disconnector = sectioning.listDisconnectors("EP1", null, null, null).first().getLast();
        assertEquals(List.of(disconnector),
                sectioning.listDisconnectors("EP1", null, DisconnectorField.NAME, disconnector.name()).first());
        // Dos estaciones tienen un aislador con el mismo nombre.
        assertEquals(List.of("AAA", "BBB"), sectioning.listSectionInsulators("EP1", null, InsulatorField.NAME, "SI W1-W2")
                .first().stream().map(SectioningQueryTools.InsulatorMatch::station).toList());
    }

    /** Con 30 de las 428 de la vía delante, el modelo real se inventó las de un poste. */
    @Test
    void theCantileversOfAPoleAreFoundByItsProfileId() {
        var found = cantilevers.cantileversWith(CantileverField.PROFILE_ID, "1-1.01", "EP1", null);
        assertFalse(found.first().isEmpty());
        assertTrue(found.first().stream().allMatch(c -> c.profileId().equals("1-1.01")));
    }

    @Test
    void aListSaysHowManyRowsAreMissing() {
        assertEquals(0, sectioning.listDisconnectors("EP1", null, null, null).notShown());
        assertEquals(0, profiles.profilesByMeasure(ProfileMeasure.SPAN, null, null, "EP1", null).notShown());

        List<Lov> thirty = IntStream.range(0, 30).mapToObj(i -> {
            Lov lov = new Lov();
            lov.entity = "Sectioning";
            lov.code = "C" + i;
            return lov;
        }).toList();
        assertEquals(25, CodeList.of(new Page<>(thirty, 0, 30, 55)).notShown());
    }

    @Test
    void onlyTheMostUsedValuesReachTheModelButAllAreCounted() {
        CountFacts facts = CountFacts.of(Breakdown.of(
                IntStream.range(0, 40).mapToObj(i -> new ValueCount("V" + i, 2)).toList()));
        assertEquals(80, facts.total());
        assertEquals(30, facts.values().size());
        assertEquals(10, facts.valuesNotShown());
    }
}
