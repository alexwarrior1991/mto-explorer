package com.alejandro.mtoexplorer.service.model;

import com.alejandro.mtoexplorer.repository.criteria.QueryField;

/** Cuántas filas del maestro de perfiles tienen un código en un campo, por paquete. */
public record CodeUse(QueryField field, Breakdown perEp) {
}
