package com.alejandro.mtoexplorer.ai;

import java.util.Locale;

/**
 * Dónde corre el modelo del asistente: {@code mto.ai.provider} en application.yml, o la variable de
 * entorno {@code MTO_AI_PROVIDER}. El mismo valor elige la extensión de LangChain4j
 * ({@code quarkus.langchain4j.chat-model.provider}).
 */
public enum AiProvider {

    /** Ollama en esta máquina: nada sale de ella. Es el valor por defecto. */
    OLLAMA("quarkus.langchain4j.ollama.chat-model.model-id",
            "Comprueba que Ollama está arrancado y que el modelo está descargado: ollama pull %s"),

    /**
     * Claude, en la API de Anthropic. ⚠️ Lo que devuelven las herramientas (vías, estaciones, PK,
     * seccionadores…) sale de la máquina hacia los servidores de Anthropic.
     */
    ANTHROPIC("quarkus.langchain4j.anthropic.chat-model.model-name",
            "Comprueba la clave (ANTHROPIC_API_KEY), que el modelo %s existe y que hay salida a api.anthropic.com");

    private final String modelProperty;
    private final String hint;

    AiProvider(String modelProperty, String hint) {
        this.modelProperty = modelProperty;
        this.hint = hint;
    }

    /** La propiedad de Quarkus con el modelo de este proveedor. */
    public String modelProperty() {
        return modelProperty;
    }

    /** Qué revisar cuando el modelo no contesta. */
    public String hint(String model) {
        return hint.formatted(model);
    }

    /** Como se escribe en la configuración: "ollama", "anthropic". */
    public String configName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
