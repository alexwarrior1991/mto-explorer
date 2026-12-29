package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.model.output.structured.Description;

import java.util.List;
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
 * significa la función LoadB/IO?". Va el primero porque un modelo escribe en orden: lo decide antes de llegar a
 * la lista. Y {@code required} porque en el esquema todo es opcional si no se dice, y un objeto vacío valía.
 *
 * @param offTopic    solo entonces puede no haber encargos: lo comprueba {@link PlanGuardrail}
 * @param assignments los encargos
 */
public record Plan(
        @JsonProperty(required = true)
        @Description("true solo si la pregunta no habla de catenaria, ni de códigos, ni de paquetes, vías o estaciones")
        boolean offTopic,
        @JsonProperty(required = true) @Description("un encargo por cada especialista que haga falta")
        List<Assignment> assignments) {

    public record Assignment(
            @JsonProperty(required = true) @Description("quién lo hace") Specialist specialist,
            @JsonProperty(required = true)
            @Description("qué tiene que averiguar, en una frase completa que se entienda sola") String task) {
    }

    public static Plan of(Specialist specialist, String task) {
        return new Plan(false, List.of(new Assignment(specialist, task)));
    }

    public boolean needs(Specialist specialist) {
        return assignments.stream().anyMatch(a -> a.specialist() == specialist);
    }

    /** El encargo de un especialista. Si el modelo le ha hecho dos, los dos, uno por línea. */
    public String taskFor(Specialist specialist) {
        return assignments.stream().filter(a -> a.specialist() == specialist).map(Assignment::task)
                .collect(Collectors.joining("\n"));
    }

    // Los tres que siguen son para las plantillas de los especialistas: {plan.profiles}.

    public String profiles() {
        return taskFor(Specialist.PROFILES);
    }

    public String sectioning() {
        return taskFor(Specialist.SECTIONING);
    }

    public String catalog() {
        return taskFor(Specialist.CATALOG);
    }
}
