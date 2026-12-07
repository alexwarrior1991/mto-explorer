package com.alejandro.mtoexplorer.jobs;

import java.time.Instant;

/**
 * Una tarea programada: cuándo le toca, si está en pausa y cómo acabó la última vez.
 *
 * <p>No lleva {@code Trigger.getPreviousFireTime()}: en un cron, el Scheduler lo inicia con la hora
 * de arranque, y parecería que la tarea se ha ejecutado sin haberlo hecho. Lo que de verdad pasó lo
 * dice {@code lastRun}, que viene de los eventos ({@link JobMonitor}).
 *
 * @param nextFireTime null si está en pausa
 * @param lastRun      null si no se ha ejecutado desde que arrancó la aplicación
 */
public record JobStatus(String identity, String description, Instant nextFireTime, boolean paused,
                        JobRun lastRun) {
}
