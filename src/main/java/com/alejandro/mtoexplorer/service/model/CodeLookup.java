package com.alejandro.mtoexplorer.service.model;

import com.alejandro.mtoexplorer.entity.Lov;

import java.util.List;

/**
 * Lo que hay en el catálogo para un texto: los códigos que son exactamente ese y los que lo contienen
 * (en el código o en la descripción), estos últimos por páginas.
 */
public record CodeLookup(List<Lov> exact, Page<Lov> containing) {
}
