package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Cómo entiende el {@link Interpreter} una pregunta que sigue a otras.
 *
 * @param dependsOnPrevious si no se entiende sin lo anterior. Se escribe antes que {@code question}: Ollama hace
 *                          escribir los campos por orden alfabético
 * @param question          la pregunta completa. Si se entendía sola, no se usa
 */
public record Interpretation(@JsonProperty(required = true) boolean dependsOnPrevious,
                             @JsonProperty(required = true) String question) {
}
