package com.alejandro.mtoexplorer.repository.criteria;

/**
 * Las filas con una medida entre dos límites, sin incluirlos: "más de 60" no cuenta los de 60 justos.
 * Solo {@code measure} es obligatorio.
 */
public record MeasureSearch<M extends QueryField>(String ep, String track, M measure, Double greaterThan,
                                                  Double lessThan) {

    /** "Menos de" enseña primero los más pequeños; en los demás casos, los más grandes. */
    public boolean smallestFirst() {
        return greaterThan == null && lessThan != null;
    }
}
