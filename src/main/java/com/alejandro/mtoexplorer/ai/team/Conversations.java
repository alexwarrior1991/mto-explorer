package com.alejandro.mtoexplorer.ai.team;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lo último que se ha hablado en cada conversación, en memoria: se pierde al parar la aplicación, como la del
 * asistente.
 *
 * <p>Con la última pregunta basta, porque se guarda completa: arrastra lo que hacía falta de las anteriores. Con
 * las cinco últimas, el modelo real se agarraba a la primera: tras "¿y en la 2?", a "¿y seccionadores?" contestaba
 * por la vía 1.
 *
 * <p>No es la memoria de LangChain4j ({@code @MemoryId}). Esa guarda los mensajes de un agente con el modelo,
 * herramientas incluidas; aquí hay varios agentes por pregunta, y solo hace falta recordar qué se preguntó y qué
 * se contestó.
 *
 * <p>Las claves son las de {@code AssistantService.memoryId}: usuario y conversación.
 */
@ApplicationScoped
public class Conversations {

    static final int MAX_CONVERSATIONS = 1_000;

    /** Con {@code accessOrder}, la primera es la que lleva más tiempo sin usarse. */
    private final Map<String, Turn> turns = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Turn> eldest) {
            return size() > MAX_CONVERSATIONS;
        }
    };

    /** {@link Turn#NONE} si la conversación no existe. {@code synchronized} también al leer: leer cambia el orden. */
    synchronized Turn last(String id) {
        return turns.getOrDefault(id, Turn.NONE);
    }

    synchronized void remember(String id, Turn turn) {
        turns.put(id, turn);
    }

    synchronized void forget(String id) {
        turns.remove(id);
    }
}
