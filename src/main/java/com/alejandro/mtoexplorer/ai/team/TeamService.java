package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.AssistantService;
import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.UUID;

/**
 * La entrada al equipo de agentes.
 *
 * <p>Que esta clase inyecte el flujo no es un detalle. Al compilar, Quarkus comprueba que alguien da valor
 * a cada parámetro de un agente: otro agente con ese {@code outputKey}, o quien lo tenga inyectado y lo
 * llame. Los beans que nadie usa se eliminan antes de esa comprobación, y a este aún no lo usa nadie: sin
 * {@code @Unremovable}, la aplicación no compila ("No agent provides an output key named 'asked'"). Un test
 * que inyecta el agente lo esconde: ese test pasa. Cuando un recurso de {@code api/} use esta clase,
 * {@code @Unremovable} sobrará.
 *
 * <p>Es bloqueante, como {@code AssistantService}: se llama desde un worker.
 */
@Unremovable
@ApplicationScoped
public class TeamService {

    private final TeamWorkflow workflow;
    private final Conversations conversations;

    TeamService(TeamWorkflow workflow, Conversations conversations) {
        this.workflow = workflow;
        this.conversations = conversations;
    }

    /**
     * Cada llamada tiene su propio {@code AgenticScope}: dos preguntas a la vez no comparten nada. Lo que se
     * recuerda de una a otra está en {@link Conversations}, con la misma clave que en el asistente: otro usuario
     * con el mismo id empieza una conversación vacía.
     *
     * @param user         quien pregunta; la conversación es suya
     * @param conversation null o vacío para empezar una conversación nueva
     */
    public TeamReply ask(String user, String conversation, String question) {
        String id = conversation == null || conversation.isBlank() ? UUID.randomUUID().toString() : conversation;
        String key = AssistantService.memoryId(user, id);
        TeamAnswer answer = workflow.run(question, conversations.last(key));
        if (!answer.findings().isEmpty()) {
            conversations.remember(key, new Turn(answer.question(), answer.text()));
        }
        return new TeamReply(id, answer);
    }

    /** Si la conversación no existe o es de otro usuario, no hace nada. */
    public void forget(String user, String conversation) {
        conversations.forget(AssistantService.memoryId(user, conversation));
    }
}
