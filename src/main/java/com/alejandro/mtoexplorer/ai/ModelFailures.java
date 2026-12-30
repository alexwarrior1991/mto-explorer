package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import dev.langchain4j.exception.LangChain4jException;
import jakarta.ws.rs.ProcessingException;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;

import java.time.Duration;

/**
 * Convierte los fallos del modelo y de su tolerancia a fallos (fase 7) en excepciones de negocio, que dicen qué
 * modelo es y qué hacer. Lo usan el asistente y el equipo de agentes: detrás de los dos está el mismo modelo.
 */
public class ModelFailures {

    /**
     * Cuándo volver a preguntar si el modelo está ocupado. No se sabe cuánto le queda a la pregunta
     * que está contestando (en CPU, de segundos a minutos): es una sugerencia, no una promesa.
     */
    static final Duration BUSY_RETRY_AFTER = Duration.ofSeconds(10);

    private final AiProvider provider;
    private final String model;
    private final Duration circuitOpen;

    /**
     * El modelo se lee de la propiedad de su proveedor ({@link AiProvider#modelProperty()}) con la API
     * de MicroProfile Config: con {@code @ConfigProperty} habría que inyectar las dos, y la del
     * proveedor que no se usa no dice nada.
     */
    public ModelFailures(ExplorerConfig explorerConfig, Config config) {
        this.provider = explorerConfig.ai().provider();
        this.model = config.getValue(provider.modelProperty(), String.class);
        this.circuitOpen = Duration.ofSeconds(explorerConfig.ai().circuitOpenSeconds());
    }

    /**
     * Si ha fallado el modelo, y no la pregunta ni una herramienta. {@link LangChain4jException}: el proveedor ha
     * contestado con un error (modelo no descargado, clave mala, sin herramientas…). {@link ProcessingException}:
     * no se ha podido hablar con él (Ollama apagado, sin red, timeout).
     */
    public static boolean isFromTheModel(Throwable error) {
        return error instanceof LangChain4jException || error instanceof ProcessingException;
    }

    /** La de negocio que le corresponde, o la misma si no es un fallo del modelo. */
    public RuntimeException translate(RuntimeException error) {
        if (error instanceof BulkheadException) {
            return new AssistantBusyException(BUSY_RETRY_AFTER, error);
        }
        if (error instanceof CircuitBreakerOpenException) {
            return new AssistantPausedException(provider, model, circuitOpen, error);
        }
        return isFromTheModel(error) ? new AssistantUnavailableException(provider, model, error) : error;
    }

    AiProvider provider() {
        return provider;
    }

    String model() {
        return model;
    }
}
