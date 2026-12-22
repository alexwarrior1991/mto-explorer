package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.api.dto.JobDto;
import com.alejandro.mtoexplorer.api.mapper.DtoMapper;
import com.alejandro.mtoexplorer.jobs.JobControl;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * Las tareas programadas. Devuelve listas y records, no {@code Uni}: el Scheduler responde en
 * memoria, sin E/S, así que se puede contestar directamente. Quarkus ejecuta un método que no es
 * reactivo en un hilo de trabajo, no en el event loop.
 */
@Path("/api/jobs")
@Tag(name = "Tareas", description = "Las tareas programadas: cuándo les toca, pausarlas y reanudarlas")
@Authenticated
public class JobResource {

    private final JobControl jobs;

    JobResource(JobControl jobs) {
        this.jobs = jobs;
    }

    @GET
    @Operation(summary = "Las tareas programadas, con su próxima ejecución y cómo acabó la última")
    public List<JobDto> list() {
        return DtoMapper.toDtos(jobs.list(), DtoMapper::toDto);
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Una tarea")
    public JobDto get(@PathParam("id") String id) {
        return DtoMapper.toDto(jobs.get(id));
    }

    @POST
    @Path("/{id}/pause")
    @RolesAllowed(Roles.ADMIN)
    @Operation(summary = "Pausa una tarea hasta que se reanude (o se reinicie la aplicación)")
    public JobDto pause(@PathParam("id") String id) {
        return DtoMapper.toDto(jobs.pause(id));
    }

    @POST
    @Path("/{id}/resume")
    @RolesAllowed(Roles.ADMIN)
    @Operation(summary = "Reanuda una tarea pausada")
    public JobDto resume(@PathParam("id") String id) {
        return DtoMapper.toDto(jobs.resume(id));
    }
}
