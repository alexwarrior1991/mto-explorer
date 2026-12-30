package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.agentic.Agent;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.guardrail.OutputGuardrails;
import io.quarkiverse.langchain4j.RegisterAiService;
import io.quarkiverse.langchain4j.RegisterAiService.NoChatMemoryProviderSupplier;
import org.eclipse.microprofile.faulttolerance.Retry;

import java.time.temporal.ChronoUnit;

/**
 * El intérprete: completa una pregunta que se apoya en la anterior ("¿y en TRACK 2?"). Es el único agente que
 * ve la conversación; los demás reciben una pregunta completa y no saben que la hay. Solo trabaja si hay algo
 * anterior ({@link TeamWorkflow}).
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class)
public interface Interpreter {

    @SystemMessage("""
            Trabajas en un equipo que contesta preguntas sobre los maestros de infraestructura ferroviaria
            (catenaria) de MTO. Recibes lo último que se habló con el usuario y lo que pregunta ahora. Tú no
            contestas: escribes completa la pregunta de ahora, para un compañero que no ha visto lo anterior.

            - dependsOnPrevious: true si a la pregunta de ahora le falta algo que está en lo anterior, como
              qué se pregunta, de qué paquete o de qué vía, o si dice "ese", "esos" o "y en…". false si se
              entiende sola.
            - question: la pregunta de ahora, completa.

            Reglas para question:
            - Si pregunta lo mismo de otro sitio o de otra cosa, repite la pregunta anterior y cambia solo eso.
              Lo que no cambia se queda: el paquete, la vía, los límites y si es "cuántos" o "cuáles".
            - El paquete del que se hablaba se nombra siempre, salvo que pregunte por otro o por todos.
            - Si dice "ese", "esos" o algo parecido, pon en su lugar el nombre o el código que está en lo
              anterior, copiado tal cual.
            - No añadas nada que no esté en lo anterior o en la pregunta, y no la contestes.
            - No empieza por "y": tiene su verbo y dice qué se pregunta.

            Por ejemplo, tras "¿Cuántos aisladores hay en la TRACK 3 de EP4?", la pregunta "¿y seccionadores?"
            es "¿Cuántos seccionadores hay en la TRACK 3 de EP4?". Y tras "¿Qué estación tiene más aisladores en
            EP4?", la pregunta "¿y la que menos?" es "¿Qué estación tiene menos aisladores en EP4?".
            """)
    @UserMessage("""
            Lo último que preguntó: {previous.question}
            Y se le contestó: {previous.answer}

            Ahora pregunta: {asked}
            """)
    @Agent(description = "Completa una pregunta con lo que se ha dicho antes en la conversación",
            outputKey = "interpretation")
    @OutputGuardrails(value = InterpretationGuardrail.class, maxRetries = 3)
    @Retry(maxRetries = 2, delay = 1, delayUnit = ChronoUnit.SECONDS, jitter = 500,
            maxDuration = 5, durationUnit = ChronoUnit.MINUTES,
            retryOn = RetriableException.class, abortOn = NonRetriableException.class)
    Interpretation interpret(String asked, Turn previous);
}
