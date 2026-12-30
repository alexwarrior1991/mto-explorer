package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Track;
import com.alejandro.mtoexplorer.service.ExecutionPackageService;
import com.alejandro.mtoexplorer.service.QualityService;
import com.alejandro.mtoexplorer.service.model.EpOverview;
import com.alejandro.mtoexplorer.service.model.EpQuality;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.code;

/** Los paquetes de ejecución: cuáles hay, sus vías y cuánto queda por revisar en cada uno. */
@ApplicationScoped
public class PackageTools {

    private final ExecutionPackageService executionPackages;
    private final QualityService quality;

    PackageTools(ExecutionPackageService executionPackages, QualityService quality) {
        this.executionPackages = executionPackages;
        this.quality = quality;
    }

    @Tool("Lista todos los paquetes de ejecución (EP) con su nombre, si están habilitados y cuántas vías y perfiles tiene cada uno")
    public List<EpOverview> executionPackages() {
        return await(executionPackages::overview);
    }

    @Tool("Las vías de un paquete con las estaciones que recorre cada una. Sirve para saber el nombre exacto de una vía")
    public List<TrackFacts> tracks(@P("código del paquete, por ejemplo EP11A") String ep) {
        return await(() -> executionPackages.tracks(code(ep))).stream().map(TrackFacts::of).toList();
    }

    @Tool("Cuánto queda por revisar en un paquete: perfiles y ménsulas marcados REVISAR = SI y valores sin mapear (NO_RECONOCIDO)")
    public EpQuality quality(@P("código del paquete") String ep) {
        return await(() -> quality.ofExecutionPackage(code(ep)));
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    public record TrackFacts(String name, boolean enabled, List<String> stations) {
        static TrackFacts of(Track t) {
            return new TrackFacts(t.name, t.enabled, t.stations.stream().map(s -> s.name).toList());
        }
    }
}
