package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Lov;
import com.alejandro.mtoexplorer.repository.criteria.CantileverField;
import com.alejandro.mtoexplorer.repository.criteria.DisconnectorField;
import com.alejandro.mtoexplorer.repository.criteria.LovSearch;
import com.alejandro.mtoexplorer.repository.criteria.QueryField;
import com.alejandro.mtoexplorer.repository.projection.LovFamilyCount;
import com.alejandro.mtoexplorer.repository.projection.ValueCount;
import com.alejandro.mtoexplorer.service.CodeLookupService;
import com.alejandro.mtoexplorer.service.LovService;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import com.alejandro.mtoexplorer.service.model.CodeLookup;
import com.alejandro.mtoexplorer.service.model.CodeUse;
import com.alejandro.mtoexplorer.service.model.LovFamily;
import com.alejandro.mtoexplorer.service.model.Page;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.MAX_ROWS;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.await;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.blankToNull;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.missing;
import static com.alejandro.mtoexplorer.ai.tools.ToolSupport.required;

/** El catálogo de códigos (LOVs), para el especialista en catálogo: qué significa cada uno y dónde se usa. */
@ApplicationScoped
public class CatalogTools {

    /**
     * Uno de cada cuatro códigos del maestro real no tiene descripción. Un null se le pasa por alto a un
     * modelo, que rellena el hueco con lo que le suena; una frase, no.
     */
    static final String NO_DESCRIPTION = "(el catálogo no explica este código)";

    private final LovService lovs;
    private final CodeLookupService codes;

    CatalogTools(LovService lovs, CodeLookupService codes) {
        this.lovs = lovs;
        this.codes = codes;
    }

    @Tool("Busca un código o una palabra en el catálogo. exact son los códigos que son justo ese texto, con cuántas veces se usa cada uno en cada paquete; othersTotal, cuántos más lo contienen en el código o en la descripción; others, los "
            + MAX_ROWS + " primeros de esos, solo si exact está vacío")
    public CodeMatches lookupCode(@P("un solo código, como EMT-2T, o una palabra de su descripción") String text) {
        String wanted = required("text", blankToNull(text));
        CodeMatches found = CodeMatches.of(await(() -> codes.lookup(wanted, MAX_ROWS)));
        if (found.exact().isEmpty() && found.othersTotal() == 0) {
            throw new InvalidSearchException("En el catálogo no hay nada con " + wanted + ". Si es el nombre de un "
                    + "seccionador, de un poste o de una vía, no es un código: busca el código que tiene, como su "
                    + "función o su tipo, si ya se ha averiguado. Si es un código, di que no está en el catálogo.");
        }
        return found;
    }

    @Tool("La lista de códigos de una familia, con su descripción. Devuelve el total y los "
            + MAX_ROWS + " primeros, por código")
    public CodeList listCodes(
            @P("la familia") LovFamily family,
            @P(value = "para listar solo los que contienen un texto en el código o en la descripción", required = false) String text) {
        LovSearch search = new LovSearch(required("family", family).entity(), blankToNull(text));
        return CodeList.of(await(() -> lovs.search(search, 0, MAX_ROWS)));
    }

    @Tool("Las familias del catálogo (tipos de poste, de ménsula, seccionamiento…) con cuántos códigos tiene cada una")
    public List<FamilyFacts> codeFamilies() {
        return await(lovs::families).stream().map(FamilyFacts::of).toList();
    }

    /** Como la escribe {@link LovFamily}, que es como hay que pedirla en {@code listCodes}. */
    private static String familyName(String entity) {
        return LovFamily.of(entity).map(LovFamily::name).orElse(entity);
    }

    /** En español y en inglés, si están: "Conjunto de ménsula fuera en túnel / Tunnel Cantilever (Push over)". */
    private static String describe(Lov lov) {
        String text = Stream.of(lov.descriptionEs, lov.descriptionEn).filter(Objects::nonNull).distinct()
                .collect(Collectors.joining(" / "));
        return text.isEmpty() ? NO_DESCRIPTION : text;
    }

    // --- Lo que recibe el modelo ----------------------------------------------------------------

    /**
     * Si el código está, los parecidos solo se cuentan: con la lista delante, el modelo real contestó a "qué
     * es el poste HEB-260" explicando también 30 cimentaciones.
     */
    public record CodeMatches(List<CodeFacts> exact, long othersTotal, List<CodeRow> others) {
        static CodeMatches of(CodeLookup lookup) {
            return new CodeMatches(lookup.exact().stream().map(CodeFacts::of).toList(), lookup.containing().total(),
                    lookup.exact().isEmpty() ? lookup.containing().items().stream().map(CodeRow::of).toList() : List.of());
        }
    }

    /** {@code planNumber} es el número de plano, si el catálogo lo trae. */
    public record CodeFacts(String family, String code, String description, Integer planNumber, List<UseFacts> uses) {
        static CodeFacts of(CodeLookup.UsedCode used) {
            Lov lov = used.lov();
            return new CodeFacts(familyName(lov.entity), lov.code, describe(lov), lov.planNumber,
                    used.uses().stream().map(UseFacts::of).toList());
        }
    }

    /** {@code total} filas de {@code rows} (perfiles, ménsulas o seccionadores) llevan el código en {@code field}. */
    public record UseFacts(String rows, String field, long total, List<ValueCount> perExecutionPackage) {
        static UseFacts of(CodeUse use) {
            return new UseFacts(rows(use.field()), use.field().toString(), use.perEp().total(), use.perEp().values());
        }

        private static String rows(QueryField field) {
            return switch (field) {
                case CantileverField c -> "ménsulas";
                case DisconnectorField d -> "seccionadores";
                default -> "perfiles";
            };
        }
    }

    public record CodeList(long total, long notShown, List<CodeRow> first) {
        static CodeList of(Page<Lov> page) {
            return new CodeList(page.total(), missing(page.total(), page.items()),
                    page.items().stream().map(CodeRow::of).toList());
        }
    }

    public record CodeRow(String family, String code, String description) {
        static CodeRow of(Lov lov) {
            return new CodeRow(familyName(lov.entity), lov.code, describe(lov));
        }
    }

    public record FamilyFacts(String family, long codes) {
        static FamilyFacts of(LovFamilyCount count) {
            return new FamilyFacts(familyName(count.entity()), count.codes());
        }
    }
}
