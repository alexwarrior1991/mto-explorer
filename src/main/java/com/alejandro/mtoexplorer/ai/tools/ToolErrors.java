package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.kp.InvalidKpException;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

import java.util.function.Function;

/**
 * Qué recibe un modelo cuando una herramienta no contesta. Hay tres casos, y LangChain4j los trata por
 * separado:
 * <ol>
 *   <li>la herramienta se ejecuta y falla: {@link #failed};
 *   <li>los argumentos no encajan (un campo que no está en el enum) y no se llega a ejecutar:
 *       {@link #badArguments};
 *   <li>la herramienta no existe, se la ha inventado: {@link UnknownTool}.
 * </ol>
 * En los tres, el modelo recibe un texto con el que puede corregirse o contárselo al usuario. Sin
 * decirlo, los dos últimos lanzan una excepción que tira toda la pregunta.
 */
public final class ToolErrors {

    private static final Logger LOG = Logger.getLogger(ToolErrors.class);

    private ToolErrors() {
    }

    /**
     * <ul>
     *   <li>Lo que no existe, un PK mal escrito o una búsqueda incompleta no es un fallo: es la respuesta.
     *       Su mensaje va al modelo ("No existe el paquete EP99"), que se lo cuenta al usuario.
     *   <li>Lo demás sí es un fallo: va al log con su traza, y el modelo recibe un texto genérico, sin
     *       el mensaje (puede llevar SQL o nombres internos que no tiene que repetir).
     * </ul>
     */
    public static String failed(Throwable error) {
        if (error instanceof ResourceNotFoundException || error instanceof InvalidKpException
                || error instanceof InvalidSearchException) {
            return error.getMessage();
        }
        LOG.error("Una herramienta del asistente ha fallado", error);
        return "La consulta ha fallado por un error interno. Dile al usuario que no se ha podido consultar.";
    }

    /** Los valores válidos ya los tiene: van en la descripción de la herramienta. */
    public static String badArguments(ToolExecutionRequest call) {
        LOG.debugf("Argumentos no válidos en la herramienta %s", call.name());
        return ("Los argumentos de %s no valen: %s. No se ha consultado nada. Vuelve a llamarla con los valores "
                + "escritos exactamente como en su definición, y sin los parámetros opcionales que no uses.")
                .formatted(call.name(), call.arguments());
    }

    /**
     * Se declara en {@code @RegisterAiService(toolHallucinationStrategy = …)}. Es un bean porque Quarkus lo
     * inyecta; solo lo usa el agente que lo declara.
     */
    @ApplicationScoped
    public static class UnknownTool implements Function<ToolExecutionRequest, ToolExecutionResultMessage> {

        @Override
        public ToolExecutionResultMessage apply(ToolExecutionRequest call) {
            LOG.debugf("El modelo se ha inventado la herramienta %s", call.name());
            return ToolExecutionResultMessage.from(call, "No existe la herramienta " + call.name()
                    + ". Usa solo las que tienes; si ninguna sirve, di que ese dato no lo puedes consultar.");
        }
    }
}
