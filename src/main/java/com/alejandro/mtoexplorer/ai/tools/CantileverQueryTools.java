package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Cantilever;
import com.alejandro.mtoexplorer.entity.Profile;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.CantileverMeasure;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.MeasureSearch;
import com.alejandro.mtoexplorer.service.FieldQueryService;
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

/**
 * Preguntas abiertas sobre ménsulas, para el especialista en perfiles. Son las mismas tres de
 * {@link ProfileQueryTools}: contar, buscar por un valor y buscar por una medida.
 */
@ApplicationScoped
public class CantileverQueryTools {

    private final FieldQueryService queries;

    CantileverQueryTools(FieldQueryService queries) {
        this.queries = queries;
    }

    @Tool("Cuenta ménsulas repartidas por un campo: tipo, tipo de brazo, vía o paquete. Para saber qué paquete tiene más ménsulas de un tipo: by = EP, where = TYPE y el tipo en value")
    public CountFacts countCantilevers(
            @P("por qué campo se reparte el recuento") CantileverField by,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de la vía", required = false) String track,
            @P(value = "para contar solo las que tienen un valor: en qué campo", required = false) CantileverField where,
            @P(value = "el valor exacto que tiene ese campo; (sin dato) para las que no lo tienen", required = false) String value) {
        required("by", by);
        FieldSearch<CantileverField> search = search(ep, track, where, value);
        return CountFacts.of(await(() -> queries.countCantilevers(by, search)));
    }

    @Tool("Las ménsulas que tienen un valor en un campo, por ejemplo un tipo, con el perfil del que cuelgan. Para las de un poste: where = PROFILE_ID. Devuelve el total y las "
            + MAX_ROWS + " primeras, por paquete, vía y orden")
    public CantileverMatches cantileversWith(
            @P("en qué campo se busca") CantileverField where,
            @P("el valor exacto que tiene ese campo; (sin dato) para las que no lo tienen") String value,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de la vía", required = false) String track) {
        required("where", where);
        FieldSearch<CantileverField> search = search(ep, track, where, value);
        return CantileverMatches.of(await(() -> queries.cantileversWith(search, 0, MAX_ROWS)));
    }

    @Tool("Las ménsulas por una medida, por ejemplo el descentramiento (STAGGER). Devuelve cuántas son, el mínimo, el máximo, la media y las "
            + MAX_ROWS + " primeras: de mayor a menor, o de menor a mayor si solo se da lessThan")
    public MeasureFacts<MeasuredCantilever> cantileversByMeasure(
            @P("qué medida: STAGGER es el descentramiento, que puede ser negativo; CW_HEIGHT, la altura del hilo de contacto") CantileverMeasure measure,
            @P(value = "solo valores mayores que este, sin incluirlo", required = false) Double greaterThan,
            @P(value = "solo valores menores que este, sin incluirlo", required = false) Double lessThan,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de la vía", required = false) String track) {
        MeasureSearch<CantileverMeasure> search = new MeasureSearch<>(blankToNull(code(ep)),
                blankToNull(track), required("measure", measure), greaterThan, lessThan);
        return MeasureFacts.of(await(() -> queries.cantileversByMeasure(search, MAX_ROWS)),
                row -> MeasuredCantilever.of(row, measure));
    }

    private static FieldSearch<CantileverField> search(String ep, String track, CantileverField where, String value) {
        return new FieldSearch<>(blankToNull(code(ep)), blankToNull(track), where, blankToNull(value));
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    /**
     * {@code total} son todas las que cumplen la búsqueda; {@code first}, como mucho {@link ToolSupport#MAX_ROWS}, y
     * {@code notShown}, cuántas filas faltan.
     */
    public record CantileverMatches(long total, long notShown, List<CantileverMatch> first) {
        static CantileverMatches of(Page<Cantilever> page) {
            return new CantileverMatches(page.total(), missing(page.total(), page.items()),
                    page.items().stream().map(CantileverMatch::of).toList());
        }
    }

    /** {@code order} y {@code profileId} son los del perfil del que cuelga. */
    public record CantileverMatch(String ep, String track, int order, String profileId, String kp, int slot,
                                  String type) {
        static CantileverMatch of(Cantilever c) {
            Profile p = c.profile;
            return new CantileverMatch(p.track.executionPackage.code, p.track.name, p.sortOrder, p.profileId,
                    Kp.format(p.kp), c.slot, c.type);
        }
    }

    public record MeasuredCantilever(String ep, String track, int order, String profileId, int slot, String type,
                                     Double value) {
        static MeasuredCantilever of(Cantilever c, CantileverMeasure measure) {
            Profile p = c.profile;
            return new MeasuredCantilever(p.track.executionPackage.code, p.track.name, p.sortOrder, p.profileId,
                    c.slot, c.type, measure.of(c));
        }
    }
}
