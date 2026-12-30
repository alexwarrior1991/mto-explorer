package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailRequest;
import dev.langchain4j.guardrail.OutputGuardrailResult;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Comprueba la pregunta completada antes de que nadie la conteste. Un número que no ha dicho nadie, sea de un
 * paquete, de una vía o de un límite, cambia la pregunta, y la respuesta parecería buena: sería correcta, pero
 * de otra cosa.
 *
 * <p>También que esté completa de verdad: el modelo real devolvía "¿y de 65?" tal cual, y a veces se dejaba el
 * paquete.
 *
 * <p>Mira los números y no el nombre entero: "¿y en la 2?" es la TRACK 2, y nadie ha escrito "TRACK 2".
 */
@ApplicationScoped
public class InterpretationGuardrail implements OutputGuardrail {

    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** "¿y en la dos?" */
    private static final List<String> WORDS = List.of("cero", "uno", "dos", "tres", "cuatro", "cinco", "seis", "siete",
            "ocho", "nueve", "diez");
    private static final Pattern WORD = Pattern.compile("\\p{L}+");

    /** "¿Y en EP5?" sigue siendo media pregunta, y "¿Qué significa esa función?" también. */
    private static final Pattern HALF = Pattern.compile("^\\P{L}*y\\b|\\bes[aeo]s?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOW_MANY = Pattern.compile("cu[aá]nt[oa]s|n[uú]mero|cantidad|\\btotal\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern EVERYWHERE = Pattern.compile("\\bpaquetes?\\b|\\btod[oa]s?\\b|\\btotal\\b",
            Pattern.CASE_INSENSITIVE);

    private final ObjectMapper json;

    InterpretationGuardrail(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public OutputGuardrailResult validate(OutputGuardrailRequest request) {
        Interpretation interpretation = read(request.responseFromLLM().aiMessage().text());
        if (interpretation == null || interpretation.question() == null || interpretation.question().isBlank()) {
            return reprompt("La interpretación no es válida", "Eso no es válido. Devuelve solo el JSON pedido, con la "
                    + "pregunta completa.");
        }
        if (!interpretation.dependsOnPrevious()) {
            return success();
        }
        Map<String, Object> variables = request.requestParams().variables();
        String asked = (String) variables.get("asked");
        Turn last = (Turn) variables.get("previous");
        String said = String.join(" ", asked, last.question(), last.answer());
        String question = interpretation.question();
        Set<String> invented = numbers(question);
        invented.removeAll(numbers(said));
        if (!invented.isEmpty()) {
            return reprompt("La interpretación añade números a la pregunta", "En la conversación no aparece "
                    + String.join(", ", invented) + ". Escribe otra vez la pregunta, solo con lo que se ha dicho.");
        }
        if (HALF.matcher(question).find()) {
            return reprompt("La pregunta sigue a medias", "Esa pregunta sigue a medias: quien no ha visto la "
                    + "conversación no sabe de qué se habla. Escribe una sola pregunta, entera, sin empezar por \"y\" "
                    + "ni decir \"ese\". Si el usuario pregunta lo mismo que antes de otra cosa, es la pregunta "
                    + "anterior con esa otra cosa; si pregunta algo distinto, es la suya, diciendo de qué y de qué "
                    + "paquete.");
        }
        if (HOW_MANY.matcher(question).find() && !HOW_MANY.matcher(asked + last.question()).find()) {
            return reprompt("La interpretación pide una cifra", "El usuario no pregunta cuántos: pregunta cuáles, o "
                    + "qué. Escribe otra vez la pregunta, con sus palabras.");
        }
        Set<String> packages = PlanGuardrail.packages(last.question());
        if (!packages.isEmpty() && PlanGuardrail.packages(question).isEmpty() && !EVERYWHERE.matcher(asked).find()
                && !PlanGuardrail.MEANING.matcher(question).find()) {
            return reprompt("La interpretación se deja el paquete", "La conversación es de "
                    + String.join(", ", packages) + " y tu pregunta no lo dice. Escríbela otra vez, con el paquete.");
        }
        return success();
    }

    private static Set<String> numbers(String text) {
        return Stream.concat(NUMBER.matcher(text).results().map(MatchResult::group),
                        WORD.matcher(text).results().map(word -> WORDS.indexOf(word.group().toLowerCase(Locale.ROOT)))
                                .filter(number -> number >= 0).map(String::valueOf))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** Null si no es una interpretación. */
    private Interpretation read(String text) {
        try {
            return json.readValue(text == null ? "" : text, Interpretation.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
