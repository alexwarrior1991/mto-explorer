package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Comparator;
import java.util.List;

/**
 * Las tareas programadas vistas desde fuera: listarlas, pausarlas y reanudarlas. Usa el
 * {@link Scheduler}, el bean de Quarkus que las ejecuta; cada tarea se identifica por el
 * {@code identity} de su {@code @Scheduled}.
 *
 * <p>Una tarea apagada con "off" no está programada: no aparece en la lista.
 */
@ApplicationScoped
public class JobControl {

    private final Scheduler scheduler;
    private final JobMonitor monitor;

    public JobControl(Scheduler scheduler, JobMonitor monitor) {
        this.scheduler = scheduler;
        this.monitor = monitor;
    }

    public List<JobStatus> list(){
        return scheduler.getScheduledJobs().stream()
                .map(this::status)
                .sorted(Comparator.comparing(JobStatus::identity))
                .toList();
    }

    public JobStatus get(String identity) {
        return status(trigger(identity));
    }

    /**
     * Pausada, el Scheduler no la ejecuta hasta que se reanude. Una pausa no sobrevive a un reinicio.
     */
    public JobStatus pause(String identity) {
        trigger(identity);
        scheduler.pause(identity);
        return get(identity);
    }

    public JobStatus resume(String identity) {
        trigger(identity);
        scheduler.resume(identity);
        return get(identity);
    }

    private Trigger trigger(String identity) {
        Trigger trigger = scheduler.getScheduledJob(identity);
        if (trigger == null) {
            throw new ResourceNotFoundException("la tarea", identity);
        }
        return trigger;
    }

    private JobStatus status(Trigger trigger) {
        String id = trigger.getId();
        boolean paused = scheduler.isPaused(id);
        return new JobStatus(id, trigger.getDescription(), paused ? null : trigger.getNextFireTime(), paused,
                monitor.lastRun(id).orElse(null));
    }
}
