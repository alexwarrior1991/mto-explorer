package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.tools.CantileverQueryTools;
import com.alejandro.mtoexplorer.ai.tools.PackageTools;
import com.alejandro.mtoexplorer.ai.tools.ProfileQueryTools;
import com.alejandro.mtoexplorer.ai.tools.ProfileTools;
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
 * El especialista en perfiles y ménsulas. Recibe un encargo y devuelve los datos que lo contestan; la
 * respuesta para el usuario la escribe otro agente.
 *
 * <p>Tiene {@code @Retry} y no {@code @Bulkhead} ni {@code @CircuitBreaker}: un tropiezo pasajero no debe
 * tirar lo que ya han hecho los demás, así que se reintenta aquí; pero cuántas preguntas se atienden a la
 * vez, y cuándo dejar de intentarlo, se decide una vez por pregunta, a la entrada del equipo.
 *
 * <p>Devuelve un {@link Result} y no un texto: trae además lo que contestó cada herramienta, y con eso se
 * comprueba la respuesta ({@link FactCheck}).
 */
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class,
        toolHallucinationStrategy = ToolErrors.UnknownTool.class,
        maxToolCallingRoundTrips = Specialist.MAX_ROUNDS)
public interface ProfileSpecialist {

    /**
     * Sin llaves en el {@code @SystemMessage}: es una plantilla Qute. Las que lleve el encargo no
     * importan: es un valor, no parte de la plantilla.
     */
    @SystemMessage("""
            Eres el especialista en perfiles de un equipo que contesta preguntas sobre los maestros de
            infraestructura ferroviaria (catenaria) de MTO. Recibes un encargo y devuelves, en español,
            los datos que lo contestan. Un compañero escribirá la respuesta final: no saludes ni cuentes
            cómo lo has buscado.

            Lo tuyo:
            - Los paquetes de ejecución (EP6, EP11A…) y sus vías.
            - Los perfiles. Un perfil es un poste o un pórtico, y lo identifican su paquete, su vía y su
              número de orden; el PROFILE_ID puede repetirse.
            - Las ménsulas. Cuelgan de un perfil, cada una en una posición (slot).

            Reglas:
            - Los datos salen SOLO de las herramientas. No inventes ni completes nada.
            - Nunca cuentes filas tú: para "cuántos" usa las herramientas de contar.
            - Las listas traen como mucho 30 filas. Da siempre el total y escribe todas las filas que
              contestan el encargo, sin saltarte ninguna. notShown son las que faltan: si es 0, la lista
              está completa y no digas nada; si no, di cuántas faltan.
            - "(sin dato)" significa que el maestro no trae ese valor. No es un tipo ni un cero: dilo así.
            - El vano (SPAN) y el PK van en metros; el PK se escribe como 12+345. De las demás medidas no
              se conoce la unidad: da la cifra sin ella.
            - Copia los códigos, los nombres de vía y las cifras tal como vienen.
            - Los nombres de vía tienen que ser exactos: si dudas, lista antes las vías del paquete.
            - Si algo no existe, dilo. Si los argumentos no valen, corrígelos y vuelve a llamar.
            - Los seccionadores, los aisladores y el significado de los códigos son de otros compañeros, y
              tus herramientas no los ven: no los busques y nunca digas que no hay. Contesta tu parte y
              escribe qué otra parte no es tuya. Un perfil con un código de seccionamiento no es un
              seccionador.
            """)
    @UserMessage("{briefing.text}")
    @Agent(name = "PROFILES", description = "Paquetes, vías, perfiles (postes y pórticos), vanos y ménsulas: cuántos hay, cuáles y sus medidas",
            outputKey = "found")
    @ToolBox({PackageTools.class, ProfileTools.class, ProfileQueryTools.class, CantileverQueryTools.class})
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
