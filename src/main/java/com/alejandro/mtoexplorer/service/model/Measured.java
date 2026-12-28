package com.alejandro.mtoexplorer.service.model;

import com.alejandro.mtoexplorer.repository.projection.MeasureSummary;

import java.util.List;

/** Las filas con una medida: el resumen de todas y las primeras, por valor. */
public record Measured<T>(MeasureSummary summary, List<T> first) {
}
