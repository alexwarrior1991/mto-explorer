package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import dev.langchain4j.exception.LangChain4jException;
import io.quarkiverse.langchain4j.ChatMemoryRemover;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.ws.rs.ProcessingException;
import org.eclipse.microprofile.config.Config;
import org.jboss.logging.Logger;

import java.util.UUID;

/**
 * Lo que hay alrededor de {@link MasterAssistant}: abrir una conversación si no viene ninguna,
 * olvidarla, y convertir los fallos del modelo en {@link AssistantUnavailableException}.
 *
 * <p>Es bloqueante, como el asistente: se llama desde un worker, nunca desde el event loop.
 */
@ApplicationScoped
public class AssistantService {

    private static final Logger LOG = Logger.getLogger(AssistantService.class);

    private final MasterAssistant assistant;
    private final AiProvider provider;
    private final String model;

    /**
     * El modelo se lee de la propiedad de su proveedor ({@link AiProvider#modelProperty()}) con la API
     * de MicroProfile Config: con {@code @ConfigProperty} habría que inyectar las dos, y la del
     * proveedor que no se usa no dice nada.
     */
    AssistantService(MasterAssistant assistant, ExplorerConfig explorerConfig, Config config) {
        this.assistant = assistant;
        this.provider = explorerConfig.ai().provider();
        this.model = config.getValue(provider.modelProperty(), String.class);
    }

    /** Que se vea al arrancar qué modelo contesta y si los datos salen de la máquina. */
    void logProvider(@Observes StartupEvent event) {
        if (provider == AiProvider.OLLAMA) {
            LOG.infof("Asistente: Ollama, modelo %s (en esta máquina)", model);
        } else {
            LOG.warnf("Asistente: %s, modelo %s. Lo que devuelven las herramientas sale de esta máquina",
                    provider.configName(), model);
        }
    }

    /**
     * @param conversation null o vacío para empezar una conversación nueva
     * @throws AssistantUnavailableException si el modelo no contesta
     */
    public Answer ask(String conversation, String question) {
        String id = conversation == null || conversation.isBlank() ? UUID.randomUUID().toString() : conversation;
        try {
            return new Answer(id, assistant.chat(id, question));
        } catch (LangChain4jException | ProcessingException e) {
            // LangChain4jException: el proveedor ha contestado con un error (modelo no descargado,
            // clave mala, sin herramientas…). ProcessingException: no se ha podido hablar con él
            // (Ollama apagado, sin red, timeout).
            throw new AssistantUnavailableException(provider, model, e);
        }
    }

    /** Borra la memoria de una conversación. Si no existe, no hace nada. */
    public void forget(String conversation) {
        ChatMemoryRemover.remove(assistant, conversation);
    }
}
