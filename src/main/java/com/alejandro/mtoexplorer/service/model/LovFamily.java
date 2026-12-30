package com.alejandro.mtoexplorer.service.model;

import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.ProfileField;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Las familias del catálogo de LOVs, con los campos del maestro de perfiles que usan sus códigos. Con
 * esto se sabe dónde se usa de verdad un código: la columna {@code EPS} del catálogo dice en qué paquetes
 * aparece, también en su leyenda, y para EMT-2T son 11 cuando solo 7 tienen ménsulas de ese tipo.
 */
public enum LovFamily {
    ANCHORAGE("Anchorage", ProfileField.ANCHORAGE),
    ANCHORAGE_FOUNDATION("AnchorageFoundation", ProfileField.ANCHORAGE_FOUNDATION),
    ASSEMBLY_CONFIGURATION("AssemblyConfiguration", ProfileField.ASSEMBLY_CONFIGURATION),
    CANTILEVER_TYPE("CantileverType", CantileverField.TYPE),
    DISCONNECTOR_FUNCTION("DisconnectorFunction", DisconnectorField.FUNCTION, ProfileField.SECTIONING_FEEDING),
    FOUNDATION("Foundation", ProfileField.FOUNDATION),
    POLE_TYPE("PoleType", ProfileField.POLE_TYPE),
    PORTAL("Portal", ProfileField.PORTAL),
    RETURN_SUPPORT("ReturnSupport", ProfileField.RETURN_SUPPORT),
    SECTIONING("Sectioning", ProfileField.SECTIONING),
    STEADY_ARM_TYPE("SteadyArmType", CantileverField.STEADY_ARM_TYPE),
    SUPPORT_TYPE("SupportType", ProfileField.SUPPORT_TYPE);

    private final String entity;
    private final List<QueryField> usedIn;

    LovFamily(String entity, QueryField... usedIn) {
        this.entity = entity;
        this.usedIn = List.of(usedIn);
    }

    /** Como se llama en la columna ENTIDAD del maestro. */
    public String entity() {
        return entity;
    }

    public List<QueryField> usedIn() {
        return usedIn;
    }

    /** Vacío si el maestro trae una familia que no está aquí. */
    public static Optional<LovFamily> of(String entity) {
        return Arrays.stream(values()).filter(f -> f.entity.equals(entity)).findFirst();
    }
}
