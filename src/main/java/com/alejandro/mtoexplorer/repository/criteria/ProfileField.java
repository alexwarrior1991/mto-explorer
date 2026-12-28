package com.alejandro.mtoexplorer.repository.criteria;

/** Por qué se pueden contar y filtrar los perfiles. Alias: p (perfil), t (vía), e (paquete). */
public enum ProfileField implements QueryField {
    EP("e.code"),
    TRACK("t.name"),
    PROFILE_ID("p.profileId"),
    STATUS("p.status"),
    POLE_TYPE("p.poleType"),
    FOUNDATION("p.foundation"),
    ANCHORAGE("p.anchorage"),
    ANCHORAGE_FOUNDATION("p.anchorageFoundation"),
    SECTIONING("p.sectioning"),
    SECTIONING_FEEDING("p.sectioningFeeding"),
    PORTAL("p.portal"),
    RETURN_SUPPORT("p.returnSupport"),
    SUPPORT_TYPE("p.supportType"),
    ASSEMBLY_CONFIGURATION("p.assemblyConfiguration");

    private final String hql;

    ProfileField(String hql) {
        this.hql = hql;
    }

    @Override
    public String hql() {
        return hql;
    }
}
