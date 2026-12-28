package com.alejandro.mtoexplorer.repository.criteria;

/**
 * Dónde buscar (un paquete, una vía o todo) y, opcionalmente, qué valor tiene que tener un campo. Todo
 * es opcional: sin nada, son todos los paquetes. {@code value} no distingue mayúsculas; con
 * {@link com.alejandro.mtoexplorer.repository.projection.ValueCount#NO_VALUE} busca los que no tienen dato.
 */
public record FieldSearch<F extends QueryField>(String ep, String track, F field, String value) {
}
