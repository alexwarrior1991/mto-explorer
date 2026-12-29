package com.alejandro.mtoexplorer.ai.team;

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
 * @param assignments vacía si la pregunta no va de estos datos. El modelo real no manda una lista vacía, sino
 *                    un objeto vacío: es lo mismo
 */
public record Plan(@Description("un encargo por cada especialista que haga falta") List<Assignment> assignments) {

    public Plan {
        assignments = assignments == null ? List.of() : assignments;
    }

    public record Assignment(
            @Description("quién lo hace") Specialist specialist,
            @Description("qué tiene que averiguar, en una frase completa que se entienda sola") String task) {
    }

    public static Plan of(Specialist specialist, String task) {
        return new Plan(List.of(new Assignment(specialist, task)));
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
