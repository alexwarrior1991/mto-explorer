package com.alejandro.mtoexplorer.ai.team;

/**
 * Lo que recibe un especialista. Lo prepara {@link TeamWorkflow.NextTask}.
 *
 * @param task lo que se le pide
 * @param text lo que ve: el encargo y, si es encadenado, lo que han averiguado los anteriores
 */
public record Briefing(Specialist specialist, String task, String text) {

    /** Un encargo que se contesta solo: ni la pregunta ni los demás encargos. */
    static Briefing of(Specialist specialist, String task) {
        return new Briefing(specialist, task, task);
    }

    /**
     * Un encargo que depende de los anteriores: la pregunta entera y lo averiguado, y no la frase del plan. El
     * coordinador la escribió antes de que se averiguara nada, y el hueco lo rellena con lo que tenga a mano: el
     * nombre del seccionador en lugar de su función, o un poste sacado de los ejemplos de sus instrucciones.
     */
    static Briefing following(Specialist specialist, String question, String known) {
        return new Briefing(specialist, question, """
                Esto ya se ha averiguado:

                %s

                Con ello, averigua lo que falta para contestar esta pregunta, solo lo que sea tuyo:
                %s""".formatted(known, question));
    }
}
