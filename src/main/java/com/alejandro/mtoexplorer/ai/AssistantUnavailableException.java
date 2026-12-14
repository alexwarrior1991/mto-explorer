package com.alejandro.mtoexplorer.ai;

/**
 * El modelo no ha podido contestar: Ollama no está arrancado o no tiene el modelo descargado, la clave
 * de Claude no vale, el modelo no sabe usar herramientas o ha tardado demasiado. No es un fallo de la
 * aplicación ni de la pregunta.
 */
public class AssistantUnavailableException extends RuntimeException {

    public AssistantUnavailableException(AiProvider provider, String model, Throwable cause) {
        super("El asistente no está disponible (" + provider.configName() + ", modelo " + model + "): "
                + rootMessage(cause) + ". " + provider.hint(model), cause);
    }

    /** El mensaje útil suele ser el de la causa más profunda ("Connection refused", "model not found"…). */
    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage();
    }
}
