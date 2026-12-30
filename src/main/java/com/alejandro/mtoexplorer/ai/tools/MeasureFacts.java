package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.repository.projection.MeasureSummary;
import com.alejandro.mtoexplorer.service.model.Measured;

import java.util.List;
import java.util.function.Function;

/** Las filas con una medida: {@code count}, mínimo, máximo y media de todas, las primeras por valor y cuántas faltan. */
public record MeasureFacts<R>(long count, Double min, Double max, Double average, long notShown,
                              List<R> first) {

    static <T, R> MeasureFacts<R> of(Measured<T> measured, Function<T, R> row) {
        MeasureSummary summary = measured.summary();
        return new MeasureFacts<>(summary.count(), summary.min(), summary.max(), rounded(summary.average()),
                ToolSupport.missing(summary.count(), measured.first()),
                measured.first().stream().map(row).toList());
    }

    /** 47.123456789012 gasta contexto y no dice más que 47.123. */
    private static Double rounded(Double value) {
        return value == null ? null : Math.round(value * 1000) / 1000.0;
    }
}
