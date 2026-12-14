package com.alejandro.mtoexplorer.api.dto;

/** La respuesta del asistente y la conversación a la que pertenece (para seguir preguntando). */
public record AnswerDto(String conversation, String answer) {
}
