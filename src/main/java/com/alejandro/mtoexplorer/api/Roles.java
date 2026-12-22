package com.alejandro.mtoexplorer.api;

/**
 * Los roles que miran los recursos (fase 8). Vienen del token, en el claim {@code groups} (o en
 * {@code realm_access.roles}): los pone Keycloak, no la aplicación. En el de Dev Services, alice tiene los dos y bob solo {@link #USER}.
 *
 * <p>Leer no necesita rol, solo sesión ({@code @Authenticated}).
 */
public final class Roles {

    /** Cambia cosas: recarga los maestros, pausa las tareas, saca fotos de calidad. */
    public static final String ADMIN = "admin";

    /** Pregunta al asistente, que con un proveedor en la nube cuesta dinero en cada pregunta. */
    public static final String USER = "user";

    private Roles() {
    }
}
