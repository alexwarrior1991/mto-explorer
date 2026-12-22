package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.AssistantService;
import com.alejandro.mtoexplorer.api.dto.AnswerDto;
import com.alejandro.mtoexplorer.api.dto.QuestionDto;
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
 * El asistente por HTTP.
 *
 * <p>Los métodos devuelven un {@code AnswerDto}, no un {@code Uni}: con una firma así Quarkus REST
 * los ejecuta en un worker, no en el event loop. Tiene que ser así: el asistente bloquea mientras el
 * modelo piensa (en un portátil, segundos) y sus herramientas esperan a la base de datos.
 *
 * <p>Solo {@link Roles#USER} (fase 8). Cada conversación es de quien la empieza: el servicio recibe
 * el nombre del usuario del token y no deja que otro la siga ni la borre.
 */
@Path("/api/assistant")
@Tag(name = "Asistente", description = "Preguntas en lenguaje natural sobre los maestros (Ollama en local)")
@RolesAllowed(Roles.USER)
public class AssistantResource {

    private final AssistantService service;
    private final SecurityIdentity identity;

    /**
     * {@code SecurityIdentity} es de la petición: aunque el recurso sea uno para toda la aplicación,
     * Quarkus inyecta un proxy que en cada llamada da la identidad de quien la hace.
     */
    AssistantResource(AssistantService service, SecurityIdentity identity) {
        this.service = service;
        this.identity = identity;
    }

    @POST
    @Operation(summary = "Pregunta al asistente; con el conversation de una respuesta sigue esa conversación")
    public AnswerDto ask(@Valid @NotNull QuestionDto question) {
        return DtoMapper.toDto(service.ask(user(), question.conversation(), question.question()));
    }

    @DELETE
    @Path("/{conversation}")
    @Operation(summary = "Olvida una conversación")
    public void forget(@PathParam("conversation") String conversation) {
        service.forget(user(), conversation);
    }

    /** El {@code upn} del token. */
    private String user() {
        return identity.getPrincipal().getName();
    }
}
