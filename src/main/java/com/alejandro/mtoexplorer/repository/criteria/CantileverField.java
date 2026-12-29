package com.alejandro.mtoexplorer.repository.criteria;

/** Por qué se pueden contar y filtrar las ménsulas. Alias: c (ménsula), p (perfil), t (vía), e (paquete). */
public enum CantileverField implements QueryField {
    EP("e.code"),
    TRACK("t.name"),
    PROFILE_ID("p.profileId"),
    TYPE("c.type"),
    STEADY_ARM_TYPE("c.steadyArmType");

    private final String hql;

    CantileverField(String hql) {
        this.hql = hql;
    }

    @Override
    public String hql() {
        return hql;
    }
}
