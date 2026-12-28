package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Profile;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.repository.criteria.ProfileSearch;
import com.alejandro.mtoexplorer.service.ProfileService;
import com.alejandro.mtoexplorer.service.model.Page;
import com.alejandro.mtoexplorer.service.model.ProfileDetail;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.MAX_ROWS;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.blankToNull;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.code;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.kp;

/** Un perfil con sus ménsulas, y la búsqueda de perfiles por vía y PK. */
@ApplicationScoped
public class ProfileTools {

    private final ProfileService profiles;

    ProfileTools(ProfileService profiles) {
        this.profiles = profiles;
    }

    @Tool("La ficha de un perfil (poste o pórtico): PK, estado, tipo de poste, ménsulas y seccionadores. Un perfil es un número de orden dentro de una vía")
    public ProfileFacts profile(@P("código del paquete") String ep,
                                @P("nombre exacto de la vía") String track,
                                @P("número de orden del perfil en la vía, empieza en 1") int order) {
        return ProfileFacts.of(await(() -> profiles.get(code(ep), track, order)));
    }

    @Tool("Busca perfiles de un paquete, opcionalmente de una vía, entre dos PK y solo los pendientes de revisar. Devuelve el total y los "
            + MAX_ROWS + " primeros, por vía y orden")
    public ProfileList profiles(@P("código del paquete") String ep,
                                @P(value = "nombre exacto de la vía", required = false) String track,
                                @P(value = "PK inicial, como 12+345", required = false) String kpFrom,
                                @P(value = "PK final, como 12+345", required = false) String kpTo,
                                @P(value = "true para solo los marcados REVISAR = SI", required = false) Boolean toReview) {
        ProfileSearch search = new ProfileSearch(code(ep), blankToNull(track), kp(kpFrom), kp(kpTo), toReview);
        return ProfileList.of(await(() -> profiles.search(search, 0, MAX_ROWS)));
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    public record ProfileFacts(String track, int order, String profileId, String kp, String status,
                               String poleType, String foundation, String sectioning, String anchorage,
                               boolean toReview, List<CantileverFacts> cantilevers, List<String> disconnectors) {
        static ProfileFacts of(ProfileDetail detail) {
            Profile p = detail.profile();
            return new ProfileFacts(p.track.name, p.sortOrder, p.profileId, Kp.format(p.kp), p.status, p.poleType,
                    p.foundation, p.sectioning, p.anchorage, p.toReview,
                    detail.cantilevers().stream()
                            .map(c -> new CantileverFacts(c.slot, c.type, c.stagger, c.toReview)).toList(),
                    detail.disconnectors().stream().map(d -> d.name).toList());
        }
    }

    public record CantileverFacts(int slot, String type, Double stagger, boolean toReview) {
    }

    /** {@code total} son todos los que cumplen la búsqueda; {@code first}, como mucho {@link ToolSupport#MAX_ROWS}. */
    public record ProfileList(long total, List<ProfileRow> first) {
        static ProfileList of(Page<Profile> page) {
            return new ProfileList(page.total(), page.items().stream()
                    .map(p -> new ProfileRow(p.track.name, p.sortOrder, p.profileId, Kp.format(p.kp), p.status,
                            p.toReview))
                    .toList());
        }
    }

    public record ProfileRow(String track, int order, String profileId, String kp, String status,
                             boolean toReview) {
    }
}
