package com.alejandro.mtoexplorer.repository;

import com.alejandro.mtoexplorer.entity.SectionInsulator;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.InsulatorField;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.repository.support.FieldQueries;
import com.alejandro.mtoexplorer.repository.support.QueryFilter;
import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@ApplicationScoped
public class SectionInsulatorRepository implements PanacheRepository<SectionInsulator> {

    /**
     * Los alias que usa {@link InsulatorField}. {@code left join}: con un {@code join} a secas, los que no tienen
     * estación o vía desaparecerían del recuento.
     */
    private static final String FROM = "from SectionInsulator i join i.station s join s.executionPackage e "
            + "left join i.track t left join i.connectedTrack ct";

    /**
     * Los de un paquete, opcionalmente de una estación, con sus agujas: una sola consulta con
     * {@code left join fetch} de la colección {@code switches} (que se ordena por su {@code @OrderBy}).
     * Hibernate quita los aisladores repetidos que produce el join con la colección.
     */
    public Uni<List<SectionInsulator>> search(String ep, String station) {
        QueryFilter filter = QueryFilter.create()
                .where("e.code = :ep", "ep", ep)
                .where("s.name = :station", "station", station);
        return list("""
                select i from SectionInsulator i
                join fetch i.station s
                join fetch s.executionPackage e
                left join fetch i.track
                left join fetch i.connectedTrack
                left join fetch i.switches w
                left join fetch w.track
                where %s
                order by s.name, i.kp, i.name""".formatted(filter.hql()), filter.params());
    }

    /** Cuántas filas hay de cada valor de un campo, tal como está escrito. */
    public Uni<List<ValueCount>> countBy(InsulatorField by, FieldSearch<InsulatorField> search) {
        return getSession().chain(session -> FieldQueries.countBy(session, FROM, by,
                FieldQueries.filterEitherTrack(search)));
    }

    /**
     * Los que tienen un valor en un campo (o todos), con sus agujas, por paquete, estación y PK. Sin páginas:
     * con el {@code join fetch} de una colección, la base de datos no sabe cortar por aisladores (cortaría
     * por agujas). Son pocos (284 en el maestro real): quien llama se queda con los primeros.
     */
    public Uni<List<SectionInsulator>> searchBy(FieldSearch<InsulatorField> search) {
        QueryFilter filter = FieldQueries.filterEitherTrack(search);
        return list("""
                select i from SectionInsulator i
                join fetch i.station s
                join fetch s.executionPackage e
                left join fetch i.track t
                left join fetch i.connectedTrack ct
                left join fetch i.switches w
                left join fetch w.track%s
                order by e.code, s.name, i.kp, i.name""".formatted(FieldQueries.where("", filter)), filter.params());
    }
}
