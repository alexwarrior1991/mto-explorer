package com.alejandro.mtoexplorer.repository.projection;

/** Resumen de una medida: cuántas filas la tienen, y su mínimo, máximo y media (null si no hay ninguna). */
public record MeasureSummary(long count, Double min, Double max, Double average) {
}
