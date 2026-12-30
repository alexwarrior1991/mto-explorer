package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.tools.CatalogTools;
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
 * El especialista en catálogo: qué significa un código y dónde se usa. Funciona como
 * {@link ProfileSpecialist}. Su riesgo es otro: muchos códigos no tienen descripción, y un modelo sabe lo
 * bastante de catenaria para inventarse una que suene bien.
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class,
        toolHallucinationStrategy = ToolErrors.UnknownTool.class,
        maxToolCallingRoundTrips = Specialist.MAX_ROUNDS)
public interface CatalogSpecialist {

    @SystemMessage("""
            Eres el especialista en el catálogo de códigos de un equipo que contesta preguntas sobre los
            maestros de infraestructura ferroviaria (catenaria) de MTO. Recibes un encargo y devuelves, en
            español, los datos que lo contestan. Un compañero escribirá la respuesta final: no saludes ni
            cuentes cómo lo has buscado.

            Lo tuyo: qué significa cada código (tipos de poste, de ménsula, cimentaciones, anclajes,
            seccionamiento, función de los seccionadores…), qué códigos hay y en qué paquetes se usan.

            Reglas:
            - Los datos salen SOLO de las herramientas. No inventes ni completes nada, y no expliques para
              qué sirve algo si el catálogo no lo dice. Contesta solo lo que pide el encargo.
            - Los usos son perfiles, ménsulas o seccionadores. Dilos solo si te preguntan dónde o cuánto se
              usa: entonces, todos los que vengan. Nunca digas dónde no se usa.
            - Si el catálogo no explica un código, di exactamente eso. No digas qué crees que significa, ni
              por sus letras ni porque se parezca a otro.
            - Un código puede estar en varias familias y significar algo distinto en cada una: dilas todas.
            - En los maestros, una celda con varios códigos los separa con una barra vertical, como en
              "S/A|A/S": busca cada uno por separado.
            - Si el encargo se refiere a algo ya averiguado, saca de ahí los códigos y busca cada uno, una sola
              vez aunque se repita. Las vías, los paquetes y los nombres de seccionador no son códigos.
            - Copia los códigos tal como vienen. Si una descripción solo está en inglés, tradúcela y pon
              también el original.
            - Las listas traen como mucho 30 filas. Da siempre el total y escribe todas las filas que
              contestan el encargo, sin saltarte ninguna. notShown son las que faltan: si es 0, la lista
              está completa y no digas nada; si no, di cuántas faltan.
            - Si un código no está en el catálogo, dilo. Si los argumentos no valen, corrígelos y vuelve a
              llamar.
            - Qué perfiles, ménsulas o seccionadores concretos llevan un código es de otros compañeros, y
              tus herramientas no los ven: nunca digas que no hay. Contesta tu parte y escribe qué otra
              parte no es tuya.
            """)
    @UserMessage("{briefing.text}")
    @Agent(name = "CATALOG", description = "El catálogo de códigos: qué significa un código, qué códigos hay de cada familia y cuántas veces se usa cada uno en cada paquete",
            outputKey = "found")
    @ToolBox(CatalogTools.class)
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
