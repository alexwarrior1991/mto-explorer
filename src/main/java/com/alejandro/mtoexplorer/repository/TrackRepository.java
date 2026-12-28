package com.alejandro.mtoexplorer.repository;

import com.alejandro.mtoexplorer.entity.Track;
import com.alejandro.mtoexplorer.repository.support.QueryFilter;
import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@ApplicationScoped
public class TrackRepository implements PanacheRepository<Track> {

    /**
     * Las vías de un paquete con sus estaciones, en una sola consulta: {@code left join fetch} de la
     * colección {@code @ManyToMany} (left, porque hay vías sin estaciones). Sin el fetch, leer
     * {@code track.stations} fallaría; con {@code Mutiny.fetch} por vía serían N consultas más.
     */
    public Uni<List<Track>> listByEp(String ep) {
        return list("""
                select t from Track t
                join fetch t.executionPackage e
                left join fetch t.stations
                where e.code = ?1
                order by t.name""", ep);
    }

    public Uni<Long> countByEp(String ep) {
        return count("executionPackage.code", ep);
    }

    /** Si existe una vía con ese nombre, en el paquete {@code ep} o en cualquiera si es null. */
    public Uni<Boolean> exists(String ep, String track) {
        QueryFilter filter = QueryFilter.create()
                .where("executionPackage.code = :ep", "ep", ep)
                .where("name = :track", "track", track);
        return count(filter.hql(), filter.params()).map(found -> found > 0);
    }
}
