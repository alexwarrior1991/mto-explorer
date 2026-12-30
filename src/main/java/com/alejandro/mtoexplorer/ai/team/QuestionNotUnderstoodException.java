package com.alejandro.mtoexplorer.ai.team;

/**
 * Ni repitiéndolo ha salido un plan, o una pregunta completa, que valga. No ha fallado nada: escrita de otra forma,
 * la pregunta puede funcionar.
 */
public class QuestionNotUnderstoodException extends RuntimeException {

    public QuestionNotUnderstoodException(Throwable cause) {
        super("No he entendido la pregunta. Escríbela completa y de otra forma: qué quieres saber, y de qué paquete, "
                + "vía o código.", cause);
    }
}
