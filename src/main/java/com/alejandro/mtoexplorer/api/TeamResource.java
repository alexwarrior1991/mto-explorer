package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.team.TeamService;
import com.alejandro.mtoexplorer.api.dto.QuestionDto;
import com.alejandro.mtoexplorer.api.dto.TeamAnswerDto;
import com.alejandro.mtoexplorer.api.mapper.DtoMapper;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * El equipo de agentes por HTTP (fase 9). Recibe lo mismo que {@link AssistantResource}, para poder hacer la misma
 * pregunta a los dos. Como él, bloquea, así que devuelve un tipo normal y no un {@code Uni}; y cada conversación es
 * de quien la empieza.
 */
@Path("/api/team")
@Tag(name = "Equipo de agentes", description = "Preguntas sobre los maestros, repartidas entre especialistas y comprobadas")
@RolesAllowed(Roles.USER)
public class TeamResource {

    private final TeamService service;
    private final SecurityIdentity identity;

    TeamResource(TeamService service, SecurityIdentity identity) {
        this.service = service;
        this.identity = identity;
    }

    @POST
    @Operation(summary = "Pregunta al equipo; con el conversation de una respuesta sigue esa conversación")
    public TeamAnswerDto ask(@Valid @NotNull QuestionDto question) {
        return DtoMapper.toDto(service.ask(user(), question.conversation(), question.question()));
    }

    @DELETE
    @Path("/{conversation}")
    @Operation(summary = "Olvida una conversación con el equipo")
    public void forget(@PathParam("conversation") String conversation) {
        service.forget(user(), conversation);
    }

    /** El {@code upn} del token. */
    private String user() {
        return identity.getPrincipal().getName();
    }
}
