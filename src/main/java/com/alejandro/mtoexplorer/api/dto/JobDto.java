package com.alejandro.mtoexplorer.api.dto;

import java.time.Instant;

/**
 * Una tarea programada.
 *
 * @param lastRun null si no se ha ejecutado desde que arrancó la aplicación
 */
public record JobDto(String id, String description, Instant nextRun, boolean paused, LastRun lastRun) {

    /**
     * Cómo acabó la última ejecución: SUCCEEDED, FAILED o SKIPPED.
     */
    public record LastRun(Instant at, String outcome, String detail) {
    }
}