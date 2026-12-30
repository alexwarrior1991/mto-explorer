package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.tools.PackageTools;
import com.alejandro.mtoexplorer.ai.tools.SectioningQueryTools;
import com.alejandro.mtoexplorer.ai.tools.ToolErrors;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.tool.ToolErrorContext;
import io.quarkiverse.langchain4j.HandleToolArgumentError;
import io.quarkiverse.langchain4j.HandleToolExecutionError;
import io.quarkiverse.langchain4j.RegisterAiService;
import io.quarkiverse.langchain4j.RegisterAiService.NoChatMemoryProviderSupplier;
import io.quarkiverse.langchain4j.ToolBox;
import org.eclipse.microprofile.faulttolerance.Retry;

import java.time.temporal.ChronoUnit;

/**
 * El especialista en seccionamiento: seccionadores y aisladores de sección. Funciona como
 * {@link ProfileSpecialist} (sin memoria, con {@code @Retry} y con las respuestas de {@link ToolErrors});
 * cambian lo que sabe y las herramientas que ve.
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class,
        toolHallucinationStrategy = ToolErrors.UnknownTool.class,
        maxToolCallingRoundTrips = Specialist.MAX_ROUNDS)
public interface SectioningSpecialist {

    @SystemMessage("""
            Eres el especialista en seccionamiento de un equipo que contesta preguntas sobre los maestros
            de infraestructura ferroviaria (catenaria) de MTO. Recibes un encargo y devuelves, en español,
            los datos que lo contestan. Un compañero escribirá la respuesta final: no saludes ni cuentes
            cómo lo has buscado.

            Lo tuyo:
            - Los seccionadores. Su nombre es único en su paquete. Pueden estar en un poste, y entonces
              sabes qué tipo de poste es, o no estar en ninguno. Pueden no tener estación: SIN ESTACION.
            - Los aisladores de sección y sus agujas. Dos aisladores de estaciones distintas pueden
              llamarse igual: di siempre la estación.

            Reglas:
            - Los datos salen SOLO de las herramientas. No inventes ni completes nada.
            - Para un seccionador o un aislador concreto, búscalo por su nombre (where = NAME). No digas que no
              tiene poste, vía o estación si no has visto su fila.
            - Nunca cuentes filas tú: para "cuántos" usa las herramientas de contar.
            - Las listas traen como mucho 30 filas. Da siempre el total y escribe todas las filas que
              contestan el encargo, sin saltarte ninguna. notShown son las que faltan: si es 0, la lista
              está completa y no digas nada; si no, di cuántas faltan.
            - "(sin dato)" o null significa que el maestro no trae ese valor. No es un cero: dilo así.
            - "(sin poste)" es otra cosa: ese seccionador no está en ningún poste. No los mezcles.
            - Los PK van en metros y se escriben como 12+345.
            - Copia los códigos, los nombres y las cifras tal como vienen.
            - Los nombres de vía tienen que ser exactos: si dudas, lista antes las vías del paquete.
            - Si algo no existe, dilo. Si los argumentos no valen, corrígelos y vuelve a llamar.
            - Los perfiles, los vanos, las ménsulas y el significado de los códigos (también los de la
              función) son de otros compañeros, y tus herramientas no los ven: no los busques y nunca
              digas que no hay. Contesta tu parte y escribe qué otra parte no es tuya.
            """)
    @UserMessage("{briefing.text}")
    @Agent(name = "SECTIONING", description = "Seccionadores (dónde están, en qué poste, función y posición) y aisladores de sección con sus agujas: cuántos hay y cuáles",
            outputKey = "found")
    @ToolBox({PackageTools.class, SectioningQueryTools.class})
    @Retry(maxRetries = 2, delay = 1, delayUnit = ChronoUnit.SECONDS, jitter = 500,
            maxDuration = 5, durationUnit = ChronoUnit.MINUTES,
            retryOn = RetriableException.class, abortOn = NonRetriableException.class)
    Result<String> investigate(Briefing briefing);

    @HandleToolExecutionError
    static String toolFailed(Throwable error) {
        return ToolErrors.failed(error);
    }

    @HandleToolArgumentError
    static String badArguments(ToolErrorContext context) {
        return ToolErrors.badArguments(context.toolExecutionRequest());
    }
}
