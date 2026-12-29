package com.alejandro.mtoexplorer.ai.team;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Qué se da por comprobado y qué no. Un aviso falso es casi tan malo como un error: enseña a no leerlos. */
class FactCheckTest {

    /** Como lo que devuelven las herramientas. */
    private static final List<String> DATA = List.of("""
            { "total" : 1947, "notShown" : 1917, "first" : [ { "ep" : "EP11A", "track" : "TRACK 2 MOM",
              "profileId" : "72-2.17", "kp" : "72+934.1", "poleType" : "2HEB-260L", "function" : "LoadB/IO",
              "span" : 62.0, "stagger" : -20, "sectioning" : "S/A|A/S", "tangent" : "1:9" } ],
              "average" : 62.736, "description" : "Poste HEB-260(CP) (8,2m)" }""",
            "¿Qué vanos pasan de 60 m?");

    private static List<String> notFound(String answer) {
        return FactCheck.notFound(answer, DATA);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Hay 1947 perfiles", "Hay 1.947 perfiles", "Hay 1,947 perfiles.", "Faltan **1917**",
            "El vano es de 62 m", "de 62,0m", "62.00 metros", "La media es 62,7", "La media es 62.74 m",
            "Está en la TRACK 2 MOM, PK 72+934.1", "PK 72+934,10", "en el poste `72-2.17`", "(EP11A)", "ep11a",
            "Tipo 2HEB-260L", "función \"LoadB/IO\"", "S/A y A/S", "Poste HEB-260(CP) (8,2m)", "aguja 1:9",
            "descentramiento de -20", "descentramiento de −20", "un tipo 2HEB‑260L",
            // Lo dice la pregunta.
            "Los que pasan de 60 m",
            // Los números de una lista no son datos.
            "1. **TRACK 2**\n2. EP11A\n 3) S/A\n",
            "La 1ª ménsula",
            "En el EP 11A", "EP11A/62","Entre 60–62 m",
            // Palabras, no códigos.
            "El PK no está en el catálogo: Lámina de aire / Insulated Overlap", "No hay ninguno"})
    void whatIsInTheDataIsFound(String answer) {
        assertEquals(List.of(), notFound(answer));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Hay 1948 perfiles        | 1948",
            // Los datos traen una lista de uno: su tamaño no es un dato, o un 9 mal puesto valdría por haber 9 paquetes.
            "Hay 1 perfil             | 1",
            "El vano es de 63 m       | 63",
            "La media es 62,8         | 62,8",
            // Sin decimales no se da por redondeado: 63 sería también un recuento.
            "La media es 63           | 63",
            // El 3 está en los datos; la vía, no.
            "Está en la TRACK 9       | TRACK 9",
            "Está en la TRACK 1       | TRACK 1",
            "PK 72+934.2              | 72+934.2",
            "el poste 4-1.02          | 4-1.02",
            "en EP11B                 | EP11B",
            "Tipo HEB-260L            | HEB-260L",
            "función LoadB/PP         | LoadB/PP",
            "ménsula EMT-T            | EMT-T",
            "aguja 1:12               | 1:12",
            "descentramiento de -62   | -62"})
    void whatIsNotInTheDataIsTold(String answer, String expected) {
        assertEquals(List.of(expected), notFound(answer));
    }

    @Test
    void eachOneIsToldOnce() {
        assertEquals(List.of("EP7", "45"), notFound("EP7 tiene 45. Sí, 45 en EP7, y 1947 en EP11A."));
    }

    /** A veces el modelo repite lo que le ha devuelto la herramienta, sin redactar nada. */
    @Test
    void rawJsonIsNotAnAnswer() {
        assertTrue(FactCheck.isRaw(DATA.getFirst()));
        assertTrue(FactCheck.isRaw("```json\n[ { \"code\" : \"MP\" } ]\n```"));
        assertTrue(FactCheck.isRaw(" "));
        assertFalse(FactCheck.isRaw("La función es \"LoadB/IO\": un seccionador."));
        assertFalse(FactCheck.isRaw("[MOM-01] está en la TRACK 2"));
    }
}
