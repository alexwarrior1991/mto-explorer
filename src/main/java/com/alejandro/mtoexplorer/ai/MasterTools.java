package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.entity.Disconnector;
import com.alejandro.mtoexplorer.entity.Profile;
import com.alejandro.mtoexplorer.entity.SectionInsulator;
import com.alejandro.mtoexplorer.entity.Track;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.repository.DisconnectorRepository;
import com.alejandro.mtoexplorer.repository.criteria.ProfileSearch;
import com.alejandro.mtoexplorer.service.ExecutionPackageService;
import com.alejandro.mtoexplorer.service.ProfileService;
import com.alejandro.mtoexplorer.service.QualityService;
import com.alejandro.mtoexplorer.service.SectioningService;
import com.alejandro.mtoexplorer.service.model.EpOverview;
import com.alejandro.mtoexplorer.service.model.EpQuality;
import com.alejandro.mtoexplorer.service.model.Page;
import com.alejandro.mtoexplorer.service.model.ProfileDetail;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Lo que el modelo puede consultar. Cada {@code @Tool} es una función que el modelo ve por su nombre,
 * su descripción y sus parámetros ({@code @P}); cuando la necesita, pide ejecutarla con unos
 * argumentos y recibe lo que devuelve, en JSON. La descripción es lo único que el modelo sabe de la
 * herramienta: decide con ella cuándo llamarla.
 *
 * <p>Es la misma capa que {@code api/} y {@code grpc/}: sin lógica, llama a los servicios y devuelve
 * records planos. Nunca entidades: el modelo recibe JSON, y una entidad con relaciones LAZY no se
 * puede serializar (y llevaría campos que el modelo no necesita y que gastan contexto).
 *
 * <p><b>Hilos.</b> Las herramientas son bloqueantes: se ejecutan en el hilo que llamó al asistente,
 * un worker (ver {@code AssistantResource}). Los servicios son reactivos, así que cada una espera su
 * {@code Uni} con {@link VertxContextSupport#subscribeAndAwait}, como la importación: abre un contexto
 * de Vert.x para la sesión de Hibernate Reactive y bloquea el worker, nunca el event loop.
 *
 * <p><b>Errores.</b> Una excepción (el paquete no existe, un PK mal escrito) no rompe la petición:
 * su mensaje vuelve al modelo como resultado de la herramienta, y el modelo se lo cuenta al usuario.
 */
@ApplicationScoped
public class MasterTools {

    /** Cuántos perfiles devuelve como mucho una búsqueda: cada uno gasta contexto del modelo. */
    static final int MAX_PROFILES = 30;

    private final ExecutionPackageService executionPackages;
    private final QualityService quality;
    private final ProfileService profiles;
    private final SectioningService sectioning;

    MasterTools(ExecutionPackageService executionPackages, QualityService quality, ProfileService profiles,
                SectioningService sectioning) {
        this.executionPackages = executionPackages;
        this.quality = quality;
        this.profiles = profiles;
        this.sectioning = sectioning;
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

    @Tool("La ficha de un perfil (poste o pórtico): PK, estado, tipo de poste, ménsulas y seccionadores. Un perfil es un número de orden dentro de una vía")
    public ProfileFacts profile(@P("código del paquete") String ep,
                                @P("nombre exacto de la vía") String track,
                                @P("número de orden del perfil en la vía, empieza en 1") int order) {
        return ProfileFacts.of(await(() -> profiles.get(code(ep), track, order)));
    }

    @Tool("Busca perfiles de un paquete, opcionalmente de una vía, entre dos PK y solo los pendientes de revisar. Devuelve el total y los "
            + MAX_PROFILES + " primeros, por vía y orden")
    public ProfileList profiles(@P("código del paquete") String ep,
                                @P(value = "nombre exacto de la vía", required = false) String track,
                                @P(value = "PK inicial, como 12+345", required = false) String kpFrom,
                                @P(value = "PK final, como 12+345", required = false) String kpTo,
                                @P(value = "true para solo los marcados REVISAR = SI", required = false) Boolean toReview) {
        ProfileSearch search = new ProfileSearch(code(ep), blankToNull(track), kp(kpFrom), kp(kpTo), toReview);
        return ProfileList.of(await(() -> profiles.search(search, 0, MAX_PROFILES)));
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

    public record TrackFacts(String name, boolean enabled, List<String> stations) {
        static TrackFacts of(Track t) {
            return new TrackFacts(t.name, t.enabled, t.stations.stream().map(s -> s.name).toList());
        }
    }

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

    /** {@code total} son todos los que cumplen la búsqueda; {@code first}, como mucho {@link #MAX_PROFILES}. */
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

    // --- Ayudas -----------------------------------------------------------------------------------

    /** Los modelos pequeños escriben "ep11a" o " EP11A": los códigos van en mayúsculas y sin espacios. */
    private static String code(String ep) {
        return ep == null ? null : ep.strip().toUpperCase(Locale.ROOT);
    }

    /** Un parámetro opcional que el modelo no quiere usar puede llegar como null o como "". */
    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static Double kp(String text) {
        String value = blankToNull(text);
        return value == null ? null : Kp.parse(value);
    }

    /** El nombre de una vía opcional. No puede llamarse name(): dentro de los records lo tapa su name(). */
    private static String trackName(Track track) {
        return track == null ? null : track.name;
    }

    /** Espera un {@code Uni} desde el worker: ver la nota de hilos de la clase. */
    private static <T> T await(Supplier<Uni<T>> work) {
        try {
            return VertxContextSupport.subscribeAndAwait(work);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
