package com.alejandro.mtoexplorer.ai;

import java.time.Duration;

/**
 * El modelo ha fallado varias veces seguidas y no se le pregunta durante un rato (el circuito está
 * abierto). La pregunta no ha llegado a él. Pasado {@link #retryAfter()} se vuelve a intentar solo.
 */
public class AssistantPausedException extends RuntimeException {

    private final Duration retryAfter;

    public AssistantPausedException(AiProvider provider, String model, Duration retryAfter, Throwable cause) {
        super("El asistente ha fallado varias veces seguidas (" + provider.configName() + ", modelo " + model
                + ") y no se le pregunta durante " + retryAfter.toSeconds() + " s. " + provider.hint(model), cause);
        this.retryAfter = retryAfter;
    }

    /** Cuánto queda, como mucho, para que el circuito deje pasar otra pregunta: {@code Retry-After}. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
