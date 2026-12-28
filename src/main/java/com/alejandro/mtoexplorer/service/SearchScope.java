package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.repository.ExecutionPackageRepository;
import com.alejandro.mtoexplorer.repository.TrackRepository;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Comprueba dónde se busca antes de contar. Un recuento sobre un paquete que no existe no falla: da 0,
 * y "hay 0 postes en EP99" es una respuesta falsa con aspecto de buena.
 *
 * <p>No abre sesión: se llama desde un servicio que ya la tiene.
 */
@ApplicationScoped
class SearchScope {

    private final ExecutionPackageRepository executionPackages;
    private final TrackRepository tracks;

    SearchScope(ExecutionPackageRepository executionPackages, TrackRepository tracks) {
        this.executionPackages = executionPackages;
        this.tracks = tracks;
    }

    Uni<Void> check(FieldSearch<?> search) {
        if ((search.field() == null) != (search.value() == null)) {
            return Uni.createFrom().failure(new InvalidSearchException(
                    "Para filtrar hacen falta los dos: el campo y el valor que tiene que tener"));
        }
        return check(search.ep(), search.track());
    }

    /** Los dos son opcionales; una vía sin paquete vale si algún paquete la tiene. */
    Uni<Void> check(String ep, String track) {
        return checkExecutionPackage(ep).chain(() -> checkTrack(ep, track));
    }

    private Uni<Void> checkExecutionPackage(String ep) {
        if (ep == null) {
            return Uni.createFrom().voidItem();
        }
        return executionPackages.findByCode(ep)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException("el paquete", ep))
                .replaceWithVoid();
    }

    private Uni<Void> checkTrack(String ep, String track) {
        if (track == null) {
            return Uni.createFrom().voidItem();
        }
        return tracks.exists(ep, track).invoke(exists -> {
            if (!exists) {
                throw new ResourceNotFoundException("la vía", ep == null ? track : ep + " / " + track);
            }
        }).replaceWithVoid();
    }
}
