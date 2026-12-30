package com.alejandro.mtoexplorer.ai.team;

/**
 * Lo último que se ha hablado en una conversación: una pregunta y su respuesta. La pregunta es la completa, no
 * la que se escribió: "¿y en EP5?" detrás de "¿y en TRACK 2?" no diría nada.
 */
public record Turn(String question, String answer) {

    /** En caracteres. Es para entender la pregunta siguiente, no para contestarla: los datos se consultan otra vez. */
    static final int MAX_ANSWER = 1_000;

    /** La conversación acaba de empezar. No es un null: en un flujo, un parámetro que falta es una excepción. */
    static final Turn NONE = new Turn("", "");

    public Turn {
        if (answer.length() > MAX_ANSWER) {
            answer = answer.substring(0, MAX_ANSWER) + "… (sigue)";
        }
    }
}
