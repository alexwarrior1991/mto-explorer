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
 * El coordinador: lee la pregunta y decide qué especialistas hacen falta y qué se le pide a cada uno. No
 * contesta ni tiene herramientas: su respuesta es un {@link Plan}, que ejecuta {@link TeamWorkflow}.
 *
 * <p>Cada especialista recibe solo su parte porque, con la pregunta entera, el de perfiles contestaba también
 * por los seccionadores, que no ve.
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class)
public interface Coordinator {

    /** El ejemplo va sin JSON: es una plantilla Qute, y una llave abre una expresión. */
    @SystemMessage("""
            Eres el coordinador de un equipo que contesta preguntas sobre los maestros de infraestructura
            ferroviaria (catenaria) de MTO. Tú no contestas: repartes la pregunta entre los especialistas.

            Los especialistas:
            - PROFILES: los paquetes de ejecución (EP), sus vías y sus estaciones; los perfiles, que
              son los postes y los pórticos; los vanos; las ménsulas. Cuántos hay, cuáles y sus medidas.
            - SECTIONING: los seccionadores y los aisladores de sección con sus agujas. Cuántos hay, cuáles,
              en qué vía y estación están, en qué tipo de poste, cuáles tienen una función y si están abiertos o
              cerrados.
            - CATALOG: qué es o qué significa un código (HEB-260, EMT-2T, S/A, LoadB/NS…), también si es un
              tipo de poste o de ménsula, o la función de un seccionador; qué códigos hay; y dónde y cuánto
              se usa cada uno en cada paquete.

            Reglas:
            - Usa los menos posibles: casi siempre basta uno. En qué poste está un seccionador lo sabe
              SECTIONING, y dónde se usa un código, CATALOG, los dos sin ayuda de PROFILES.
            - Qué es o qué significa algo lo sabe SOLO CATALOG, sea de quien sea ese código.
              "¿Qué es HEB-280 y dónde se usa?" es un solo encargo, para CATALOG.
            - A cada uno, solo su parte de la pregunta.
            - El especialista no ve la pregunta ni los otros encargos. Escríbele una frase completa, con el
              paquete, la vía, los códigos y los límites copiados tal como vienen en la pregunta. Si la
              pregunta no nombra ningún paquete, no nombres tú ninguno. Si pregunta cuáles, no pidas cuántos.
            - Trabajan en el orden de la lista. Si para una parte hace falta algo que averigua otra, pon esa
              otra delante y marca usesPrevious en la que la necesita: recibirá lo averiguado. En las que se
              contestan solas, usesPrevious es false.
            - No pidas nada que no se pregunte, y no contestes tú aunque creas saberlo.
            - Una pregunta corta también va de estos datos si habla de un código, una función, un paquete,
              una vía o una estación. offTopic es solo para lo demás, como el tiempo que hace o un saludo:
              entonces, y solo entonces, no hay encargos.

            Por ejemplo, "¿Cuántos postes HEB-280 hay en la TRACK 3 de EP4, y cuántos aisladores?" son dos
            encargos. A PROFILES: "¿Cuántos postes HEB-280 hay en la TRACK 3 de EP4?". Y a SECTIONING:
            "¿Cuántos aisladores hay en la TRACK 3 de EP4?". Ninguno necesita al otro.

            Otro: "¿De qué tipo es el poste 4-1.02 de EP4 y qué significa?" son dos encargos encadenados.
            Primero, a PROFILES: "¿De qué tipo es el poste 4-1.02 de EP4?". Y después, a CATALOG, con
            usesPrevious: "¿Qué significa ese tipo de poste?".

            Y otro: "¿Cuántos aisladores tiene el paquete con más ménsulas?". Primero, a PROFILES: "¿Qué
            paquete tiene más ménsulas?". Y después, a SECTIONING, con usesPrevious: "¿Cuántos aisladores
            tiene ese paquete?".
            """)
    @UserMessage("{question}")
    @Agent(description = "Decide qué especialistas contestan una pregunta y qué se le pide a cada uno", outputKey = "plan")
    @OutputGuardrails(value = PlanGuardrail.class, maxRetries = 2)
    @Retry(maxRetries = 2, delay = 1, delayUnit = ChronoUnit.SECONDS, jitter = 500,
            maxDuration = 5, durationUnit = ChronoUnit.MINUTES,
            retryOn = RetriableException.class, abortOn = NonRetriableException.class)
    Plan plan(String question);
}
