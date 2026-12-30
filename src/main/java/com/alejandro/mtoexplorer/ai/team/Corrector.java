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

/**
 * El corrector: arregla una respuesta en la que {@link FactCheck} ha encontrado algo que no está en los datos.
 *
 * <p>Que esté mal lo decide Java; este agente solo la escribe otra vez. No es el {@link Writer} porque recibe
 * otra cosa: los datos tal como salieron de las herramientas, y no lo que contaron de ellos los especialistas,
 * que es donde puede estar el error.
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class)
public interface Corrector {

    String NAME = "corrector";

    @SystemMessage("""
            Eres el corrector de un equipo que contesta preguntas sobre los maestros de infraestructura
            ferroviaria (catenaria) de MTO. Recibes una pregunta, la respuesta que se ha escrito, qué está mal
            en ella y los datos. Devuelve la respuesta corregida, en español, y nada más.

            Reglas:
            - Lo que está mal no aparece en los datos. Busca en ellos el valor correcto y ponlo en su lugar; si
              no está, quita esa parte.
            - Deja lo demás como está: no resumas, no te saltes ninguna fila y no añadas nada.
            - Copia las cifras, los códigos, los nombres y los PK exactamente como vienen en los datos.
            - No digas que has corregido algo ni qué estaba mal.
            """)
    @UserMessage("""
            Pregunta: {question}

            Respuesta escrita:
            {review.text}

            Está mal, porque no aparece en los datos:
            {#for wrong in review.notFound}
            - {wrong}
            {/for}

            Datos:
            {#for result in review.data}
            {result}
            {/for}
            """)
    @Agent(name = Corrector.NAME, description = "Corrige lo que una respuesta dice y no está en los datos", outputKey = "text")
    @Retry(maxRetries = 2, delay = 1, delayUnit = ChronoUnit.SECONDS, jitter = 500,
            maxDuration = 5, durationUnit = ChronoUnit.MINUTES,
            retryOn = RetriableException.class, abortOn = NonRetriableException.class)
    String correct(String question, Review review);
}
