package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.ai.AssistantService;
import com.alejandro.mtoexplorer.api.dto.AnswerDto;
import com.alejandro.mtoexplorer.api.dto.QuestionDto;
import com.alejandro.mtoexplorer.api.mapper.DtoMapper;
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
 */
@Path("/api/assistant")
@Tag(name = "Asistente", description = "Preguntas en lenguaje natural sobre los maestros (Ollama en local)")
public class AssistantResource {

    private final AssistantService service;

    AssistantResource(AssistantService service) {
        this.service = service;
    }

    @POST
    @Operation(summary = "Pregunta al asistente; con el conversation de una respuesta sigue esa conversación")
    public AnswerDto ask(@Valid @NotNull QuestionDto question) {
        return DtoMapper.toDto(service.ask(question.conversation(), question.question()));
    }

    @DELETE
    @Path("/{conversation}")
    @Operation(summary = "Olvida una conversación")
    public void forget(@PathParam("conversation") String conversation) {
        service.forget(conversation);
    }
}
