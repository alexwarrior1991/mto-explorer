package com.alejandro.mtoexplorer.service;

import com.alejandro.mtoexplorer.entity.Lov;
import com.alejandro.mtoexplorer.repository.CantileverRepository;
import com.alejandro.mtoexplorer.repository.DisconnectorRepository;
import com.alejandro.mtoexplorer.repository.LovRepository;
import com.alejandro.mtoexplorer.repository.ProfileRepository;
import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.FieldSearch;
import com.alejandro.mtoexplorer.repository.criteria.LovSearch;
import com.alejandro.mtoexplorer.repository.criteria.ProfileField;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.service.model.Breakdown;
import com.alejandro.mtoexplorer.service.model.CodeLookup;
import com.alejandro.mtoexplorer.service.model.CodeLookup.UsedCode;
import com.alejandro.mtoexplorer.service.model.CodeUse;
import com.alejandro.mtoexplorer.service.model.LovFamily;
import com.alejandro.mtoexplorer.service.model.Page;
import io.quarkus.hibernate.reactive.panache.common.WithSession;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

/** Qué es un código y dónde se usa: une el catálogo de LOVs con el maestro de perfiles. */
@ApplicationScoped
public class CodeLookupService {

    private final LovRepository lovs;
    private final ProfileRepository profiles;
    private final CantileverRepository cantilevers;
    private final DisconnectorRepository disconnectors;

    CodeLookupService(LovRepository lovs, ProfileRepository profiles, CantileverRepository cantilevers,
                      DisconnectorRepository disconnectors) {
        this.lovs = lovs;
        this.profiles = profiles;
        this.cantilevers = cantilevers;
        this.disconnectors = disconnectors;
    }

    /**
     * Los códigos que son justo {@code text} van aparte: "MP" está dentro de decenas de códigos, y entre los
     * que lo contienen, el buscado podría no salir en la primera página.
     *
     * @param size cuántos, como mucho, de los que lo contienen
     */
    @WithSession
    public Uni<CodeLookup> lookup(String text, int size) {
        return lovs.findByCode(text)
                .chain(this::withUses)
                .chain(exact -> containing(text, exact.size(), size)
                        .map(others -> new CodeLookup(exact, others)));
    }

    /** Los que contienen el texto y no son justo él. Se piden de más los que se van a quitar. */
    private Uni<Page<Lov>> containing(String text, int exact, int size) {
        LovSearch search = new LovSearch(null, text);
        return lovs.search(search).page(0, size + exact).list()
                .chain(items -> lovs.search(search).count().map(total -> new Page<>(
                        items.stream().filter(lov -> !lov.code.equalsIgnoreCase(text)).limit(size).toList(),
                        0, size, total - exact)));
    }

    /** De una en una ({@code Concatenate}): una sesión reactiva no admite dos consultas a la vez. */
    private Uni<List<UsedCode>> withUses(List<Lov> found) {
        return Multi.createFrom().iterable(found)
                .onItem().transformToUniAndConcatenate(lov -> uses(lov).map(uses -> new UsedCode(lov, uses)))
                .collect().asList();
    }

    private Uni<List<CodeUse>> uses(Lov lov) {
        return Multi.createFrom().iterable(LovFamily.of(lov.entity).map(LovFamily::usedIn).orElse(List.of()))
                .onItem().transformToUniAndConcatenate(field -> perEp(field, lov.code)
                        .map(counts -> new CodeUse(field, Breakdown.of(counts))))
                .collect().asList();
    }

    private Uni<List<ValueCount>> perEp(QueryField field, String code) {
        return switch (field) {
            case ProfileField f -> profiles.countBy(ProfileField.EP, new FieldSearch<>(null, null, f, code));
            case CantileverField f -> cantilevers.countBy(CantileverField.EP, new FieldSearch<>(null, null, f, code));
            case DisconnectorField f ->
                    disconnectors.countBy(DisconnectorField.EP, new FieldSearch<>(null, null, f, code));
            default -> throw new IllegalArgumentException("Un código del catálogo no va en " + field);
        };
    }
}
