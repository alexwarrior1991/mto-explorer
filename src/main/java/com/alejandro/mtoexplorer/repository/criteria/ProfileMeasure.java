package com.alejandro.mtoexplorer.repository.criteria;

import com.alejandro.mtoexplorer.entity.Profile;

import java.util.function.Function;

/** Las medidas de un perfil. SPAN es el vano, en metros. */
public enum ProfileMeasure implements QueryField {
    SPAN("p.span", r -> r.span),
    HEIGHT_CANTILEVER_SUPPORT("p.heightCantileverSupport", r -> r.heightCantileverSupport),
    POLE_GAUGE_LOCATION("p.poleGaugeLocation", r -> r.poleGaugeLocation),
    RAIL_POLE_DISTANCE("p.railPoleDistance", r -> r.railPoleDistance);

    private final String hql;
    private final Function<Profile, Double> getter;

    ProfileMeasure(String hql, Function<Profile, Double> getter) {
        this.hql = hql;
        this.getter = getter;
    }

    @Override
    public String hql() {
        return hql;
    }

    /** El valor de esta medida en una fila ya leída. */
    public Double of(Profile row) {
        return getter.apply(row);
    }
}
