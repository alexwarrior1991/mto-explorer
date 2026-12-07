package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import com.alejandro.mtoexplorer.entity.QualitySnapshot;
import com.alejandro.mtoexplorer.repository.QualitySnapshotRepository;
import com.alejandro.mtoexplorer.service.model.EpQuality;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.hibernate.reactive.panache.common.WithSession;
import io.quarkus.hibernate.reactive.panache.common.WithTransaction;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * El histórico de la calidad: una foto por paquete y día de lo que da {@link QualityService}.
 * La saca cada mañana {@code QualitySnapshotJob}, y a mano {@code POST /api/quality/snapshots}.
 */
@ApplicationScoped
public class QualityHistoryService {

    private final QualityService quality;
    private final QualitySnapshotRepository snapshots;
    /**
     * El reloj en la zona de mto.jobs.time-zone: "hoy" es el día de Madrid, no el del servidor.
     */
    private final Clock clock;

    QualityHistoryService(QualityService quality, QualitySnapshotRepository snapshots, ExplorerConfig config) {
        this.quality = quality;
        this.snapshots = snapshots;
        this.clock = Clock.system(config.jobs().timeZone());
    }

    /**
     * La foto de hoy: la calidad de cada paquete, guardada con la fecha de hoy. Si ya había una de
     * hoy, la sustituye (se borra y se escribe en la misma transacción: nunca queda el día a medias).
     *
     * <p>La calidad sale de {@link QualityService#perExecutionPackage()}, que está cacheada; la caché
     * se vacía al importar, así que es la de los datos actuales. Su {@code @WithSession} usa la
     * sesión de esta transacción en vez de abrir otra.
     *
     * <p>Sin datos (la base de datos vacía, o el arranque todavía importando) no toca nada y devuelve
     * una lista vacía: si borrara antes de mirar, dejaría el día sin la foto que ya tenía.
     */
    @WithTransaction
    public Uni<List<QualitySnapshot>> takeSnapshot() {
        LocalDate today = LocalDate.now(clock);
        Instant now = clock.instant();
        return quality.perExecutionPackage()
                .map(all -> all.stream().map(q -> snapshot(today, now, q)).toList())
                .call(list -> list.isEmpty() ? Uni.createFrom().voidItem() : replaceDay(today, list));
    }

    private Uni<Void> replaceDay(LocalDate day, List<QualitySnapshot> list) {
        return snapshots.deleteDay(day).chain(() -> persistAll(list));
    }

    /**
     * Las fotos de un paquete de los últimos {@code days} días, de la más antigua a la más reciente.
     */
    @WithSession
    public Uni<List<QualitySnapshot>> history(String ep, int days) {
        return snapshots.history(ep, LocalDate.now(clock).minusDays(days - 1L));
    }

    private Uni<Void> persistAll(List<QualitySnapshot> list) {
        return Panache.getSession().chain(session -> session.persistAll(list.toArray()));
    }

    private static QualitySnapshot snapshot(LocalDate date, Instant takenAt, EpQuality q) {
        QualitySnapshot s = new QualitySnapshot();
        s.snapshotDate = date;
        s.takenAt = takenAt;
        s.ep = q.ep();
        s.profiles = q.profiles();
        s.profilesToReview = q.profilesToReview();
        s.cantilevers = q.cantilevers();
        s.cantileversToReview = q.cantileversToReview();
        s.unrecognized = q.unrecognized();
        return s;
    }
}