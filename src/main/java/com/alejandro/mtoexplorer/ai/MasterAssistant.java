package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.kp.InvalidKpException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import io.quarkiverse.langchain4j.HandleToolExecutionError;
import io.quarkiverse.langchain4j.RegisterAiService;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

/**
 * El asistente: una interfaz sin implementación. {@code @RegisterAiService} hace que Quarkus genere
 * el bean al compilar: cada llamada a {@link #chat} monta el mensaje de sistema, la memoria de la
 * conversación y la pregunta, se lo manda al modelo (Ollama, en application.yml) y, si el modelo pide
 * una herramienta de {@link MasterTools}, la ejecuta y le devuelve el resultado, hasta que el modelo
 * contesta con texto.
 *
 * <p>{@code @ApplicationScoped}: un bean {@code @RegisterAiService} es {@code @RequestScoped} si no se
 * dice otra cosa, y su memoria se borra al acabar cada petición HTTP. Aquí una conversación dura
 * varias peticiones (las une el {@code @MemoryId}), así que el bean vive toda la aplicación.
 */
@RegisterAiService(tools = MasterTools.class)
@ApplicationScoped
public interface MasterAssistant {

    /**
     * Sin llaves en el texto: {@code @SystemMessage} y {@code @UserMessage} son plantillas Qute, y una
     * llave abre una expresión.
     *
     * @param conversation identifica la conversación: los mensajes anteriores con el mismo id van al
     *                     modelo con la pregunta (ventana de quarkus.langchain4j.chat-memory)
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
