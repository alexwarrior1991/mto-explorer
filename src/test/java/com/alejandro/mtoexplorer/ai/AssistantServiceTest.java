package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.ModelNotFoundException;
import jakarta.ws.rs.ProcessingException;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Qué dice el 503 según dónde corre el modelo. Sin Quarkus: el asistente, la configuración y
 * {@code Config} son mocks.
 */
class AssistantServiceTest {

    @Test
    void ollamaSaysWhatToPull() {
        MasterAssistant assistant = mock(MasterAssistant.class);
        when(assistant.chat(anyString(), anyString()))
                .thenThrow(new ModelNotFoundException("model \"qwen3:8b\" not found, try pulling it first"));

        AssistantUnavailableException e = assertThrows(AssistantUnavailableException.class,
                () -> service(assistant, AiProvider.OLLAMA, "qwen3:8b").ask(null, "hola"));

        assertTrue(e.getMessage().contains("(ollama, modelo qwen3:8b)"), e.getMessage());
        assertTrue(e.getMessage().endsWith("ollama pull qwen3:8b"), e.getMessage());
    }

    @Test
    void claudeSaysToCheckTheKey() {
        MasterAssistant assistant = mock(MasterAssistant.class);
        when(assistant.chat(anyString(), anyString()))
                .thenThrow(new AuthenticationException("invalid x-api-key"));

        AssistantUnavailableException e = assertThrows(AssistantUnavailableException.class,
                () -> service(assistant, AiProvider.ANTHROPIC, "claude-haiku-5-5").ask(null, "hola"));

        assertTrue(e.getMessage().contains("(anthropic, modelo claude-haiku-5-5): invalid x-api-key"), e.getMessage());
        assertTrue(e.getMessage().contains("ANTHROPIC_API_KEY"), e.getMessage());
        assertFalse(e.getMessage().contains("ollama"), e.getMessage());
    }

    @Test
    void noNetworkIsAlsoUnavailable() {
        MasterAssistant assistant = mock(MasterAssistant.class);
        when(assistant.chat(anyString(), anyString()))
                .thenThrow(new ProcessingException(new ConnectException("Connection refused")));

        AssistantUnavailableException e = assertThrows(AssistantUnavailableException.class,
                () -> service(assistant, AiProvider.ANTHROPIC, "claude-haiku-5-5").ask("c1", "hola"));

        assertTrue(e.getMessage().contains("Connection refused"), e.getMessage());
    }

    @Test
    void anAnswerKeepsItsConversation() {
        MasterAssistant assistant = mock(MasterAssistant.class);
        when(assistant.chat("c1", "hola")).thenReturn("buenas");

        assertEquals(new Answer("c1", "buenas"), service(assistant, AiProvider.OLLAMA, "qwen3:8b").ask("c1", "hola"));
    }

    @Test
    void aFullBulkheadIsBusy() {
        MasterAssistant assistant = mock(MasterAssistant.class);
        when(assistant.chat(anyString(), anyString())).thenThrow(new BulkheadException("rejected from bulkhead"));

        AssistantBusyException e = assertThrows(AssistantBusyException.class,
                () -> service(assistant, AiProvider.OLLAMA, "qwen3:8b").ask(null, "hola"));

        assertEquals(AssistantService.BUSY_RETRY_AFTER, e.retryAfter());
    }

    @Test
    void anOpenCircuitIsPausedForItsDelay() {
        MasterAssistant assistant = mock(MasterAssistant.class);
        when(assistant.chat(anyString(), anyString()))
                .thenThrow(new CircuitBreakerOpenException("circuit breaker is open"));

        AssistantPausedException e = assertThrows(AssistantPausedException.class,
                () -> service(assistant, AiProvider.OLLAMA, "qwen3:8b").ask(null, "hola"));

        assertEquals(Duration.ofSeconds(30), e.retryAfter());
        assertTrue(e.getMessage().contains("durante 30 s"), e.getMessage());
        assertTrue(e.getMessage().endsWith("ollama pull qwen3:8b"), e.getMessage());
    }

    /** Lee el modelo de la propiedad de su proveedor, como en la aplicación. */
    private static AssistantService service(MasterAssistant assistant, AiProvider provider, String model) {
        ExplorerConfig explorerConfig = mock(ExplorerConfig.class);
        ExplorerConfig.Ai ai = mock(ExplorerConfig.Ai.class);
        when(explorerConfig.ai()).thenReturn(ai);
        when(ai.provider()).thenReturn(provider);
        when(ai.circuitOpenSeconds()).thenReturn(30);
        Config config = mock(Config.class);
        when(config.getValue(provider.modelProperty(), String.class)).thenReturn(model);
        return new AssistantService(assistant, explorerConfig, config);
    }
}
