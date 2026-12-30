package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.agentic.agent.AgentInvocationException;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.guardrail.GuardrailException;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;

import java.lang.reflect.InvocationTargetException;

/**
 * La puerta del equipo: cuántas preguntas se atienden a la vez ({@code @Bulkhead}) y cuándo dejar de intentarlo
 * ({@code @CircuitBreaker}), como en {@code MasterAssistant.chat} (fase 7).
 *
 * <p>Van aquí y no en cada agente porque cuentan preguntas. En los agentes, con sitio para una, una pregunta
 * podría colarse entre dos pasos de otra y dejarla a medias. Los reintentos, al revés: van en cada agente, para no
 * repetir lo que ya han hecho los demás.
 *
 * <p>Es una clase aparte de {@link TeamService} porque las anotaciones actúan cuando se entra en el bean desde
 * fuera: una llamada entre dos métodos de la misma clase no pasa por ellas. Y porque así el circuito ve la
 * excepción original: {@code skipOn} mira de qué clase es, y el flujo la entrega envuelta.
 */
@ApplicationScoped
public class TeamGate {

    private final TeamWorkflow workflow;

    TeamGate(TeamWorkflow workflow) {
        this.workflow = workflow;
    }

    /** No cuentan como fallo del modelo: que falte por descargar, que esté ocupado y que no entienda la pregunta. */
    @Bulkhead
    @CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.75,
            skipOn = {NonRetriableException.class, BulkheadException.class, GuardrailException.class})
    TeamAnswer run(String asked, Turn previous) {
        try {
            return workflow.run(asked, previous);
        } catch (AgentInvocationException e) {
            throw unwrap(e) instanceof RuntimeException original ? original : e;
        }
    }

    /** Cada nivel del flujo envuelve la excepción del de dentro, y la llamada por reflexión también. */
    static Throwable unwrap(Throwable error) {
        Throwable original = error;
        while (original.getCause() != null
                && (original instanceof AgentInvocationException || original instanceof InvocationTargetException)) {
            original = original.getCause();
        }
        return original;
    }
}
