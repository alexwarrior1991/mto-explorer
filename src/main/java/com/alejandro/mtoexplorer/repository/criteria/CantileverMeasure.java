package com.alejandro.mtoexplorer.repository.criteria;

import com.alejandro.mtoexplorer.entity.Cantilever;

import java.util.function.Function;

/** Las medidas de una ménsula. STAGGER es el descentramiento; puede ser negativo. */
public enum CantileverMeasure implements QueryField {
    STAGGER("c.stagger", r -> r.stagger),
    CATENARY_HEIGHT("c.catenaryHeight", r -> r.catenaryHeight),
    CW_HEIGHT("c.cwHeight", r -> r.cwHeight),
    CW_ELEVATION("c.cwElevation", r -> r.cwElevation),
    WIND_DEFLECTION("c.windDeflection", r -> r.windDeflection),
    ARM_ANGLE("c.armAngle", r -> r.armAngle),
    STEADY_ARM_LENGTH("c.steadyArmLength", r -> r.steadyArmLength);

    private final String hql;
    private final Function<Cantilever, Double> getter;

    CantileverMeasure(String hql, Function<Cantilever, Double> getter) {
        this.hql = hql;
        this.getter = getter;
    }

    @Override
    public String hql() {
        return hql;
    }

    /** El valor de esta medida en una fila ya leída. */
    public Double of(Cantilever row) {
        return getter.apply(row);
    }
}
