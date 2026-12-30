package com.alejandro.mtoexplorer.ai.team;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Comprueba, sin modelo, que las cifras, los PK, las vías y los códigos de una respuesta están en los datos.
 *
 * <p>Comprueba que <b>están</b>, no que estén bien colocados: si la respuesta le da a un seccionador la función
 * de otro, las dos están en los datos y aquí no se ve. Tampoco ve lo que falta, ni lo que se dice con palabras
 * ("no hay ninguno"). Lo que caza es lo inventado y lo mal copiado.
 */
final class FactCheck {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Lo que alarga una palabra: "EP1" no está en "EP11A", ni "LoadB/IO" en "LoadB/IO-pr". */
    private static final String NOT_AFTER = "(?<![\\p{L}\\d_]|[\\p{L}\\d_][-+/.,:])";
    private static final String NOT_BEFORE = "(?![\\p{L}\\d_]|[-+/.,:][\\p{L}\\d_])";

    /** El número de un elemento de una lista, "1. " o "- **2)** ", no es un dato. */
    private static final Pattern LIST_NUMBER = Pattern.compile("(?m)^[ \\t>#-]*\\d{1,2}[.)][ \\t]+(?=\\S)");
    private static final Pattern ORDINAL = Pattern.compile("\\d+\\.?[ºª]");
    /** Con su apellido si lo lleva, "TRACK 1 MOM": hay varias con el mismo número. */
    private static final Pattern TRACK =
            Pattern.compile("(?i:TRACK)\\s+[\\p{L}\\d]*\\d[\\p{L}\\d]*(?:\\s+(?!PK|EP)[A-Z]{2,4}" + NOT_BEFORE + ")?");
    private static final Pattern KP = Pattern.compile("(\\d+)\\+(\\d+(?:[.,]\\d+)?)");
    private static final Pattern NUMBER = Pattern.compile("([-+]?\\d+(?:[.,]\\d+)*)(?:mm|cm|km|m|%)?");
    private static final Pattern THOUSANDS = Pattern.compile("[-+]?\\d{1,3}(?:([.,])\\d{3})(?:\\1\\d{3})*(?:[.,]\\d+)?");
    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");
    /** Un código sin cifras, "S/A" o "LoadB/IO": dos mayúsculas y un separador. "AC" o "PK" son palabras. */
    private static final Pattern CODE = Pattern.compile("(?=.*\\p{Lu}.*\\p{Lu}).*[\\p{L}][-/]\\p{L}.*");
    private static final Pattern CAPITALIZED_WORDS = Pattern.compile("\\p{Lu}?\\p{Ll}+(?:[-/]\\p{Lu}?\\p{Ll}+)*");

    private final String text;
    private final Set<BigDecimal> numbers = new HashSet<>();
    private final Set<BigDecimal> kps = new HashSet<>();

    private FactCheck(Collection<String> data) {
        text = data.stream().map(FactCheck::plain).collect(Collectors.joining("\n"));
        words(text).forEach(word -> {
            kp(word).ifPresent(kps::add);
            numbers.addAll(readings(word));
        });
    }

    /** Lo que la respuesta dice y los datos no, tal como lo dice y una vez cada cosa. */
    static List<String> notFound(String answer, Collection<String> data) {
        return new FactCheck(data).notFoundIn(answer);
    }

    /** Un resultado sin redactar: el modelo ha repetido el JSON de la herramienta, o no ha escrito nada. */
    static boolean isRaw(String answer) {
        String body = answer.strip().replaceFirst("^```\\w*", "").replaceFirst("```$", "");
        try {
            JsonNode json = JSON.readTree(body);
            return body.isBlank() || json.isContainerNode();
        } catch (JsonProcessingException written) {
            return false;
        }
    }

    private List<String> notFoundIn(String answer) {
        String rest = LIST_NUMBER.matcher(plain(answer)).replaceAll("");
        rest = ORDINAL.matcher(rest).replaceAll(" ");
        Set<String> missing = new LinkedHashSet<>();
        Matcher tracks = TRACK.matcher(rest);
        while (tracks.find()) {
            if (!isWritten(tracks.group())) {
                missing.add(tracks.group());
            }
        }
        words(tracks.replaceAll(" ")).filter(word -> isFact(word) && !isFound(word)).forEach(missing::add);
        return List.copyOf(missing);
    }

    private static boolean isFact(String word) {
        return HAS_DIGIT.matcher(word).find()
                || CODE.matcher(word).matches() && !CAPITALIZED_WORDS.matcher(word).matches();
    }

    private boolean isFound(String word) {
        if (isWritten(word) || kp(word).filter(kps::contains).isPresent()
                || readings(word).stream().anyMatch(this::isKnown)) {
            return true;
        }
        // "EP4/EP5": dos cosas juntas. En "LoadB/PP", un trozo no dice nada por sí solo, así que no vale.
        String[] parts = word.split("[/,]");
        return parts.length > 1 && !NUMBER.matcher(word).matches()
                && Stream.of(parts).allMatch(part -> isFact(part) && isFound(part));
    }

    private boolean isWritten(String word) {
        String spaced = Stream.of(word.split("\\s+")).map(Pattern::quote).collect(Collectors.joining("\\s+"));
        return Pattern.compile(NOT_AFTER + spaced + NOT_BEFORE, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(text).find();
    }

    /** Vale redondear, si se ven los decimales. 63 por 62,7 no: parecería un recuento. */
    private boolean isKnown(BigDecimal number) {
        return numbers.contains(number) || number.scale() > 0 && numbers.stream()
                .anyMatch(known -> known.setScale(number.scale(), RoundingMode.HALF_UP).compareTo(number) == 0);
    }

    /** Sin las marcas de Markdown, y con un solo guion: un modelo escribe varios que parecen el mismo. */
    private static String plain(String text) {
        return text.replaceAll("[*`]", "")
                .replaceAll("[\\u2010\\u2011\\u2212]", "-")
                .replaceAll("[\\u2013\\u2014]", " ")
                .replaceAll("\\bEP\\s+(?=\\d)", "EP");
    }

    private static Stream<String> words(String text) {
        return Stream.of(text.split("[\\s|\"=\\[\\]{}]+")).map(FactCheck::trim).filter(word -> !word.isEmpty());
    }

    private static String trim(String word) {
        String trimmed = word.replaceAll("^[^\\p{L}\\d+-]+|[^\\p{L}\\d%]+$", "");
        return trimmed.contains("(") && !trimmed.contains(")") ? trimmed + ")" : trimmed;
    }

    private static Optional<BigDecimal> kp(String word) {
        Matcher kp = KP.matcher(word);
        return kp.matches()
                ? Optional.of(canonical(new BigDecimal(kp.group(1)).movePointRight(3)
                        .add(new BigDecimal(kp.group(2).replace(',', '.')))))
                : Optional.empty();
    }

    /** "1.947" puede ser mil novecientos cuarenta y siete o casi dos. Vale cualquiera que esté en los datos. */
    private static List<BigDecimal> readings(String word) {
        Matcher number = NUMBER.matcher(word);
        if (!number.matches()) {
            return List.of();
        }
        String digits = number.group(1);
        List<BigDecimal> readings = new ArrayList<>();
        Matcher thousands = THOUSANDS.matcher(digits);
        if (thousands.matches()) {
            readings.add(canonical(new BigDecimal(digits.replace(thousands.group(1), "").replace(',', '.'))));
        }
        if (digits.chars().filter(c -> c == '.' || c == ',').count() <= 1) {
            readings.add(canonical(new BigDecimal(digits.replace(',', '.'))));
        }
        return readings;
    }

    /** 62, 62.0 y 62.00 son el mismo número, pero no el mismo {@link BigDecimal}. */
    private static BigDecimal canonical(BigDecimal number) {
        BigDecimal stripped = number.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
