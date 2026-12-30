package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.repository.ExecutionPackageRepository;
import com.alejandro.mtoexplorer.repository.TrackRepository;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import com.alejandro.mtoexplorer.service.exception.ResourceNotFoundException;
import com.alejandro.mtoexplorer.service.model.Breakdown;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * Comprueba dónde se busca antes de contar. Un recuento sobre un paquete que no existe no falla: da 0,
 * y "hay 0 postes en EP99" es una respuesta falsa con aspecto de buena.
 *
 * <p>No abre sesión: se llama desde un servicio que ya la tiene.
 */
@ApplicationScoped
class SearchScope {

    private static final int MAX_VALUES = 15;

    private final ExecutionPackageRepository executionPackages;
    private final TrackRepository tracks;

    SearchScope(ExecutionPackageRepository executionPackages, TrackRepository tracks) {
        this.executionPackages = executionPackages;
        this.tracks = tracks;
    }

    Uni<Void> check(FieldSearch<?> search) {
        if ((search.field() == null) != (search.value() == null)) {
            return Uni.createFrom().failure(new InvalidSearchException(search.value() == null
                    ? "Has puesto where = %s sin value y no se ha consultado nada. Si los quieres todos, repite la misma llamada sin where".formatted(search.field())
                    : "Has puesto value = %s sin where y no se ha consultado nada. Di en where en qué campo está".formatted(search.value())));
        }
        return check(search.ep(), search.track());
    }

    /** Los dos son opcionales; una vía sin paquete vale si algún paquete la tiene. */
    Uni<Void> check(String ep, String track) {
        return checkExecutionPackage(ep).chain(() -> checkTrack(ep, track));
    }

    /**
     * Un 0 porque nadie tiene ese valor en ese campo tampoco se devuelve sin más. Un modelo que filtra los
     * seccionadores de una vía por un tipo de poste que no existe recibe 0 y contesta "no hay seccionadores":
     * pasó con el modelo real. En su lugar se dice cuántos hay sin filtrar y qué valores tienen. Si sin
     * filtrar tampoco hay nada, el 0 es de verdad y se devuelve.
     *
     * @param rows    qué se busca, en plural, para el mensaje
     * @param countBy cuántas filas hay de cada valor del campo del filtro, en esa búsqueda
     */
    <F extends QueryField, T> Uni<T> explainNone(T result, long total, String rows, FieldSearch<F> search,
                                                 BiFunction<F, FieldSearch<F>, Uni<List<ValueCount>>> countBy) {
        if (total > 0 || search.field() == null) {
            return Uni.createFrom().item(result);
        }
        return countBy.apply(search.field(), new FieldSearch<>(search.ep(), search.track(), null, null))
                .map(Breakdown::of)
                .map(all -> {
                    if (all.total() == 0) {
                        return result;
                    }
                    throw new InvalidSearchException(noneMessage(rows, search, all));
                });
    }

    private static String noneMessage(String rows, FieldSearch<?> search, Breakdown all) {
        String values = all.values().stream().limit(MAX_VALUES).map(v -> v.value() + ": " + v.count())
                .collect(Collectors.joining("; "));
        int more = all.values().size() - MAX_VALUES;
        return "Ahí hay %d %s, pero con %s = %s no hay. Los valores de %s son: %s%s. Si los querías todos, repite la llamada sin where ni value"
                .formatted(all.total(), rows, search.field(), search.value(), search.field(), values,
                        more > 0 ? " (y " + more + " valores más)" : "");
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
