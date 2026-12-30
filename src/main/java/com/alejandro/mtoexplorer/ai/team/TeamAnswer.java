package com.alejandro.mtoexplorer.ai.team;

import java.util.List;

/**
 * La respuesta del equipo.
 *
 * @param question lo que se ha contestado: si la pregunta se apoyaba en otra anterior, completa. Hay que
 *                 enseñársela al usuario, que es quien sabe si se le ha entendido
 * @param warning  por qué no fiarse del todo de {@code text}: algo que dice no está en los datos y no se ha
 *                 podido corregir, o no se ha consultado nada. Null si está comprobada
 * @param findings lo que ha encontrado cada especialista, en el orden en que han trabajado: de ahí sale
 *                 {@code text}. Vacía si la pregunta no va de estos datos
 */
public record TeamAnswer(String question, String text, String warning, List<Finding> findings) {

    /** La escribe Java: para decir que no, no hace falta un modelo. */
    static final String OFF_TOPIC = "Solo contesto preguntas sobre los maestros de infraestructura: paquetes, vías "
            + "y estaciones; perfiles, vanos y ménsulas; seccionadores y aisladores; y qué significa cada código.";
}
