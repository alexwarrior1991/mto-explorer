package com.alejandro.mtoexplorer.api.dto;

import java.util.List;

/**
 * La respuesta del equipo de agentes.
 *
 * @param conversation para seguir preguntando
 * @param question     lo que se ha entendido: si la pregunta se apoyaba en la anterior, completa
 * @param warning      por qué no fiarse del todo; null si lo que dice está en los datos
 * @param consulted    a quién se ha preguntado y qué, en orden; vacía si la pregunta no va de estos datos
 */
public record TeamAnswerDto(String conversation, String question, String answer, String warning,
                            List<ConsultedDto> consulted) {

    /** @param specialist PROFILES, SECTIONING o CATALOG */
    public record ConsultedDto(String specialist, String task) {
    }
}
