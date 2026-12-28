package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Disconnector;
import com.alejandro.mtoexplorer.entity.SectionInsulator;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.repository.DisconnectorRepository;
import com.alejandro.mtoexplorer.service.SectioningService;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.blankToNull;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.code;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.trackName;

/** El seccionamiento de un paquete: seccionadores y aisladores de sección con sus agujas. */
@ApplicationScoped
public class SectioningTools {

    private final SectioningService sectioning;

    SectioningTools(SectioningService sectioning) {
        this.sectioning = sectioning;
    }

    @Tool("Los seccionadores de un paquete, opcionalmente de una estación o de una vía. connectedTrack es la otra vía en los que unen dos vías")
    public List<DisconnectorFacts> disconnectors(
            @P("código del paquete") String ep,
            @P(value = "nombre de la estación; SIN ESTACION para los que no tienen", required = false) String station,
            @P(value = "nombre exacto de la vía", required = false) String track) {
        return await(() -> sectioning.disconnectors(code(ep), blankToNull(station), blankToNull(track)))
                .stream().map(DisconnectorFacts::of).toList();
    }

    @Tool("Los aisladores de sección de un paquete con sus agujas, opcionalmente de una estación")
    public List<InsulatorFacts> sectionInsulators(@P("código del paquete") String ep,
                                                  @P(value = "nombre de la estación", required = false) String station) {
        return await(() -> sectioning.sectionInsulators(code(ep), blankToNull(station)))
                .stream().map(InsulatorFacts::of).toList();
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    /** {@code kp}: el del poste si cuelga de uno, si no el suyo. */
    public record DisconnectorFacts(String name, String station, String track, String connectedTrack,
                                    String poleProfileId, String kp, Boolean normallyOpen, boolean onLoad,
                                    String function) {
        static DisconnectorFacts of(Disconnector d) {
            Double kp = d.pole == null ? d.kp : d.pole.kp;
            return new DisconnectorFacts(d.name,
                    d.station == null ? DisconnectorRepository.NO_STATION : d.station.name,
                    trackName(d.track), trackName(d.connectedTrack), d.pole == null ? null : d.pole.profileId,
                    Kp.format(kp), d.normallyOpen, d.onLoad, d.function);
        }
    }

    public record InsulatorFacts(String station, String name, String kp, String installationType, String track,
                                 String connectedTrack, List<String> switches) {
        static InsulatorFacts of(SectionInsulator i) {
            return new InsulatorFacts(i.station.name, i.name, Kp.format(i.kp), i.installationType, trackName(i.track),
                    trackName(i.connectedTrack), i.switches.stream().map(w -> w.code).toList());
        }
    }
}
