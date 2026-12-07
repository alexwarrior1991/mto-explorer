package com.alejandro.mtoexplorer.jobs;

import java.time.Instant;

/**
 * Cómo acabó una ejecución de una tarea.
 *
 * @param detail por qué se saltó o el mensaje del error; null si fue bien
 */
public record JobRun(Instant at, Outcome outcome, String detail) {

    public enum Outcome {
        SUCCEEDED, FAILED, SKIPPED
    }
}
