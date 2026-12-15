package com.alejandro.mtoexplorer.ai;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * El modelo de los tests, en lugar de Ollama: ningún test necesita Ollama ni un modelo descargado.
 *
 * <p>{@code @Alternative @Priority(1)}: hay dos beans {@link ChatModel}, el de Ollama (que crea la
 * extensión) y este; CDI elige la alternativa con prioridad, en todos los tests.
 *
 * <p>Cada test le da un guion: la respuesta a cada llamada, en orden. Una respuesta puede pedir una
 * herramienta ({@link #callTool}); entonces el asistente la ejecuta de verdad y vuelve a llamar al
 * modelo con el resultado, que es lo que se ve en {@link #requests()}.
 *
 * <p>Un paso también puede fallar ({@link #fail}, la tolerancia a fallos de la fase 7) o quedarse
 * pensando hasta que el test lo suelte ({@link #answerWhenReleased}, el bulkhead).
 */
@Alternative
@Priority(1)
@ApplicationScoped
public class ScriptedChatModel implements ChatModel {

    private final Deque<Function<ChatRequest, ChatResponse>> script = new ArrayDeque<>();
    private final List<ChatRequest> requests = new ArrayList<>();

    /**
     * El paso se ejecuta fuera del {@code synchronized}: uno que se queda esperando
     * ({@link #answerWhenReleased}) no debe bloquear a {@link #requests()} ni a otra llamada.
     */
    @Override
    public ChatResponse doChat(ChatRequest request) {
        Function<ChatRequest, ChatResponse> next;
        synchronized (this) {
            requests.add(request);
            next = script.poll();
        }
        if (next == null) {
            throw new IllegalStateException("El guion no tiene más respuestas");
        }
        return next.apply(request);
    }

    /** Empieza un guion nuevo y olvida las peticiones anteriores. */
    public synchronized ScriptedChatModel reset() {
        script.clear();
        requests.clear();
        return this;
    }

    public synchronized ScriptedChatModel then(Function<ChatRequest, ChatResponse> step) {
        script.add(step);
        return this;
    }

    /** El modelo pide ejecutar una herramienta con estos argumentos (JSON). */
    public ScriptedChatModel callTool(String tool, String arguments) {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id("call-" + tool).name(tool).arguments(arguments)
                .build();
        return then(request -> response(AiMessage.from(call)));
    }

    /** El modelo contesta con texto. */
    public ScriptedChatModel answer(Function<ChatRequest, String> text) {
        return then(request -> response(AiMessage.from(text.apply(request))));
    }

    /**
     * El modelo falla con esta excepción: {@code RateLimitException} es un proveedor saturado,
     * {@code ModelNotFoundException} un modelo sin descargar, {@code ProcessingException} Ollama apagado.
     */
    public ScriptedChatModel fail(Supplier<? extends RuntimeException> error) {
        return then(request -> {
            throw error.get();
        });
    }

    /**
     * El modelo se queda pensando: avisa en {@code started} al recibir la pregunta y no contesta
     * {@code text} hasta que el test abra {@code release} (como mucho, 30 s).
     */
    public ScriptedChatModel answerWhenReleased(CountDownLatch started, CountDownLatch release, String text) {
        return then(request -> {
            started.countDown();
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Nadie ha soltado al modelo en 30 s");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return response(AiMessage.from(text));
        });
    }

    public synchronized List<ChatRequest> requests() {
        return List.copyOf(requests);
    }

    /** El texto del último mensaje que recibió el modelo: tras una herramienta, su resultado. */
    public static String lastMessageText(ChatRequest request) {
        return switch (request.messages().getLast()) {
            case ToolExecutionResultMessage result -> result.text();
            case UserMessage user -> user.singleText();
            case AiMessage ai -> ai.text();
            case SystemMessage system -> system.text();
            default -> "";
        };
    }

    private static ChatResponse response(AiMessage message) {
        return ChatResponse.builder().aiMessage(message).build();
    }
}
