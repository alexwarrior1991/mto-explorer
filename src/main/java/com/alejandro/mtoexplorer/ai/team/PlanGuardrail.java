package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailRequest;
import dev.langchain4j.guardrail.OutputGuardrailResult;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Comprueba el plan antes de convertirlo en un {@link Plan}, y si no vale le pide otro al modelo. Ollama
 * obliga al modelo a cumplir el esquema; otro proveedor, o un modelo que corta la respuesta, no. Y ningún
 * esquema dice que un plan sin encargos solo vale si la pregunta no va de estos datos.
 *
 * <p>Sin esto, un plan que no es JSON acaba en una excepción que lleva dentro lo que ha escrito el modelo, y
 * con ella en el log y en la traza. Por eso el motivo de aquí no cita la respuesta.
 */
@ApplicationScoped
public class PlanGuardrail implements OutputGuardrail {

    /** EP11A, ep11a o "EP 11A": el número y la letra. */
    private static final Pattern PACKAGE = Pattern.compile("\\bEP ?(\\d+)([A-Z]?)\\b", Pattern.CASE_INSENSITIVE);

    /** Las descripciones solo las ven las herramientas del catálogo. */
    private static final Pattern MEANING = Pattern.compile("\\bsignifica|\\bquieren? decir\\b", Pattern.CASE_INSENSITIVE);

    private final ObjectMapper json;

    PlanGuardrail(ObjectMapper json) {
        this.json = json;
    }

    /** Con la petición, y no solo con la respuesta: hace falta la pregunta. */
    @Override
    public OutputGuardrailResult validate(OutputGuardrailRequest request) {
        Plan plan = read(request.responseFromLLM().aiMessage().text());
        if (!isComplete(plan)) {
            return reprompt("El plan no es válido", "Eso no es un plan válido. Devuelve solo el JSON pedido, completo, "
                    + "con al menos un encargo y no más de " + Plan.MAX_TASKS + ", y en cada uno un especialista y una "
                    + "frase.");
        }
        String question = (String) request.requestParams().variables().get("question");
        String tasks = plan.tasks().stream().map(Plan.Assignment::task).collect(Collectors.joining(" "));
        Set<String> invented = invented(question, tasks);
        if (!invented.isEmpty()) {
            // Se le dice cuáles. El primer texto acaba en la excepción; el segundo solo lo ve el modelo.
            return reprompt("El plan añade paquetes a la pregunta", "La pregunta no nombra "
                    + String.join(", ", invented) + ". Repite el plan sin nombrarlos: si la pregunta no nombra ningún "
                    + "paquete, es que los quiere todos, y los encargos tampoco nombran ninguno.");
        }
        if (!plan.offTopic() && !packages(tasks).containsAll(packages(question))) {
            return reprompt("El plan se deja paquetes de la pregunta", "Los encargos no nombran todos los paquetes de "
                    + "la pregunta. Repite el plan con ellos.");
        }
        if (!plan.offTopic() && MEANING.matcher(question).find()
                && plan.tasks().stream().noneMatch(a -> a.specialist() == Specialist.CATALOG)) {
            return reprompt("El plan no pregunta por el significado", "La pregunta pide qué significa algo, y eso solo "
                    + "lo sabe CATALOG. Repite el plan con los mismos encargos y añade otro al final, para CATALOG, "
                    + "que pregunte qué significa. Si necesita lo que averigüen los otros, con usesPrevious.");
        }
        return success();
    }

    /** Null si no es un plan. */
    private Plan read(String text) {
        try {
            return json.readValue(text == null ? "" : text, Plan.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static boolean isComplete(Plan plan) {
        return plan != null && plan.tasks() != null
                && (plan.offTopic() || !plan.tasks().isEmpty())
                && plan.tasks().size() <= Plan.MAX_TASKS
                && plan.tasks().stream().allMatch(a ->
                        a != null && a.specialist() != null && a.task() != null && !a.task().isBlank());
    }

    /**
     * Un paquete de más o de menos cambia la respuesta sin que se note. A "¿Qué códigos de cimentación hay?", el
     * modelo real le añadió cuatro, uno de ellos inexistente.
     *
     * <p>Los de más se comparan solo por el número: "los EP 4, 5 y 6" no escribe EP5, y está bien.
     */
    private static Set<String> invented(String question, String tasks) {
        return PACKAGE.matcher(tasks).results()
                .filter(ep -> !Pattern.compile("(?<!\\d)" + ep.group(1) + "(?!\\d)").matcher(question).find())
                .map(PlanGuardrail::code).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> packages(String text) {
        return PACKAGE.matcher(text).results().map(PlanGuardrail::code).collect(Collectors.toSet());
    }

    private static String code(MatchResult ep) {
        return ("EP" + ep.group(1) + ep.group(2)).toUpperCase(Locale.ROOT);
    }
}
