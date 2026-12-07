package com.alejandro.mtoexplorer.jobs;

import io.quarkus.scheduler.FailedExecution;
import io.quarkus.scheduler.SkippedExecution;
import io.quarkus.scheduler.SuccessfulExecution;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recuerda cómo acabó la última ejecución de cada tarea. El Scheduler publica un evento CDI al
 * terminar cada una ({@link SuccessfulExecution}, {@link FailedExecution}) o al saltarla
 * ({@link SkippedExecution}): basta con observarlos, como {@code MastersImported} en la fase 2.
 *
 * <p>Está en memoria: al reiniciar se olvida. Para un histórico de verdad se guardaría en la base de
 * datos, como la foto de calidad. {@link ConcurrentHashMap} porque las tareas terminan en hilos
 * distintos.
 */
@ApplicationScoped
public class JobMonitor {

    private static final Logger LOG = Logger.getLogger(JobMonitor.class);
    private final Map<String, JobRun> lastRuns = new ConcurrentHashMap<>();

    void onSuccess(@Observes SuccessfulExecution event) {
        record(event.getExecution().getTrigger().getId(), JobRun.Outcome.SUCCEEDED, null);
    }

    /**
     * Una tarea que falla no para el Scheduler: la siguiente vez se vuelve a ejecutar. Aquí, al log.
     */
    void onFailure(@Observes FailedExecution event) {
        String id = event.getExecution().getTrigger().getId();
        LOG.errorf(event.getException(), "La tarea %s ha fallado", id);
        record(id, JobRun.Outcome.FAILED, event.getException().getMessage());
    }

    void onSkip(@Observes SkippedExecution event) {
        record(event.triggerId, JobRun.Outcome.SKIPPED, event.getDetail());
    }

    public Optional<JobRun> lastRun(String identity) {
        return Optional.ofNullable(lastRuns.get(identity));
    }

    private void record(String identity, JobRun.Outcome outcome, String detail) {
        lastRuns.put(identity, new JobRun(Instant.now(), outcome, detail));
    }

}
