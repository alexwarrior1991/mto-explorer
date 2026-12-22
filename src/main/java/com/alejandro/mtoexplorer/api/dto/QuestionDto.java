package com.alejandro.mtoexplorer.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Una pregunta al asistente. {@code conversation} es opcional: sin él empieza una conversación nueva;
 * con el que devolvió la respuesta anterior, el asistente recuerda lo que se ha hablado. Es de quien la
 * empezó: con el id de otro usuario, empieza una nueva.
 */
public record QuestionDto(@Size(max = 100) String conversation,
                          @NotBlank @Size(max = 2000) String question) {
}
