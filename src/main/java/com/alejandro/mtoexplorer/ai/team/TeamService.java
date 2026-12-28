package com.alejandro.mtoexplorer.ai.team;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * La entrada al equipo de agentes. De momento hay que saber a qué especialista se pregunta; el
 * coordinador, que lo decide leyendo la pregunta, sustituirá a los dos métodos.
 *
 * <p>Que esta clase inyecte a los agentes no es un detalle. Al compilar, Quarkus comprueba que alguien da valor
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
    private final SectioningSpecialist sectioning;

    TeamService(ProfileSpecialist profiles, SectioningSpecialist sectioning) {
        this.profiles = profiles;
        this.sectioning = sectioning;
    }

    public String askProfiles(String task) {
        return profiles.investigate(task);
    }

    public String askSectioning(String task) {
        return sectioning.investigate(task);
    }
}
