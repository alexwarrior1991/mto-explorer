package com.alejandro.mtoexplorer.ai.team;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * La entrada al equipo de agentes.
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

    /** Cada llamada tiene su propio {@code AgenticScope}: dos preguntas a la vez no comparten nada. */
    public TeamAnswer ask(String question) {
        return workflow.run(question);
    }
}
