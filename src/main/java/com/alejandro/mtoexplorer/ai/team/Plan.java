package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.model.output.structured.Description;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Cómo se reparte una pregunta. Es lo que devuelve el {@link Coordinator}: LangChain4j saca de este record el
 * esquema JSON que tiene que cumplir el modelo y, con su respuesta, crea el objeto.
 *
 * <p>Es una lista de encargos, y no un campo de texto por especialista, a propósito: un modelo rellena los
 * campos que tiene delante ("no aplica", "ninguno"), y eso sería un encargo. En una lista, el que no hace
 * falta no está.
 *
 * <p>{@code offTopic} está para que no contestar cueste algo. Sin él, un plan sin encargos quería decir "la
 * pregunta no va de estos datos", y el modelo real lo usaba para acabar antes: contestó una lista vacía a "¿Qué
 * significa la función LoadB/IO?". Y {@code required} porque en el esquema todo es opcional si no se dice, y un
 * objeto vacío valía.
 *
 * <p>El orden de la lista es el orden en que se trabaja, y {@code usesPrevious} dice si a un encargo hay que darle
 * lo que han averiguado los anteriores. Lo dice el plan, y no se le da siempre, porque un modelo contesta con lo que
 * tiene delante, sea suyo o no.
 *
 * <p><b>Los nombres de los campos no se cambian sin más.</b> Un modelo decide cada campo con lo que ya ha escrito:
 * si la pregunta va de esto antes que la lista, y si un encargo depende de otro cuando el encargo ya está escrito.
 * Y Ollama no sigue el orden del esquema: los hace escribir por orden alfabético.
 *
 * @param offTopic si es true no trabaja nadie, haya encargos o no
 * @param tasks    los encargos, como mucho {@link #MAX_TASKS}; sin ninguno, {@code offTopic} tiene que ser true.
 *                 Las dos cosas las comprueba {@link PlanGuardrail}
 */
public record Plan(
        @JsonProperty(required = true)
        @Description("true solo si la pregunta no habla de catenaria, ni de códigos, ni de paquetes, vías o estaciones")
        boolean offTopic,
        @JsonProperty(required = true) @Description("un encargo por cada especialista que haga falta")
        List<Assignment> tasks) {

    /** Las vueltas del bucle de {@link TeamWorkflow}: con más encargos, los últimos no se harían. */
    static final int MAX_TASKS = 6;

    /**
     * Dos cosas que hace el modelo real y que se arreglan sin preguntarle otra vez: decir offTopic y, a la vez,
     * mandar buscar el tiempo de Barcelona en el catálogo; y partir en dos lo que es para un solo especialista.
     */
    public Plan {
        if (offTopic) {
            tasks = List.of();
        } else if (tasks != null && tasks.size() > 1 && tasks.stream().noneMatch(Objects::isNull)
                && tasks.stream().map(Assignment::specialist).distinct().count() == 1) {
            tasks = List.of(new Assignment(tasks.getFirst().specialist(),
                    tasks.stream().map(Assignment::task).collect(Collectors.joining("\n")), false));
        }
    }

    public record Assignment(
            @JsonProperty(required = true) @Description("quién lo hace") Specialist specialist,
            @JsonProperty(required = true)
            @Description("qué tiene que averiguar, en una frase completa") String task,
            @JsonProperty(required = true)
            @Description("true solo si el encargo habla de algo que averigua un encargo anterior de la lista")
            boolean usesPrevious) {
    }
}
