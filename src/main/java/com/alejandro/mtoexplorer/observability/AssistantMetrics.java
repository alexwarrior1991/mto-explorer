package com.alejandro.mtoexplorer.observability;

import dev.langchain4j.observability.api.event.ToolExecutedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * Qué herramientas usa el modelo: {@code mto.assistant.tool.calls}, un Counter por herramienta
 * (etiqueta {@code tool}).
 *
 * <p>quarkus-langchain4j ya mide cada pregunta ({@code langchain4j.aiservices.*}) y cada llamada al
 * modelo ({@code gen_ai.client.*}, con los tokens), y deja un span por herramienta. Lo que no da es
 * cuántas veces se usa cada una. Para eso publica los eventos de LangChain4j como eventos CDI: basta
 * con un {@code @Observes}, sin tocar {@code MasterTools}.
 *
 * <p>El evento sale también cuando la herramienta falla: lo que vuelve al modelo es el texto de
 * {@code MasterAssistant.toolFailed}. Cuenta llamadas, no aciertos.
 */
@ApplicationScoped
public class AssistantMetrics {

    private final MeterRegistry registry;

    AssistantMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    void onTool(@Observes ToolExecutedEvent event) {
        registry.counter("mto.assistant.tool.calls", "tool", event.request().name()).increment();
    }
}
