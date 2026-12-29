package com.alejandro.mtoexplorer.ai.team;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewTest {

    private static Review review(String text, String... data) {
        return Review.of("¿Cuántos hay?", text, List.of(new Finding(Specialist.PROFILES, "x", text, List.of(data))));
    }

    @Test
    void onlyWhatIsWrongIsCorrected() {
        assertTrue(review("Hay 7", "{ \"total\" : 2 }").canBeCorrected());
        assertFalse(review("Hay 2", "{ \"total\" : 2 }").canBeCorrected());
    }

    /** Ollama recorta sin avisar lo que no cabe en su contexto: el corrector arreglaría la respuesta a ciegas. */
    @Test
    void withMoreDataThanFitsItIsOnlyWarnedAbout() {
        Review review = review("Hay 7", "{ \"total\" : 2 }", "x".repeat(Review.MAX_DATA));

        assertFalse(review.canBeCorrected());
        assertTrue(review.warning().contains("7"));
    }
}
