package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.AssistantService;
import com.alejandro.mtoexplorer.ai.ModelFailures;
import com.alejandro.mtoexplorer.config.ExplorerConfig;
import dev.langchain4j.guardrail.GuardrailException;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.Config;

import java.util.UUID;

/**
 * La entrada al equipo de agentes.
 *
 * <p>Convierte los fallos en excepciones de negocio, como {@code AssistantService} y con lo mismo
 * ({@link ModelFailures}), y uno propio: {@link QuestionNotUnderstoodException}.
 *
 * <p>Es bloqueante, como {@code AssistantService}: se llama desde un worker.
 */
@ApplicationScoped
public class TeamService {

    private final TeamGate gate;
    private final Conversations conversations;
    private final ModelFailures failures;

    TeamService(TeamGate gate, Conversations conversations, ExplorerConfig explorerConfig, Config config) {
        this.gate = gate;
        this.conversations = conversations;
        this.failures = new ModelFailures(explorerConfig, config);
    }

    /**
     * Cada llamada tiene su propio {@code AgenticScope}: dos preguntas a la vez no comparten nada. Lo que se
     * recuerda de una a otra está en {@link Conversations}, con la misma clave que en el asistente: otro usuario
     * con el mismo id empieza una conversación vacía.
     *
     * @param user         quien pregunta; la conversación es suya
     * @param conversation null o vacío para empezar una conversación nueva
     * @throws QuestionNotUnderstoodException si no se entiende la pregunta
     * @throws com.alejandro.mtoexplorer.ai.AssistantUnavailableException si el modelo no contesta
     * @throws com.alejandro.mtoexplorer.ai.AssistantBusyException        si ya se está contestando otra
     * @throws com.alejandro.mtoexplorer.ai.AssistantPausedException      si el modelo ha fallado varias veces seguidas
     */
    public TeamReply ask(String user, String conversation, String question) {
        String id = conversation == null || conversation.isBlank() ? UUID.randomUUID().toString() : conversation;
        String key = AssistantService.memoryId(user, id);
        TeamAnswer answer = run(question, conversations.last(key));
        if (!answer.findings().isEmpty()) {
            conversations.remember(key, new Turn(answer.question(), answer.text()));
        }
        return new TeamReply(id, answer);
    }

    private TeamAnswer run(String question, Turn previous) {
        try {
            return gate.run(question, previous);
        } catch (GuardrailException e) {
            throw new QuestionNotUnderstoodException(e);
        } catch (RuntimeException e) {
            throw failures.translate(e);
        }
    }

    /** Si la conversación no existe o es de otro usuario, no hace nada. */
    public void forget(String user, String conversation) {
        conversations.forget(AssistantService.memoryId(user, conversation));
    }
}
