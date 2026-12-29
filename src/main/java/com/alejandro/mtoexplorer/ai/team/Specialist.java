package com.alejandro.mtoexplorer.ai.team;

/** A quién puede repartir trabajo el {@link Coordinator}, en el orden en que trabajan. */
public enum Specialist {
    /** {@link ProfileSpecialist} */
    PROFILES,
    /** {@link SectioningSpecialist} */
    SECTIONING,
    /** {@link CatalogSpecialist} */
    CATALOG
}
