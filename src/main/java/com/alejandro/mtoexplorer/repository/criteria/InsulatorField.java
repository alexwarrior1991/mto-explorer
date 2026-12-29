package com.alejandro.mtoexplorer.repository.criteria;

/**
 * Por qué se pueden contar y filtrar los aisladores de sección.
 * Alias: i (aislador), s (estación), t (vía), ct (la conectada), e (paquete).
 */
public enum InsulatorField implements QueryField {
    EP("e.code"),
    NAME("i.name"),
    STATION("s.name"),
    TRACK("t.name"),
    CONNECTED_TRACK("ct.name"),
    INSTALLATION_TYPE("i.installationType");

    private final String hql;

    InsulatorField(String hql) {
        this.hql = hql;
    }

    @Override
    public String hql() {
        return hql;
    }
}
