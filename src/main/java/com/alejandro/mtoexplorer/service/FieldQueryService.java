package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.entity.Cantilever;
import com.alejandro.mtoexplorer.entity.Profile;
import com.alejandro.mtoexplorer.repository.CantileverRepository;
import com.alejandro.mtoexplorer.repository.ProfileRepository;
import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.CantileverMeasure;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.MeasureSearch;
import com.alejandro.mtoexplorer.repository.criteria.ProfileField;
import com.alejandro.mtoexplorer.repository.criteria.ProfileMeasure;
import com.alejandro.mtoexplorer.service.model.Breakdown;
import com.alejandro.mtoexplorer.service.model.Measured;
import com.alejandro.mtoexplorer.service.model.Page;
import io.quarkus.hibernate.reactive.panache.PanacheQuery;
import io.quarkus.hibernate.reactive.panache.common.WithSession;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Preguntas abiertas sobre perfiles y ménsulas: contar por un campo, buscar por el valor de un campo y
 * buscar por una medida. A diferencia de {@link ProfileService}, el paquete es opcional: sin él, se
 * pregunta por todos.
 */
@ApplicationScoped
public class FieldQueryService {

    private final ProfileRepository profiles;
    private final CantileverRepository cantilevers;
    private final SearchScope scope;

    FieldQueryService(ProfileRepository profiles, CantileverRepository cantilevers, SearchScope scope) {
        this.profiles = profiles;
        this.cantilevers = cantilevers;
        this.scope = scope;
    }

    /** Cuántos perfiles hay de cada valor de {@code by}, en un paquete, una vía o todos los paquetes. */
    @WithSession
    public Uni<Breakdown> countProfiles(ProfileField by, FieldSearch<ProfileField> search) {
        return scope.check(search)
                .chain(() -> profiles.countBy(by, search)).map(Breakdown::of)
                .chain(found -> scope.explainNone(found, found.total(), "perfiles", search, profiles::countBy));
    }

    @WithSession
    public Uni<Page<Profile>> profilesWith(FieldSearch<ProfileField> search, int page, int size) {
        PanacheQuery<Profile> query = profiles.searchBy(search);
        return scope.check(search)
                .chain(() -> query.page(page, size).list())
                .chain(items -> profiles.count(search).map(total -> new Page<>(items, page, size, total)))
                .chain(found -> scope.explainNone(found, found.total(), "perfiles", search, profiles::countBy));
    }

    /** El resumen (cuántos, mínimo, máximo y media) y los {@code size} primeros por valor. */
    @WithSession
    public Uni<Measured<Profile>> profilesByMeasure(MeasureSearch<ProfileMeasure> search, int size) {
        return scope.check(search.ep(), search.track())
                .chain(() -> profiles.summarize(search))
                .chain(summary -> profiles.searchBy(search).page(0, size).list()
                        .map(first -> new Measured<>(summary, first)));
    }

    /** Cuántas ménsulas hay de cada valor de {@code by}, en un paquete, una vía o todos los paquetes. */
    @WithSession
    public Uni<Breakdown> countCantilevers(CantileverField by, FieldSearch<CantileverField> search) {
        return scope.check(search)
                .chain(() -> cantilevers.countBy(by, search)).map(Breakdown::of)
                .chain(found -> scope.explainNone(found, found.total(), "ménsulas", search, cantilevers::countBy));
    }

    @WithSession
    public Uni<Page<Cantilever>> cantileversWith(FieldSearch<CantileverField> search, int page, int size) {
        PanacheQuery<Cantilever> query = cantilevers.searchBy(search);
        return scope.check(search)
                .chain(() -> query.page(page, size).list())
                .chain(items -> cantilevers.count(search).map(total -> new Page<>(items, page, size, total)))
                .chain(found -> scope.explainNone(found, found.total(), "ménsulas", search, cantilevers::countBy));
    }

    /** El resumen (cuántos, mínimo, máximo y media) y los {@code size} primeros por valor. */
    @WithSession
    public Uni<Measured<Cantilever>> cantileversByMeasure(MeasureSearch<CantileverMeasure> search, int size) {
        return scope.check(search.ep(), search.track())
                .chain(() -> cantilevers.summarize(search))
                .chain(summary -> cantilevers.searchBy(search).page(0, size).list()
                        .map(first -> new Measured<>(summary, first)));
    }
}
