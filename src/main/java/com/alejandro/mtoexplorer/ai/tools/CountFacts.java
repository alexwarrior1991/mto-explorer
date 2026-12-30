package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.service.model.Breakdown;

import java.util.List;

/**
 * Un recuento por valores, de más a menos. {@code total} son las filas, no la suma: una con dos códigos
 * cuenta en los dos. Solo van los valores más usados, hasta {@link ToolSupport#MAX_ROWS};
 * {@code valuesNotShown} dice cuántos valores faltan, para que el modelo no los dé por inexistentes.
 */
public record CountFacts(long total, List<ValueCount> values, int valuesNotShown) {

    static CountFacts of(Breakdown breakdown) {
        List<ValueCount> all = breakdown.values();
        return new CountFacts(breakdown.total(), all.stream().limit(ToolSupport.MAX_ROWS).toList(),
                Math.max(0, all.size() - ToolSupport.MAX_ROWS));
    }
}
