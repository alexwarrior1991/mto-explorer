package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Lov;
import com.alejandro.mtoexplorer.repository.projection.LovFamilyCount;
import com.alejandro.mtoexplorer.service.LovService;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import com.alejandro.mtoexplorer.service.model.CodeLookup;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.MAX_ROWS;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.blankToNull;

/** El catálogo de códigos (LOVs), para el especialista en catálogo: qué significa cada uno y dónde se usa. */
@ApplicationScoped
public class CatalogTools {

    private final LovService lovs;

    CatalogTools(LovService lovs) {
        this.lovs = lovs;
    }

    @Tool("Busca un código o una palabra en el catálogo. exact son los códigos que son justo ese texto; containing, los que lo contienen en el código o en la descripción (los "
            + MAX_ROWS + " primeros; containingTotal son todos)")
    public CodeMatches lookupCode(@P("el código, como EMT-2T, o una palabra de su descripción") String text) {
        String wanted = blankToNull(text);
        if (wanted == null) {
            throw new InvalidSearchException("Falta el código o la palabra que hay que buscar");
        }
        return CodeMatches.of(await(() -> lovs.lookup(wanted, MAX_ROWS)));
    }

    @Tool("Las familias del catálogo (tipos de poste, de ménsula, seccionamiento…) con cuántos códigos tiene cada una")
    public List<LovFamilyCount> codeFamilies() {
        return await(lovs::families);
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    public record CodeMatches(List<CodeFacts> exact, long containingTotal, List<CodeFacts> containing) {
        static CodeMatches of(CodeLookup lookup) {
            return new CodeMatches(lookup.exact().stream().map(CodeFacts::of).toList(), lookup.containing().total(),
                    lookup.containing().items().stream().map(CodeFacts::of).toList());
        }
    }

    /** {@code executionPackages} es el texto del maestro: "EP11A, EP4". */
    public record CodeFacts(String family, String code, String descriptionEs, String descriptionEn,
                            String executionPackages, Integer usesInTracks) {
        static CodeFacts of(Lov lov) {
            return new CodeFacts(lov.entity, lov.code, lov.descriptionEs, lov.descriptionEn, lov.eps,
                    lov.usesInTracks);
        }
    }
}
