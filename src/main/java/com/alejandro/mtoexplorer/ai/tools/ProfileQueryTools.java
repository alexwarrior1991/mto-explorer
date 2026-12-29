package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Profile;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.MeasureSearch;
import com.alejandro.mtoexplorer.repository.criteria.ProfileField;
import com.alejandro.mtoexplorer.repository.criteria.ProfileMeasure;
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
 * Preguntas abiertas sobre perfiles, para el especialista en perfiles: cuántos hay de cada tipo, cuáles
 * tienen un valor y cuáles pasan de una medida. El paquete es opcional: sin él, son todos.
 */
@ApplicationScoped
public class ProfileQueryTools {

    private final FieldQueryService queries;

    ProfileQueryTools(FieldQueryService queries) {
        this.queries = queries;
    }

    @Tool("Cuenta perfiles (postes y pórticos) repartidos por un campo: tipo de poste, cimentación, vía, paquete… Sirve para comparar paquetes con by = EP. total son los perfiles, y uno con dos códigos (S/A|A/S) cuenta en los dos")
    public CountFacts countProfiles(
            @P("por qué campo se reparte el recuento") ProfileField by,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de la vía", required = false) String track,
            @P(value = "para contar solo los que tienen un valor: en qué campo", required = false) ProfileField where,
            @P(value = "el código o valor completo que tiene ese campo; (sin dato) para los que no lo tienen", required = false) String value) {
        required("by", by);
        FieldSearch<ProfileField> search = search(ep, track, where, value);
        return CountFacts.of(await(() -> queries.countProfiles(by, search)));
    }

    @Tool("Los perfiles que tienen un valor en un campo, por ejemplo un tipo de poste o un PROFILE_ID. Devuelve el total y los "
            + MAX_ROWS + " primeros, por paquete, vía y orden")
    public ProfileMatches profilesWith(
            @P("en qué campo se busca") ProfileField where,
            @P("el código o valor completo que tiene ese campo; (sin dato) para los que no lo tienen") String value,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de la vía", required = false) String track) {
        required("where", where);
        FieldSearch<ProfileField> search = search(ep, track, where, value);
        return ProfileMatches.of(await(() -> queries.profilesWith(search, 0, MAX_ROWS)));
    }

    @Tool("Los perfiles por una medida, por ejemplo los vanos (SPAN) de más de 60 m. Devuelve cuántos son, el mínimo, el máximo, la media y los "
            + MAX_ROWS + " primeros: de mayor a menor, o de menor a mayor si solo se da lessThan")
    public MeasureFacts<MeasuredProfile> profilesByMeasure(
            @P("qué medida: SPAN es el vano, en metros") ProfileMeasure measure,
            @P(value = "solo valores mayores que este, sin incluirlo", required = false) Double greaterThan,
            @P(value = "solo valores menores que este, sin incluirlo", required = false) Double lessThan,
            @P(value = "código del paquete; sin él, todos los paquetes", required = false) String ep,
            @P(value = "nombre exacto de la vía", required = false) String track) {
        MeasureSearch<ProfileMeasure> search = new MeasureSearch<>(blankToNull(code(ep)),
                blankToNull(track), required("measure", measure), greaterThan, lessThan);
        return MeasureFacts.of(await(() -> queries.profilesByMeasure(search, MAX_ROWS)),
                row -> MeasuredProfile.of(row, measure));
    }

    private static FieldSearch<ProfileField> search(String ep, String track, ProfileField where, String value) {
        return new FieldSearch<>(blankToNull(code(ep)), blankToNull(track), where, blankToNull(value));
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    /**
     * {@code total} son todos los que cumplen la búsqueda; {@code first}, como mucho {@link ToolSupport#MAX_ROWS}, y
     * {@code notShown}, cuántas filas faltan.
     */
    public record ProfileMatches(long total, long notShown, List<ProfileMatch> first) {
        static ProfileMatches of(Page<Profile> page) {
            return new ProfileMatches(page.total(), missing(page.total(), page.items()),
                    page.items().stream().map(ProfileMatch::of).toList());
        }
    }

    public record ProfileMatch(String ep, String track, int order, String profileId, String kp, String poleType) {
        static ProfileMatch of(Profile p) {
            return new ProfileMatch(p.track.executionPackage.code, p.track.name, p.sortOrder, p.profileId,
                    Kp.format(p.kp), p.poleType);
        }
    }

    public record MeasuredProfile(String ep, String track, int order, String profileId, String kp, Double value) {
        static MeasuredProfile of(Profile p, ProfileMeasure measure) {
            return new MeasuredProfile(p.track.executionPackage.code, p.track.name, p.sortOrder, p.profileId,
                    Kp.format(p.kp), measure.of(p));
        }
    }
}
