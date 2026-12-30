package com.alejandro.mtoexplorer.repository;

import com.alejandro.mtoexplorer.entity.Disconnector;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.repository.support.FieldQueries;
import com.alejandro.mtoexplorer.repository.support.QueryFilter;
import io.quarkus.hibernate.reactive.panache.PanacheQuery;
import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@ApplicationScoped
public class DisconnectorRepository implements PanacheRepository<Disconnector> {

    /**
     * Los alias que usa {@link DisconnectorField}. {@code left join}: con un {@code join} a secas, los que no tienen
     * estación, vía o poste desaparecerían del recuento.
     */
    private static final String FROM = "from Disconnector d join d.executionPackage e "
            + "left join d.station s left join d.track t left join d.connectedTrack ct left join d.pole p";
    /** Lo mismo con todo cargado, para leer las filas y no solo contarlas. */
    private static final String FROM_FETCH = FROM.replace("join ", "join fetch ");

    /** Cómo se llama la "estación" de un seccionador que no tiene: como en el maestro. */
    public static final String NO_STATION = "SIN ESTACION";
    /** El tipo de poste de los que no están en ninguno. No es "sin dato": el maestro sí lo dice. */
    public static final String NO_POLE = "(sin poste)";

    /**
     * Los de un paquete con todo lo que enseña la API ya cargado. Las relaciones opcionales van con
     * {@code left join fetch}: con un {@code join} a secas, un seccionador sin estación o sin poste
     * desaparecería del resultado.
     */
    public Uni<List<Disconnector>> search(String ep, String station, String track) {
        QueryFilter filter = QueryFilter.create()
                .where("e.code = :ep", "ep", ep)
                .where("coalesce(s.name, '" + NO_STATION + "') = :station", "station", station)
                .where("(t.name = :track or ct.name = :track)", "track", track);
        return list("""
                select d from Disconnector d
                join fetch d.executionPackage e
                left join fetch d.station s
                left join fetch d.track t
                left join fetch d.connectedTrack ct
                left join fetch d.pole p
                left join fetch p.track
                where %s
                order by coalesce(s.name, '%s'), d.name""".formatted(filter.hql(), NO_STATION), filter.params());
    }

    /** Cuántas filas hay de cada valor de un campo, tal como está escrito. */
    public Uni<List<ValueCount>> countBy(DisconnectorField by, FieldSearch<DisconnectorField> search) {
        return getSession().chain(session -> FieldQueries.countBy(session, FROM, by,
                FieldQueries.filterEitherTrack(search)));
    }

    /** Los que tienen un valor en un campo (o todos), por paquete, estación y nombre. */
    public PanacheQuery<Disconnector> searchBy(FieldSearch<DisconnectorField> search) {
        QueryFilter filter = FieldQueries.filterEitherTrack(search);
        return find(FieldQueries.where(FROM_FETCH, filter)
                + " order by e.code, coalesce(s.name, '" + NO_STATION + "'), d.name", filter.params());
    }

    public Uni<Long> count(FieldSearch<DisconnectorField> search) {
        QueryFilter filter = FieldQueries.filterEitherTrack(search);
        return count(FieldQueries.where(FROM, filter), filter.params());
    }
}
