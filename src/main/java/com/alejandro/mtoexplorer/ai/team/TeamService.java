package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.agentic.scope.AgenticScope;
import dev.langchain4j.agentic.scope.ResultWithAgenticScope;
import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Arrays;
import java.util.List;

/**
 * La entrada al equipo de agentes. De momento devuelve lo que ha encontrado cada especialista; el redactor, que
 * lo une en una respuesta, es el siguiente paso.
 *
 * <p>Que esta clase inyecte el flujo no es un detalle. Al compilar, Quarkus comprueba que alguien da valor
 * a cada parámetro de un agente: otro agente con ese {@code outputKey}, o quien lo tenga inyectado y lo
 * llame. Los beans que nadie usa se eliminan antes de esa comprobación, y a este aún no lo usa nadie: sin
 * {@code @Unremovable}, la aplicación no compila ("No agent provides an output key named 'question'"). Un test
 * que inyecta el agente lo esconde: ese test pasa. Cuando un recurso de {@code api/} use esta clase,
 * {@code @Unremovable} sobrará.
 *
 * <p>Es bloqueante, como {@code AssistantService}: se llama desde un worker.
 */
@Unremovable
@ApplicationScoped
public class TeamService {

    private final TeamWorkflow workflow;

    TeamService(TeamWorkflow workflow) {
        this.workflow = workflow;
    }

    /**
     * Cada llamada tiene su propio {@code AgenticScope}: dos preguntas a la vez no comparten nada.
     *
     * @return lo de cada especialista que ha trabajado, en orden; vacía si la pregunta no va de estos datos
     */
    public List<Finding> ask(String question) {
        ResultWithAgenticScope<Plan> done = workflow.run(question);
        Plan plan = done.result();
        return Arrays.stream(Specialist.values()).filter(plan::needs)
                .map(who -> new Finding(who, plan.taskFor(who), findings(who, done.agenticScope())))
                .toList();
    }

    private static String findings(Specialist who, AgenticScope scope) {
        return (String) scope.readState(switch (who) {
            case PROFILES -> "profileFindings";
            case SECTIONING -> "sectioningFindings";
            case CATALOG -> "catalogFindings";
        });
    }
}
