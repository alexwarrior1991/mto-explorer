package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.entity.Disconnector;
import com.alejandro.mtoexplorer.entity.SectionInsulator;
import com.alejandro.mtoexplorer.repository.DisconnectorRepository;
import com.alejandro.mtoexplorer.repository.SectionInsulatorRepository;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.InsulatorField;
import com.alejandro.mtoexplorer.service.model.Breakdown;
import com.alejandro.mtoexplorer.service.model.Page;
import io.quarkus.hibernate.reactive.panache.common.WithSession;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

/** El seccionamiento de un paquete: seccionadores y aisladores de sección con sus agujas. */
@ApplicationScoped
public class SectioningService {

    private final DisconnectorRepository disconnectors;
    private final SectionInsulatorRepository insulators;
    private final SearchScope scope;

    SectioningService(DisconnectorRepository disconnectors, SectionInsulatorRepository insulators, SearchScope scope) {
        this.disconnectors = disconnectors;
        this.insulators = insulators;
        this.scope = scope;
    }

    /** {@code station} puede ser "SIN ESTACION", como en el maestro. */
    @WithSession
    public Uni<List<Disconnector>> disconnectors(String ep, String station, String track) {
        return disconnectors.search(ep, station, track);
    }

    /** Los aisladores con sus agujas ya cargadas ({@code insulator.switches}). */
    @WithSession
    public Uni<List<SectionInsulator>> sectionInsulators(String ep, String station) {
        return insulators.search(ep, station);
    }

    /** Cuántos seccionadores hay de cada valor de {@code by}, en un paquete o en todos. */
    @WithSession
    public Uni<Breakdown> countDisconnectors(DisconnectorField by, FieldSearch<DisconnectorField> search) {
        return scope.check(search)
                .chain(() -> disconnectors.countBy(by, search)).map(Breakdown::of)
                .chain(found -> scope.explainNone(found, found.total(), "seccionadores", search, disconnectors::countBy));
    }

    @WithSession
    public Uni<Breakdown> countSectionInsulators(InsulatorField by, FieldSearch<InsulatorField> search) {
        return scope.check(search)
                .chain(() -> insulators.countBy(by, search)).map(Breakdown::of)
                .chain(found -> scope.explainNone(found, found.total(), "aisladores", search, insulators::countBy));
    }

    /** Los seccionadores que tienen un valor en un campo, o todos, por páginas. */
    @WithSession
    public Uni<Page<Disconnector>> disconnectorsWith(FieldSearch<DisconnectorField> search, int page, int size) {
        return scope.check(search)
                .chain(() -> disconnectors.searchBy(search).page(page, size).list())
                .chain(items -> disconnectors.count(search).map(total -> new Page<>(items, page, size, total)))
                .chain(found -> scope.explainNone(found, found.total(), "seccionadores", search, disconnectors::countBy));
    }

    /** Los {@code size} primeros aisladores que tienen un valor en un campo, o todos, con sus agujas. */
    @WithSession
    public Uni<Page<SectionInsulator>> sectionInsulatorsWith(FieldSearch<InsulatorField> search, int size) {
        return scope.check(search)
                .chain(() -> insulators.searchBy(search))
                .map(all -> new Page<>(all.stream().limit(size).toList(), 0, size, all.size()))
                .chain(found -> scope.explainNone(found, found.total(), "aisladores", search, insulators::countBy));
    }
}
