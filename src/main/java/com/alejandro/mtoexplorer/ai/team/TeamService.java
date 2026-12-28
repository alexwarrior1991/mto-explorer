package com.alejandro.mtoexplorer.ai.team;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * La entrada al equipo de agentes. De momento solo hay un especialista y todo va a él; el coordinador, que
 * decide a quién preguntar, ocupará su lugar.
 *
 * <p>Que esta clase inyecte el agente no es un detalle. Al compilar, Quarkus comprueba que alguien da valor
 * a cada parámetro de un agente: otro agente con ese {@code outputKey}, o quien lo tenga inyectado y lo
 * llame. Los beans que nadie usa se eliminan antes de esa comprobación, y a este aún no lo usa nadie: sin
 * {@code @Unremovable}, la aplicación no compila ("No agent provides an output key named 'task'"). Un test
 * que inyecta el agente lo esconde: ese test pasa. Cuando un recurso de {@code api/} use esta clase,
 * {@code @Unremovable} sobrará.
 *
 * <p>Es bloqueante, como {@code AssistantService}: se llama desde un worker.
 */
@Unremovable
@ApplicationScoped
public class TeamService {

    private final ProfileSpecialist profiles;

    TeamService(ProfileSpecialist profiles) {
        this.profiles = profiles;
    }

    public String ask(String question) {
        return profiles.investigate(question);
    }
}
