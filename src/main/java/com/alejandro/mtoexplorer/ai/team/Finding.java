package com.alejandro.mtoexplorer.ai.team;

import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolExecution;

import java.util.List;

/**
 * Lo que ha contestado un especialista.
 *
 * @param task lo que se le ha pedido ({@link Briefing#task})
 * @param data lo que le han devuelto sus herramientas, tal cual. Es lo único que no ha escrito un modelo, y con
 *             ello se comprueba la respuesta
 */
public record Finding(Specialist specialist, String task, String text, List<String> data) {

    /** En lugar del hallazgo, si el especialista ha fallado: el redactor lo lee, y lo cuenta. */
    static final String NOTHING = "No he podido averiguarlo.";

    boolean isMissing() {
        return NOTHING.equals(text);
    }

    static Finding of(Briefing briefing, Result<String> found) {
        return new Finding(briefing.specialist(), briefing.task(), found.content(),
                found.toolExecutions().stream().map(ToolExecution::result).toList());
    }
}
