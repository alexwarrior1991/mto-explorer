package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.InsulatorField;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;
import com.alejandro.mtoexplorer.service.SectioningService;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.blankToNull;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.code;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.required;

/**
 * Recuentos del seccionamiento, para el especialista en seccionamiento. Las listas ya las da
 * {@link SectioningTools}, pero un paquete tiene hasta 131 seccionadores y un modelo no sabe contar:
 * que cuente la base de datos.
 */
@ApplicationScoped
public class SectioningQueryTools {

    private final SectioningService sectioning;

    SectioningQueryTools(SectioningService sectioning) {
        this.sectioning = sectioning;
    }

    @Tool("Cuenta seccionadores repartidos por un campo: estación, vía que maniobran, función, posición normal (ABIERTO o CERRADO), si maniobran en carga (ON_LOAD, SI o NO) o paquete")
    public CountFacts countDisconnectors(
            @P("por qué campo se reparte el recuento") DisconnectorField by,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "para contar solo los que tienen un valor: en qué campo", required = false) DisconnectorField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        required("by", by);
        FieldSearch<DisconnectorField> search = search(ep, where, value);
        return CountFacts.of(await(() -> sectioning.countDisconnectors(by, search)));
    }

    @Tool("Cuenta aisladores de sección repartidos por un campo: estación, vía, tipo de instalación (TRACK_CONNECTION une dos vías, IN_TRACK está en medio de una) o paquete")
    public CountFacts countSectionInsulators(
            @P("por qué campo se reparte el recuento") InsulatorField by,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "para contar solo los que tienen un valor: en qué campo", required = false) InsulatorField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        required("by", by);
        FieldSearch<InsulatorField> search = search(ep, where, value);
        return CountFacts.of(await(() -> sectioning.countSectionInsulators(by, search)));
    }

    private static <F extends QueryField> FieldSearch<F> search(String ep, F where, String value) {
        return new FieldSearch<>(blankToNull(code(ep)), null, where, blankToNull(value));
    }
}
