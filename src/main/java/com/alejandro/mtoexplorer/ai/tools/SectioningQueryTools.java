package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Disconnector;
import com.alejandro.mtoexplorer.entity.SectionInsulator;
import com.alejandro.mtoexplorer.entity.SectionInsulatorSwitch;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.repository.DisconnectorRepository;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.InsulatorField;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.service.SectioningService;
import com.alejandro.mtoexplorer.service.model.Page;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.MAX_ROWS;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.blankToNull;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.code;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.missing;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.required;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.trackName;

/**
 * Las herramientas del especialista en seccionamiento: contar y listar seccionadores y aisladores.
 *
 * <p>No usa las listas de {@link SectioningTools}, que son del asistente: no tienen tope (un paquete llega a
 * 131 seccionadores), dan una lista vacía si el paquete no existe y no dicen el tipo de poste.
 */
@ApplicationScoped
public class SectioningQueryTools {

    private final SectioningService sectioning;

    SectioningQueryTools(SectioningService sectioning) {
        this.sectioning = sectioning;
    }

    @Tool("Cuenta seccionadores repartidos por un campo: estación, vía que maniobran, vía que conectan, tipo del poste en el que están, función, posición normal (ABIERTO o CERRADO), si maniobran en carga (ON_LOAD, SI o NO) o paquete")
    public CountFacts countDisconnectors(
            @P("por qué campo se reparte el recuento") DisconnectorField by,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de una vía: la que maniobran o la que conectan", required = false) String track,
            @P(value = "para contar solo los que tienen un valor: en qué campo", required = false) DisconnectorField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        required("by", by);
        FieldSearch<DisconnectorField> search = search(ep, track, where, value);
        return inTheTrack(by == DisconnectorField.TRACK, search,
                CountFacts.of(await(() -> sectioning.countDisconnectors(by, search))));
    }

    @Tool("La lista de seccionadores, con su estación, sus vías, su función y el poste en el que está cada uno (PROFILE_ID, PK y tipo de poste): para saber esos datos no hace falta filtrar por ellos. Para uno concreto, where = NAME y value = su nombre. Devuelve el total y los "
            + MAX_ROWS + " primeros, por paquete, estación y nombre")
    public DisconnectorMatches listDisconnectors(
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de una vía: la que maniobran o la que conectan", required = false) String track,
            @P(value = "para listar solo los que tienen un valor: en qué campo", required = false) DisconnectorField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        FieldSearch<DisconnectorField> search = search(ep, track, where, value);
        return DisconnectorMatches.of(await(() -> sectioning.disconnectorsWith(search, 0, MAX_ROWS)));
    }

    @Tool("Cuenta aisladores de sección repartidos por un campo: estación, vía, vía que conectan, tipo de instalación (TRACK_CONNECTION une dos vías, IN_TRACK está en medio de una) o paquete")
    public CountFacts countSectionInsulators(
            @P("por qué campo se reparte el recuento") InsulatorField by,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de una vía: la que cortan o la que conectan", required = false) String track,
            @P(value = "para contar solo los que tienen un valor: en qué campo", required = false) InsulatorField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        required("by", by);
        FieldSearch<InsulatorField> search = search(ep, track, where, value);
        return inTheTrack(by == InsulatorField.TRACK, search,
                CountFacts.of(await(() -> sectioning.countSectionInsulators(by, search))));
    }

    @Tool("La lista de aisladores de sección, con sus vías, su tipo de instalación y sus agujas (código, PK y tangente): para saber esos datos no hace falta filtrar por ellos. Para uno concreto, where = NAME y value = su nombre. Devuelve el total y los "
            + MAX_ROWS + " primeros, por paquete, estación y PK")
    public InsulatorMatches listSectionInsulators(
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de una vía: la que cortan o la que conectan", required = false) String track,
            @P(value = "para listar solo los que tienen un valor: en qué campo", required = false) InsulatorField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        FieldSearch<InsulatorField> search = search(ep, track, where, value);
        return InsulatorMatches.of(await(() -> sectioning.sectionInsulatorsWith(search, MAX_ROWS)));
    }

    /**
     * Repartir por vía lo que hay en una vía: todo es de esa. El reparto de verdad (7 la maniobran y 2 solo la
     * conectan) puso un "TRACK 2: 7" junto al total, 9, y el modelo real contestó 7. Quién la maniobra y quién
     * la conecta se ve en la lista.
     */
    private static CountFacts inTheTrack(boolean byTrack, FieldSearch<?> search, CountFacts found) {
        return byTrack && search.track() != null && found.total() > 0
                ? new CountFacts(found.total(), List.of(new ValueCount(search.track(), found.total())), 0)
                : found;
    }

    /**
     * Filtrar por TRACK es lo mismo que dar la vía en {@code track}, y se busca igual: las que la maniobran y
     * las que la conectan. Como filtro sería solo la que maniobran, y el modelo real, que mandó la vía en los
     * dos sitios, contestó 7 seccionadores donde hay 9.
     */
    private static <F extends QueryField> FieldSearch<F> search(String ep, String track, F where, String value) {
        String place = blankToNull(track);
        String wanted = blankToNull(value);
        boolean isTrack = where == DisconnectorField.TRACK || where == InsulatorField.TRACK;
        if (isTrack && wanted != null && !wanted.equalsIgnoreCase(ValueCount.NO_VALUE)
                && (place == null || place.equalsIgnoreCase(wanted))) {
            return new FieldSearch<>(blankToNull(code(ep)), place == null ? wanted : place, null, null);
        }
        return new FieldSearch<>(blankToNull(code(ep)), place, where, wanted);
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    /**
     * {@code total} son todos los que cumplen la búsqueda; {@code first}, como mucho {@link ToolSupport#MAX_ROWS}, y
     * {@code notShown}, cuántas filas faltan.
     */
    public record DisconnectorMatches(long total, long notShown, List<DisconnectorMatch> first) {
        static DisconnectorMatches of(Page<Disconnector> page) {
            return new DisconnectorMatches(page.total(), missing(page.total(), page.items()),
                    page.items().stream().map(DisconnectorMatch::of).toList());
        }
    }

    /**
     * {@code kp}: el del poste si cuelga de uno, si no el suyo. {@code poleType} distingue el que
     * no está en ningún poste ({@link DisconnectorRepository#NO_POLE}) del que está en uno cuyo tipo no trae el
     * maestro ({@link ValueCount#NO_VALUE}): con un null en los dos, el modelo los daba por iguales. Son las
     * mismas palabras que en los recuentos y los filtros. {@code normalPosition} es null si el maestro no la dice.
     */
    public record DisconnectorMatch(String ep, String name, String station, String track, String connectedTrack,
                                    String kp, String function, String normalPosition, boolean onLoad,
                                    String poleProfileId, String poleType) {
        static DisconnectorMatch of(Disconnector d) {
            return new DisconnectorMatch(d.executionPackage.code, d.name,
                    d.station == null ? DisconnectorRepository.NO_STATION : d.station.name,
                    trackName(d.track), trackName(d.connectedTrack), Kp.format(d.pole == null ? d.kp : d.pole.kp),
                    d.function, normalPosition(d.normallyOpen), d.onLoad,
                    d.pole == null ? null : d.pole.profileId, poleType(d));
        }

        private static String poleType(Disconnector d) {
            if (d.pole == null) {
                return DisconnectorRepository.NO_POLE;
            }
            return d.pole.poleType == null ? ValueCount.NO_VALUE : d.pole.poleType;
        }

        /** Con las mismas palabras que {@link DisconnectorField#NORMAL_POSITION}. */
        private static String normalPosition(Boolean normallyOpen) {
            if (normallyOpen == null) {
                return null;
            }
            return normallyOpen ? "ABIERTO" : "CERRADO";
        }
    }

    public record InsulatorMatches(long total, long notShown, List<InsulatorMatch> first) {
        static InsulatorMatches of(Page<SectionInsulator> page) {
            return new InsulatorMatches(page.total(), missing(page.total(), page.items()),
                    page.items().stream().map(InsulatorMatch::of).toList());
        }
    }

    public record InsulatorMatch(String ep, String station, String name, String kp, String installationType,
                                 String track, String connectedTrack, List<SwitchFacts> switches) {
        static InsulatorMatch of(SectionInsulator i) {
            return new InsulatorMatch(i.station.executionPackage.code, i.station.name, i.name, Kp.format(i.kp),
                    i.installationType, trackName(i.track), trackName(i.connectedTrack),
                    i.switches.stream().map(SwitchFacts::of).toList());
        }
    }

    /** {@code tangent} como se dice, 1:9; en el maestro solo está el 9. */
    public record SwitchFacts(String code, String kp, String tangent, boolean inService) {
        static SwitchFacts of(SectionInsulatorSwitch w) {
            return new SwitchFacts(w.code, Kp.format(w.kp), w.tangent == null ? null : "1:" + w.tangent, w.enabled);
        }
    }
}
