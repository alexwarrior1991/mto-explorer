package com.alejandro.mtoexplorer.ai.team;

import java.util.List;
import java.util.stream.Stream;

/**
 * Una respuesta ya comprobada con {@link FactCheck}.
 *
 * @param notFound  las cifras, los PK, las vías y los códigos que dice y que no están en los datos
 * @param unwritten si es el resultado de una herramienta tal cual, sin redactar: ni el {@link Writer} ha podido
 * @param data      lo que han devuelto todas las herramientas
 */
public record Review(String text, List<String> notFound, boolean unwritten, List<String> data) {

    /** En caracteres. Con {@code num-ctx: 16384} deja sitio para la respuesta y las instrucciones. */
    static final int MAX_DATA = 30_000;

    /** Se compara con las herramientas, no con los hallazgos: esos los ha escrito un modelo. */
    static Review of(String question, String text, List<Finding> findings) {
        List<String> data = findings.stream().flatMap(finding -> finding.data().stream()).distinct().toList();
        if (data.isEmpty()) {
            return new Review(text, List.of(), false, data);
        }
        // Lo que dice el usuario se puede repetir: "los que pasan de 60 m".
        List<String> known = Stream.concat(data.stream(), Stream.of(question)).toList();
        boolean unwritten = FactCheck.isRaw(text);
        return new Review(text, unwritten ? List.of() : FactCheck.notFound(text, known), unwritten, data);
    }

    /** Lo que no cabe en el contexto del modelo, Ollama lo recorta sin avisar: mejor no corregir que hacerlo a ciegas. */
    boolean canBeCorrected() {
        return !notFound.isEmpty() && data.stream().mapToInt(String::length).sum() <= MAX_DATA;
    }

    /** Lo que el usuario tiene que saber antes de fiarse; null si no hay nada que decir. */
    public String warning() {
        if (data.isEmpty()) {
            return "No se ha hecho ninguna consulta a los datos: esta respuesta no está comprobada.";
        }
        if (unwritten) {
            return "La respuesta es el resultado de la consulta, sin redactar.";
        }
        return notFound.isEmpty() ? null
                : "Esto no se ha encontrado en los datos consultados, compruébalo: " + String.join(", ", notFound) + ".";
    }
}
