package com.alejandro.mtoexplorer.repository.projection;

/** Cuántas filas tienen un valor. */
public record ValueCount(String value, long count) {

    /** El valor de las filas que no lo tienen: cuentan igual. */
    public static final String NO_VALUE = "(sin dato)";

    /**
     * Lo que separa los códigos de una celda con varios, como {@code S/A|A/S} (docs/maestros.md): pasa en
     * el seccionamiento, el anclaje y la alimentación. La fila es de los dos: quien pregunta por
     * {@code S/A} espera encontrarla.
     */
    public static final String SEPARATOR = "|";
}
