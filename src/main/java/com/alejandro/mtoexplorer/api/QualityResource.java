package com.alejandro.mtoexplorer.api;

import com.alejandro.mtoexplorer.api.dto.EpQualityDto;
import com.alejandro.mtoexplorer.api.dto.QualitySnapshotDto;
import com.alejandro.mtoexplorer.api.dto.UnrecognizedDto;
import com.alejandro.mtoexplorer.api.mapper.DtoMapper;
import com.alejandro.mtoexplorer.service.QualityHistoryService;
import com.alejandro.mtoexplorer.service.QualityService;
import io.quarkus.security.Authenticated;
import io.smallrye.mutiny.Uni;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

import static com.alejandro.mtoexplorer.api.QueryParams.blankToNull;

@Path("/api/quality")
@Tag(name = "Calidad", description = "Lo que queda por revisar o por mapear")
@Authenticated
public class QualityResource {

    private final QualityService service;
    private final QualityHistoryService history;

    QualityResource(QualityService service, QualityHistoryService history) {
        this.service = service;
        this.history = history;
    }

    @GET
    @Operation(summary = "Por paquete: perfiles y ménsulas, cuántos quedan por revisar y cuántos valores sin reconocer")
    public Uni<List<EpQualityDto>> perExecutionPackage() {
        return service.perExecutionPackage().map(list -> DtoMapper.toDtos(list, DtoMapper::toDto));
    }

    @GET
    @Path("/{ep}")
    @Operation(summary = "La calidad de un paquete (cacheada por paquete)")
    public Uni<EpQualityDto> ofExecutionPackage(@PathParam("ep") String ep) {
        return service.ofExecutionPackage(ep).map(DtoMapper::toDto);
    }

    @GET
    @Path("/{ep}/history")
    @Operation(summary = "La foto diaria de calidad de un paquete, de los últimos días (de la más antigua a la más reciente)")
    public Uni<List<QualitySnapshotDto>> history(@PathParam("ep") String ep,
                                                 @QueryParam("days") @DefaultValue("30") @Min(1) @Max(366) int days) {
        return history.history(ep, days).map(list -> DtoMapper.toDtos(list, DtoMapper::toDto));
    }

    /**
     * Lo mismo que hace cada mañana QualitySnapshotJob, sin esperar al cron.
     */
    @POST
    @Path("/snapshots")
    @RolesAllowed(Roles.ADMIN)
    @Operation(summary = "Saca ahora la foto de calidad de hoy (sustituye la de hoy si ya la había)")
    public Uni<List<QualitySnapshotDto>> takeSnapshot() {
        return history.takeSnapshot().map(list -> DtoMapper.toDtos(list, DtoMapper::toDto));
    }

    @GET
    @Path("/unrecognized")
    @Operation(summary = "Valores de la hoja NO_RECONOCIDO, filtrables por maestro (LOV o PROFILE) y paquete")
    public Uni<List<UnrecognizedDto>> unrecognized(@QueryParam("master") String master, @QueryParam("ep") String ep) {
        return service.unrecognized(blankToNull(master), blankToNull(ep))
                .map(list -> DtoMapper.toDtos(list, DtoMapper::toDto));
    }
}