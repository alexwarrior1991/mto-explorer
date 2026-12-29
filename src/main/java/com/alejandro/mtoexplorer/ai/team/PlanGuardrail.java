package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailResult;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Comprueba el plan antes de convertirlo en un {@link Plan}, y si no vale le pide otro al modelo. Ollama
 * obliga al modelo a cumplir el esquema; otro proveedor, o un modelo que corta la respuesta, no.
 *
 * <p>Sin esto, un plan que no es JSON acaba en una excepción que lleva dentro lo que ha escrito el modelo, y
 * con ella en el log y en la traza. Por eso el motivo de aquí no cita la respuesta.
 */
@ApplicationScoped
public class PlanGuardrail implements OutputGuardrail {

    private final ObjectMapper json;

    PlanGuardrail(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public OutputGuardrailResult validate(AiMessage answer) {
        return isValid(answer.text()) ? success()
                : reprompt("El plan no es válido", "Eso no es un plan válido. Devuelve solo el JSON pedido, completo, "
                        + "con un especialista y una frase en cada encargo.");
    }

    private boolean isValid(String text) {
        try {
            Plan plan = json.readValue(text == null ? "" : text, Plan.class);
            return plan != null && plan.assignments().stream()
                    .allMatch(a -> a != null && a.specialist() != null && a.task() != null && !a.task().isBlank());
        } catch (JsonProcessingException e) {
            return false;
        }
    }
}
