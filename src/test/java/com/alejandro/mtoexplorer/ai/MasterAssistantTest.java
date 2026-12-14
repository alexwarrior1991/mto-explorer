package com.alejandro.mtoexplorer.ai;

import com.alejandro.mtoexplorer.kp.InvalidKpException;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Qué recibe el modelo cuando falla una herramienta: un método estático, se prueba sin Quarkus. */
class MasterAssistantTest {

    @Test
    void whatDoesNotExistIsTheAnswer() {
        assertEquals("No existe el paquete EP99",
                MasterAssistant.toolFailed(new ResourceNotFoundException("el paquete", "EP99")));
    }

    @Test
    void aWrongKpIsTheAnswerToo() {
        InvalidKpException e = assertThrows(InvalidKpException.class, () -> Kp.parse("doce"));
        assertEquals(e.getMessage(), MasterAssistant.toolFailed(e));
    }

    @Test
    void anUnexpectedErrorDoesNotReachTheModel() {
        String text = MasterAssistant.toolFailed(new IllegalStateException("select * from profile: timeout"));
        assertFalse(text.contains("select"), text);
    }
}
