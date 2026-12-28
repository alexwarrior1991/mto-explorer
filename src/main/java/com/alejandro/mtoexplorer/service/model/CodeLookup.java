package com.alejandro.mtoexplorer.service.model;

import com.alejandro.mtoexplorer.entity.Lov;

import java.util.List;

/**
 * Lo que hay en el catálogo para un texto: los códigos que son justo ese, con dónde se usan, y los demás
 * que lo contienen en el código o en la descripción, por páginas.
 */
public record CodeLookup(List<UsedCode> exact, Page<Lov> containing) {

    /** Un código, y su uso en cada campo que puede llevarlo. Sin usos si su familia no se conoce. */
    public record UsedCode(Lov lov, List<CodeUse> uses) {
    }
}
