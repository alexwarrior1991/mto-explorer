package com.alejandro.mtoexplorer.ai.team;

import java.util.List;

/**
 * La respuesta del equipo.
 *
 * @param findings lo que ha encontrado cada especialista, en el orden en que han trabajado: de ahí sale
 *                 {@code text}. Vacía si la pregunta no va de estos datos
 */
public record TeamAnswer(String text, List<Finding> findings) {

    /** La escribe Java: para decir que no, no hace falta un modelo. */
    static final String OFF_TOPIC = "Solo contesto preguntas sobre los maestros de infraestructura: paquetes, vías "
            + "y estaciones; perfiles, vanos y ménsulas; seccionadores y aisladores; y qué significa cada código.";
}
