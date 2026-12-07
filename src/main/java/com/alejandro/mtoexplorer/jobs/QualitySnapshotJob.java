package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.service.QualityHistoryService;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

/**
 * La foto diaria de calidad: cada mañana ({@code mto.jobs.quality-cron}, las 6:00 de Madrid) guarda
 * cuánto queda por revisar en cada paquete. Con eso se puede ver si un paquete mejora o empeora
 * (GET /api/quality/{ep}/history).
 *
 * <p>Es <b>reactiva</b>: devuelve {@code Uni<Void>}. El Scheduler la ejecuta en el event loop y se
 * suscribe al {@code Uni}; no hay ningún hilo esperando a la base de datos. Por eso no puede
 * bloquear (al revés que {@link MasterWatchJob}).
 *
 * <p>{@code cron} con sintaxis de Quartz: seis campos, el primero los segundos. {@code timeZone}:
 * las 6:00 de Madrid, sea cual sea la zona del servidor (en un contenedor suele ser UTC).
 */
@ApplicationScoped
public class QualitySnapshotJob {

    public static final String IDENTITY = "quality-snapshot";

    private static final Logger LOG = Logger.getLogger(QualitySnapshotJob.class);

    private final QualityHistoryService history;

    QualitySnapshotJob(QualityHistoryService history) {
        this.history = history;
    }

    @Scheduled(identity = IDENTITY,
            description = "Foto diaria de la calidad de cada paquete",
            cron = "{mto.jobs.quality-cron}",
            timeZone = "{mto.jobs.time-zone}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    Uni<Void> takeSnapshot() {
        return history.takeSnapshot()
                .invoke(saved -> {
                    if (saved.isEmpty()) {
                        LOG.warn("Foto de calidad: no hay datos importados, no se guarda nada");
                    } else {
                        LOG.infof("Foto de calidad: %d paquetes", saved.size());
                    }
                })
                .replaceWithVoid();
    }

}
