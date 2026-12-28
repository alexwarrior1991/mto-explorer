package com.alejandro.mtoexplorer.repository;

import com.alejandro.mtoexplorer.entity.Cantilever;
import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.CantileverMeasure;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.MeasureSearch;
import com.alejandro.mtoexplorer.repository.projection.EpCount;
import com.alejandro.mtoexplorer.repository.projection.MeasureSummary;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.repository.support.FieldQueries;
import com.alejandro.mtoexplorer.repository.support.QueryFilter;
import io.quarkus.hibernate.reactive.panache.PanacheQuery;
import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@ApplicationScoped
public class CantileverRepository implements PanacheRepository<Cantilever> {

    /** Los alias que usan {@link CantileverField} y {@link CantileverMeasure}. */
    private static final String FROM =
            "from Cantilever c join c.profile p join p.track t join t.executionPackage e";
    /** Lo mismo con la vía y el paquete ya cargados, para leer las filas y no solo contarlas. */
    private static final String FROM_FETCH = FROM.replace("join ", "join fetch ");
    private static final String ORDER = "e.code, t.name, p.sortOrder, c.slot";

    /** Por paquete: ménsulas y ménsulas marcadas REVISAR. */
    public Uni<List<EpCount>> countPerEp() {
        return getSession().chain(session -> session.createSelectionQuery("""
                        select new com.alejandro.mtoexplorer.repository.projection.EpCount(
                            e.code, count(c), sum(case when c.toReview then 1 else 0 end))
                        from Cantilever c join c.profile p join p.track t join t.executionPackage e
                        group by e.code""", EpCount.class)
                .getResultList());
    }

    /** Cuántas filas hay de cada valor de un campo, tal como está escrito. */
    public Uni<List<ValueCount>> countBy(CantileverField by, FieldSearch<CantileverField> search) {
        return getSession().chain(session -> FieldQueries.countBy(session, FROM, by, search));
    }

    /** Las que tienen un valor en un campo, por paquete, vía y orden. */
    public PanacheQuery<Cantilever> searchBy(FieldSearch<CantileverField> search) {
        return query(FieldQueries.filter(search), ORDER);
    }

    public Uni<Long> count(FieldSearch<CantileverField> search) {
        QueryFilter filter = FieldQueries.filter(search);
        return count(FieldQueries.where(FROM, filter), filter.params());
    }

    /** Las que tienen una medida entre dos límites, por su valor ({@link MeasureSearch#smallestFirst}). */
    public PanacheQuery<Cantilever> searchBy(MeasureSearch<CantileverMeasure> search) {
        String direction = search.smallestFirst() ? " asc, " : " desc, ";
        return query(FieldQueries.filter(search), search.measure().hql() + direction + ORDER);
    }

    public Uni<MeasureSummary> summarize(MeasureSearch<CantileverMeasure> search) {
        return getSession().chain(session -> FieldQueries.summarize(session, FROM, search));
    }

    private PanacheQuery<Cantilever> query(QueryFilter filter, String order) {
        return find(FieldQueries.where(FROM_FETCH, filter) + " order by " + order, filter.params());
    }
}
