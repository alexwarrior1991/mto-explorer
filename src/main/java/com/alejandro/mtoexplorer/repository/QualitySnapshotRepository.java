package com.alejandro.mtoexplorer.repository;

import com.alejandro.mtoexplorer.entity.QualitySnapshot;
import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import io.quarkus.panache.common.Sort;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDate;
import java.util.List;

@ApplicationScoped
public class QualitySnapshotRepository implements PanacheRepository<QualitySnapshot> {

    /**
     * Borra las fotos de ese día (de todos los paquetes). Devuelve cuántas había.
     */
    public Uni<Long> deleteDay(LocalDate date) {
        return delete("snapshotDate", date);
    }

    /**
     * Las fotos de un paquete desde esa fecha, de la más antigua a la más reciente.
     */
    public Uni<List<QualitySnapshot>> history(String ep, LocalDate from) {
        return find("ep = ?1 and snapshotDate >= ?2", Sort.ascending("snapshotDate"), ep, from).list();
    }
}
