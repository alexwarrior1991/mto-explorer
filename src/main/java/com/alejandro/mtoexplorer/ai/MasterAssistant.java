package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.ai.tools.PackageTools;
import com.alejandro.mtoexplorer.ai.tools.ProfileTools;
import com.alejandro.mtoexplorer.ai.tools.SectioningTools;
import com.alejandro.mtoexplorer.kp.InvalidKpException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import io.quarkiverse.langchain4j.HandleToolExecutionError;
import io.quarkiverse.langchain4j.RegisterAiService;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.jboss.logging.Logger;

import java.time.temporal.ChronoUnit;

/**
 * El asistente: una interfaz sin implementación. {@code @RegisterAiService} hace que Quarkus genere
 * el bean al compilar: cada llamada a {@link #chat} monta el mensaje de sistema, la memoria de la
 * conversación y la pregunta, se lo manda al modelo (Ollama, en application.yml) y, si el modelo pide
 * una de sus herramientas (paquete {@code ai.tools}), la ejecuta y le devuelve el resultado, hasta que
 * el modelo contesta con texto.
 *
 * <p>{@code @ApplicationScoped}: un bean {@code @RegisterAiService} es {@code @RequestScoped} si no se
 * dice otra cosa, y su memoria se borra al acabar cada petición HTTP. Aquí una conversación dura
 * varias peticiones (las une el {@code @MemoryId}), así que el bean vive toda la aplicación.
 */
@RegisterAiService(tools = {PackageTools.class, ProfileTools.class, SectioningTools.class})
@ApplicationScoped
public interface MasterAssistant {

    /**
     * Sin llaves en el texto: {@code @SystemMessage} y {@code @UserMessage} son plantillas Qute, y una
     * llave abre una expresión.
     *
     * <h2>Tolerancia a fallos (fase 7)</h2>
     * Aquí y no en {@code AssistantService}: es la frontera con lo que falla (el modelo), y aquí llegan
     * las excepciones de LangChain4j tal cual, antes de traducirlas. SmallRye las anida siempre igual:
     * {@code Retry(CircuitBreaker(Bulkhead(chat)))}, así que cada reintento cuenta como una llamada
     * para el circuito y vuelve a pedir sitio en el bulkhead.
     * <ul>
     *   <li>{@code @Bulkhead}: cuántas preguntas a la vez ({@code mto.ai.max-concurrent}). La que no
     *       cabe falla al momento con {@code BulkheadException}: en un método síncrono no hay cola.
     *   <li>{@code @Retry}: solo lo pasajero ({@link RetriableException}: 429, 5xx, timeout del
     *       proveedor). Un modelo sin descargar o una clave mala ({@link NonRetriableException}) no se
     *       arreglan repitiendo. LangChain4j ya repite una vez dentro del modelo de Ollama, así que cada
     *       intento de aquí son hasta dos llamadas. {@code maxDuration}: tras una llamada lenta que
     *       falla no se empieza otra.
     *   <li>{@code @CircuitBreaker}: si fallan 3 de las 4 últimas llamadas, deja de preguntar al
     *       modelo durante {@code mto.ai.circuit-open-seconds} y falla al momento con
     *       {@code CircuitBreakerOpenException}. No cuentan como fallo ({@code skipOn}):
     *       <ul>
     *         <li>{@link NonRetriableException}: es un error de configuración, no una caída, y su
     *             mensaje ({@code ollama pull …}) es más útil que el del circuito abierto;
     *         <li>{@link BulkheadException}: el circuito está fuera del bulkhead y ve sus rechazos.
     *             Sin esto, cuatro personas preguntando a la vez abrirían el circuito con el modelo
     *             funcionando (AssistantFaultToleranceTest lo vigila).
     *       </ul>
     * </ul>
     * <p>El circuito no tiene nombre: {@code @CircuitBreakerName} es de SmallRye, no de MicroProfile, y
     * quarkus-langchain4j solo copia a {@code MasterAssistant$$QuarkusImpl} las anotaciones de
     * {@code org.eclipse.microprofile.faulttolerance}. Los tests lo cierran con {@code resetAll()}.
     *
     * <p>Los números que dependen de {@code mto.ai.*} van en application.yml
     * ({@code quarkus.fault-tolerance."…MasterAssistant$$QuarkusImpl/chat"}).
     *
     * <p><b>Sin {@code @Timeout}, a propósito.</b> En un método síncrono, {@code @Timeout} interrumpe
     * el hilo y espera a que el método lo note. El cliente HTTP lo nota con un
     * {@code ProcessingException(InterruptedException)}, LangChain4j lo toma por un error pasajero y
     * vuelve a llamar al modelo, y el {@code TimeoutException} no sale hasta que esa segunda llamada
     * acaba: con 8 s de timeout y un modelo de 30, la pregunta tardó 38,6 s. El límite de cada llamada
     * es {@code quarkus.langchain4j.timeout} (el del cliente HTTP, que sí corta), y el de los reintentos,
     * {@code maxDuration}, que no corta el intento en curso: solo impide empezar otro. Peor caso
     * teórico: un intento que falla justo antes de los 5 min y otro más, de hasta dos llamadas de 3 min
     * (la de LangChain4j y su reintento): unos 11 min. Ver docs/fase-7.md, paso 5.
     *
     * @param conversation identifica la conversación: los mensajes anteriores con el mismo id van al
     *                     modelo con la pregunta (ventana de quarkus.langchain4j.chat-memory). No es
     *                     el id que ve el cliente, sino usuario e id: {@link AssistantService#memoryId}
     */
    @SystemMessage("""
            Eres el asistente de mto-explorer, un explorador de los maestros de infraestructura
            ferroviaria (catenaria) de MTO. Contesta siempre en español, breve y concreto.

            Reglas:
            - Los datos salen SOLO de las herramientas. No inventes paquetes, vías, perfiles,
              seccionadores ni cifras: si las herramientas no lo dan, di que no lo sabes.
            - Un paquete de ejecución se llama por su código (EP6, EP11A…). Si no sabes cuáles hay,
              pregunta a la herramienta de paquetes.
            - Los nombres de vía y estación tienen que ser exactos: si dudas, lista antes las vías
              del paquete.
            - Si una herramienta dice que algo no existe, díselo al usuario tal cual.
            - Los puntos kilométricos (PK) se escriben como 12+345.
            """)
    @Bulkhead
    @Retry(maxRetries = 2, delay = 1, delayUnit = ChronoUnit.SECONDS, jitter = 500,
            maxDuration = 5, durationUnit = ChronoUnit.MINUTES,
            retryOn = RetriableException.class, abortOn = NonRetriableException.class)
    @CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.75,
            skipOn = {NonRetriableException.class, BulkheadException.class})
    String chat(@MemoryId String conversation, @UserMessage String question);

    /**
     * Lo que recibe el modelo cuando una herramienta lanza una excepción. Sin este método, Quarkus le
     * manda el mensaje de cualquier excepción y la escribe en el log como ERROR, también un "no existe".
     *
     * <ul>
     *   <li>Lo que no existe o un PK mal escrito no es un fallo: es la respuesta. Su mensaje va al
     *       modelo ("No existe el paquete EP99"), que se lo cuenta al usuario.
     *   <li>Lo demás sí es un fallo: va al log con su traza, y el modelo recibe un texto genérico, sin
     *       el mensaje (puede llevar SQL o nombres internos que no tiene que repetir).
     * </ul>
     *
     * <p>{@code @HandleToolExecutionError} solo vale en un método estático de la interfaz que recibe el
     * {@code Throwable} (y opcionalmente el contexto) y devuelve el texto para el modelo.
     */
    @HandleToolExecutionError
    static String toolFailed(Throwable error) {
        if (error instanceof ResourceNotFoundException || error instanceof InvalidKpException) {
            return error.getMessage();
        }
        Logger.getLogger(MasterAssistant.class).error("Una herramienta del asistente ha fallado", error);
        return "La consulta ha fallado por un error interno. Dile al usuario que no se ha podido consultar.";
    }
}
