package com.alejandro.mtoexplorer.ai.team;

import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationsTest {

    private final Conversations conversations = new Conversations();

    private String last(String id) {
        return conversations.last(id).question();
    }

    /** Con todas las vueltas, el modelo real se agarraba a la primera: de lo que se habla es de la última. */
    @Test
    void eachConversationRemembersItsLastTurn() {
        conversations.remember("ana/1", new Turn("a", "1"));
        conversations.remember("bob/1", new Turn("b", "2"));
        conversations.remember("ana/1", new Turn("c", "3"));

        assertEquals("c", last("ana/1"));
        assertEquals("b", last("bob/1"));
        assertSame(Turn.NONE, conversations.last("eva/1"));
    }

    @Test
    void aForgottenConversationStartsAgain() {
        conversations.remember("ana/1", new Turn("a", "1"));

        conversations.forget("ana/1");
        conversations.forget("no existe");

        assertSame(Turn.NONE, conversations.last("ana/1"));
    }

    /** Se va la que lleva más tiempo sin usarse, no la más antigua. */
    @Test
    void theLeastUsedConversationIsDroppedWhenThereAreTooMany() {
        IntStream.range(0, Conversations.MAX_CONVERSATIONS)
                .forEach(i -> conversations.remember("ana/" + i, new Turn("q", "a")));
        conversations.last("ana/0");

        conversations.remember("ana/una más", new Turn("q", "a"));

        assertEquals("q", last("ana/0"));
        assertSame(Turn.NONE, conversations.last("ana/1"));
    }

    /** De una lista de treinta filas, para entender la pregunta siguiente basta el principio. */
    @Test
    void aLongAnswerIsCut() {
        Turn turn = new Turn("q", "x".repeat(Turn.MAX_ANSWER + 1));

        assertTrue(turn.answer().startsWith("x".repeat(Turn.MAX_ANSWER)));
        assertTrue(turn.answer().endsWith("(sigue)"));
        assertEquals("x", new Turn("q", "x").answer());
    }
}
