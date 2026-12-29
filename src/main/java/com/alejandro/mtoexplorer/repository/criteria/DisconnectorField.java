package com.alejandro.mtoexplorer.repository.criteria;

import com.alejandro.mtoexplorer.repository.DisconnectorRepository;

/**
 * Por qué se pueden contar y filtrar los seccionadores.
 * Alias: d (seccionador), s (estación), t (vía que maniobra), ct (la conectada), p (su poste), e (paquete).
 */
public enum DisconnectorField implements QueryField {
    EP("e.code"),
    NAME("d.name"),
    STATION("coalesce(s.name, '" + DisconnectorRepository.NO_STATION + "')"),
    TRACK("t.name"),
    CONNECTED_TRACK("ct.name"),
    POLE_TYPE("case when p.id is null then '" + DisconnectorRepository.NO_POLE + "' else p.poleType end"),
    FUNCTION("d.function"),
    DRIVE_TYPE("d.driveType"),
    NORMAL_POSITION("case when d.normallyOpen = true then 'ABIERTO' when d.normallyOpen = false then 'CERRADO' end"),
    ON_LOAD("case when d.onLoad = true then 'SI' else 'NO' end");

    private final String hql;

    DisconnectorField(String hql) {
        this.hql = hql;
    }

    @Override
    public String hql() {
        return hql;
    }
}
