package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import dev.langchain4j.exception.LangChain4jException;
import io.quarkiverse.langchain4j.ChatMemoryRemover;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.ws.rs.ProcessingException;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.jboss.logging.Logger;

import java.net.URLEncoder;
import java.time.Duration;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Lo que hay alrededor de {@link MasterAssistant}: abrir una conversación si no viene ninguna,
 * olvidarla, y convertir los fallos del modelo y de su tolerancia a fallos (fase 7) en excepciones de
 * negocio: {@link AssistantUnavailableException}, {@link AssistantBusyException} y
 * {@link AssistantPausedException}. Las de Fault Tolerance no salen de aquí: {@code api/} no sabe que
 * existen.
 *
 * <p>Cada conversación es de un usuario (fase 8). El cliente ve un id; la memoria se guarda con
 * {@link #memoryId usuario e id}, así que otro usuario con el mismo id empieza una conversación nueva y
 * vacía: ni la lee, ni la borra, ni sabe que existe. El usuario llega como parámetro y no de
 * {@code SecurityIdentity}: así el servicio no depende de cómo se autentica la petición, y un test
 * puede preguntar como dos usuarios.
 *
 * <p>Es bloqueante, como el asistente: se llama desde un worker, nunca desde el event loop.
 */
@ApplicationScoped
public class AssistantService {

    private static final Logger LOG = Logger.getLogger(AssistantService.class);

    /**
     * Cuándo volver a preguntar si el modelo está ocupado. No se sabe cuánto le queda a la pregunta
     * que está contestando (en CPU, de segundos a minutos): es una sugerencia, no una promesa.
     */
    static final Duration BUSY_RETRY_AFTER = Duration.ofSeconds(10);

    private final MasterAssistant assistant;
    private final AiProvider provider;
    private final String model;
    private final Duration circuitOpen;

    /**
     * El modelo se lee de la propiedad de su proveedor ({@link AiProvider#modelProperty()}) con la API
     * de MicroProfile Config: con {@code @ConfigProperty} habría que inyectar las dos, y la del
     * proveedor que no se usa no dice nada.
     */
    AssistantService(MasterAssistant assistant, ExplorerConfig explorerConfig, Config config) {
        this.assistant = assistant;
        this.provider = explorerConfig.ai().provider();
        this.model = config.getValue(provider.modelProperty(), String.class);
        this.circuitOpen = Duration.ofSeconds(explorerConfig.ai().circuitOpenSeconds());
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
     * @param user         quien pregunta; la conversación es suya
     * @param conversation null o vacío para empezar una conversación nueva
     * @throws AssistantUnavailableException si el modelo no contesta (tras los reintentos)
     * @throws AssistantBusyException         si el modelo ya está contestando todas las que puede
     * @throws AssistantPausedException       si el modelo ha fallado varias veces seguidas
     */
    public Answer ask(String user, String conversation, String question) {
        String id = conversation == null || conversation.isBlank() ? UUID.randomUUID().toString() : conversation;
        try {
            return new Answer(id, assistant.chat(memoryId(user, id), question));
        } catch (BulkheadException e) {
            throw new AssistantBusyException(BUSY_RETRY_AFTER, e);
        } catch (CircuitBreakerOpenException e) {
            throw new AssistantPausedException(provider, model, circuitOpen, e);
        } catch (LangChain4jException | ProcessingException e) {
            // LangChain4jException: el proveedor ha contestado con un error (modelo no descargado,
            // clave mala, sin herramientas…). ProcessingException: no se ha podido hablar con él
            // (Ollama apagado, sin red, timeout).
            throw new AssistantUnavailableException(provider, model, e);
        }
    }

    /** Borra la memoria de una conversación de ese usuario. Si no existe, no hace nada. */
    public void forget(String user, String conversation) {
        ChatMemoryRemover.remove(assistant, memoryId(user, conversation));
    }

    /**
     * La clave de la memoria: {@code usuario/conversación}. El usuario va codificado como en una URL
     * ({@code /} pasa a {@code %2F}), así que la primera {@code /} siempre separa los dos: el usuario
     * {@code a/b} con la conversación {@code c} y el usuario {@code a} con la {@code b/c} no comparten
     * memoria. La usa también el equipo de agentes (fase 9), con su propia memoria.
     *
     * @throws IllegalArgumentException si no hay usuario: una conversación sin dueño sería de todos
     */
    public static String memoryId(String user, String conversation) {
        if (user == null || user.isBlank()) {
            throw new IllegalArgumentException("Una conversación necesita un usuario");
        }
        return URLEncoder.encode(user, UTF_8) + "/" + conversation;
    }
}
