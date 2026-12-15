package com.alejandro.mtoexplorer.ai;

import java.time.Duration;

/**
 * El modelo ya está contestando todas las preguntas que puede a la vez ({@code mto.ai.max-concurrent}):
 * esta no ha llegado a él. No es un fallo; se puede repetir en unos segundos.
 */
public class AssistantBusyException extends RuntimeException {

    private final Duration retryAfter;

    public AssistantBusyException(Duration retryAfter, Throwable cause) {
        super("El asistente está contestando otra pregunta. Prueba dentro de " + retryAfter.toSeconds() + " s.", cause);
        this.retryAfter = retryAfter;
    }

    /** Cuándo tiene sentido volver a preguntar: la cabecera {@code Retry-After}. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
