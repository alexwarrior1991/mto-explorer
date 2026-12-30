package com.alejandro.mtoexplorer.repository.support;

import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.MeasureSearch;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;
import com.alejandro.mtoexplorer.repository.projection.MeasureSummary;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import io.smallrye.mutiny.Uni;
import org.hibernate.reactive.mutiny.Mutiny;

import java.util.List;

/**
 * Contar por un campo, buscar por su valor y resumir una medida: lo mismo para perfiles, ménsulas,
 * seccionadores y aisladores. Cada repositorio pone su {@code from}, en el que {@code e} es el paquete
 * y {@code t} la vía. Cuenta la base de datos: las filas no viajan a la aplicación.
 */
public final class FieldQueries {

    private FieldQueries() {
    }

    public static QueryFilter filter(FieldSearch<?> search) {
        QueryFilter filter = scope(search.ep(), search.track());
        return search.field() == null ? filter : filter.matches(search.field().hql(), "value", search.value());
    }

    public static QueryFilter filter(MeasureSearch<?> search) {
        String measure = search.measure().hql();
        return scope(search.ep(), search.track())
                .where(measure + " is not null")
                .where(measure + " > :greaterThan", "greaterThan", search.greaterThan())
                .where(measure + " < :lessThan", "lessThan", search.lessThan());
    }

    /** {@code from} con las condiciones del filtro, si tiene alguna. */
    public static String where(String from, QueryFilter filter) {
        return filter.isEmpty() ? from : from + " where " + filter.hql();
    }

    /**
     * Como {@link #filter(FieldSearch)}, para lo que puede tocar dos vías ({@code t} y {@code ct}, la
     * conectada): {@code track} vale por cualquiera de las dos.
     */
    public static QueryFilter filterEitherTrack(FieldSearch<?> search) {
        return filter(new FieldSearch<>(search.ep(), null, search.field(), search.value()))
                .where("(t.name = :track or ct.name = :track)", "track", search.track());
    }

    /** Cuántas filas hay de cada valor de {@code by}, tal como está escrito en la celda. */
    public static Uni<List<ValueCount>> countBy(Mutiny.Session session, String from, QueryField by,
                                                FieldSearch<?> search) {
        return countBy(session, from, by, filter(search));
    }

    public static Uni<List<ValueCount>> countBy(Mutiny.Session session, String from, QueryField by,
                                                QueryFilter filter) {
        return list(session, ValueCount.class, filter, """
                select new com.alejandro.mtoexplorer.repository.projection.ValueCount(
                    coalesce(%1$s, '%2$s'), count(*))
                %3$s group by %1$s"""
                .formatted(by.hql(), ValueCount.NO_VALUE, where(from, filter)));
    }

    /** Las filas sin la medida no entran: el filtro las quita. */
    public static Uni<MeasureSummary> summarize(Mutiny.Session session, String from, MeasureSearch<?> search) {
        QueryFilter filter = filter(search);
        return list(session, MeasureSummary.class, filter, """
                select new com.alejandro.mtoexplorer.repository.projection.MeasureSummary(
                    count(*), min(%1$s), max(%1$s), avg(%1$s))
                %2$s""".formatted(search.measure().hql(), where(from, filter))).map(List::getFirst);
    }

    private static QueryFilter scope(String ep, String track) {
        return QueryFilter.create().where("e.code = :ep", "ep", ep).where("t.name = :track", "track", track);
    }

    private static <T> Uni<List<T>> list(Mutiny.Session session, Class<T> type, QueryFilter filter, String hql) {
        Mutiny.SelectionQuery<T> query = session.createSelectionQuery(hql, type);
        filter.params().forEach(query::setParameter);
        return query.getResultList();
    }
}
