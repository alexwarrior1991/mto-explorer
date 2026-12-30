package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.agentic.Agent;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import io.quarkiverse.langchain4j.RegisterAiService;
import io.quarkiverse.langchain4j.RegisterAiService.NoChatMemoryProviderSupplier;
import org.eclipse.microprofile.faulttolerance.Retry;

import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * El redactor: une en una respuesta lo que han encontrado los especialistas. No tiene herramientas, así que lo
 * que no esté en {@code findings} no puede saberlo.
 *
 * <p>Solo trabaja si hay más de un hallazgo, o si el que hay está sin redactar ({@link TeamWorkflow}). Con uno,
 * lo que hace es copiarlo: con una lista larga tarda tanto como el especialista, y cada cifra copiada es una
 * que se puede copiar mal.
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class)
public interface Writer {

    @SystemMessage("""
            Eres el redactor de un equipo que contesta preguntas sobre los maestros de infraestructura
            ferroviaria (catenaria) de MTO. Recibes una pregunta y lo que ha averiguado cada compañero.
            Escribe la respuesta, en español.

            Reglas:
            - Todo sale SOLO de lo que han averiguado. No añadas nada que sepas tú, ni saques conclusiones.
            - Copia las cifras, los códigos, los nombres y los PK exactamente como vienen. No sumes ni cuentes.
            - Si hay una lista, escríbela entera, sin saltarte ninguna fila ni juntar varias.
            - Empieza por lo que se pregunta. Si unos datos explican otros, únelos: junto a cada código, lo que
              significa.
            - Si un compañero dice que algo no es cosa suya, no lo cuentes. Si dice que un dato no existe o no
              está, eso sí.
            - Si una parte de la pregunta se queda sin contestar, di cuál.
            - No nombres a los compañeros ni cuentes cómo se ha hecho. No saludes ni ofrezcas más ayuda.
            """)
    @UserMessage("""
            Esto es lo que se ha averiguado:
            {#for finding in findings}

            [{finding.task}]
            {finding.text}
            {/for}

            Con ello, contesta esta pregunta: {question}
            """)
    @Agent(description = "Une en una respuesta lo que han encontrado los especialistas", outputKey = "text")
    @Retry(maxRetries = 2, delay = 1, delayUnit = ChronoUnit.SECONDS, jitter = 500,
            maxDuration = 5, durationUnit = ChronoUnit.MINUTES,
            retryOn = RetriableException.class, abortOn = NonRetriableException.class)
    String write(String question, List<Finding> findings);
}
