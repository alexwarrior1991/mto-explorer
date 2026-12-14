package com.alejandro.mtoexplorer.ai;

import dev.langchain4j.exception.LangChain4jException;
import io.quarkiverse.langchain4j.ChatMemoryRemover;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ProcessingException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.UUID;

/**
 * Lo que hay alrededor de {@link MasterAssistant}: abrir una conversación si no viene ninguna,
 * olvidarla, y convertir los fallos del modelo en {@link AssistantUnavailableException}.
 *
 * <p>Es bloqueante, como el asistente: se llama desde un worker, nunca desde el event loop.
 */
@ApplicationScoped
public class AssistantService {

    private final MasterAssistant assistant;
    private final String model;

    AssistantService(MasterAssistant assistant,
                     @ConfigProperty(name = "quarkus.langchain4j.ollama.chat-model.model-id") String model) {
        this.assistant = assistant;
        this.model = model;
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
            // LangChain4jException: Ollama ha contestado con un error (modelo no descargado, sin
            // herramientas…). ProcessingException: no se ha podido hablar con él (apagado, timeout).
            throw new AssistantUnavailableException(model, e);
        }
    }

    /** Borra la memoria de una conversación. Si no existe, no hace nada. */
    public void forget(String conversation) {
        ChatMemoryRemover.remove(assistant, conversation);
    }
}
