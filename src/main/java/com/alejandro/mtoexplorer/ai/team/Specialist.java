package com.alejandro.mtoexplorer.ai.team;

import java.util.stream.Stream;

/** A quién puede repartir trabajo el {@link Coordinator}, y quién contesta cada encargo. */
public enum Specialist {
    /** {@link ProfileSpecialist} */
    PROFILES,
    /** {@link SectioningSpecialist} */
    SECTIONING,
    /** {@link CatalogSpecialist} */
    CATALOG;

    /**
     * Cuántas veces seguidas puede pedir consultas antes de contestar. Medido con el modelo real: 57 de 60 encargos
     * se resolvieron en 4 o menos, y los que pasaron de 7 repetían la misma llamada una y otra vez.
     */
    public static final int MAX_ROUNDS = 6;

    /** El nombre de un agente ({@code @Agent(name = …)}) es el del especialista. */
    static boolean isNamed(String agent) {
        return Stream.of(values()).anyMatch(specialist -> specialist.name().equals(agent));
    }
}
