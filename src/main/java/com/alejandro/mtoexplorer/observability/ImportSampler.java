package com.alejandro.mtoexplorer.observability;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

/**
 * Decide qué spans se guardan. Todos, menos las sentencias SQL (y Redis) que se lanzan dentro de la
 * importación de un maestro.
 *
 * <p>Por qué: el cliente reactivo de PostgreSQL crea un span por sentencia, y Hibernate escribe cada
 * fila con su {@code INSERT}. Importar el maestro de perfiles real son unas 31.000 sentencias: una
 * traza ilegible, y el exportador las manda todas a Tempo. El span {@code import PROFILE} ya dice
 * cuánto tardó, cuántas filas leyó y cómo acabó; las sentencias de una en una no añaden nada.
 *
 * <p>Cómo: Quarkus usa el {@link Sampler} que encuentre como bean CDI en lugar del de la configuración
 * ({@code quarkus.otel.traces.sampler}). Se le pregunta al <b>empezar</b> cada span, con el contexto
 * del padre. Si el span es de cliente ({@link SpanKind#CLIENT}: una llamada a PostgreSQL o a Redis) y
 * su padre es el de un maestro (lleva {@link ImportTelemetry#MASTER}), no se guarda. Lo demás lo
 * decide el sampler por defecto de Quarkus: {@code parentbased_always_on}, guardar todo lo que no
 * cuelgue de un padre descartado.
 *
 * <p>Un span descartado no cuesta casi nada: se crea uno vacío que no graba atributos ni se exporta.
 */
@ApplicationScoped
public class ImportSampler implements Sampler {

    private final Sampler defaultSampler = Sampler.parentBased(Sampler.alwaysOn());

    @Override
    public SamplingResult shouldSample(Context parentContext, String traceId, String name, SpanKind spanKind,
                                       Attributes attributes, List<LinkData> parentLinks) {
        if (spanKind == SpanKind.CLIENT && isMasterImport(Span.fromContext(parentContext))) {
            return SamplingResult.drop();
        }
        return defaultSampler.shouldSample(parentContext, traceId, name, spanKind, attributes, parentLinks);
    }

    /**
     * El span de la API ({@link Span}) no deja leer sus atributos; el del SDK sí
     * ({@link ReadableSpan}), y es el que hay dentro de la aplicación.
     */
    static boolean isMasterImport(Span parent) {
        return parent instanceof ReadableSpan readable && readable.getAttribute(ImportTelemetry.MASTER) != null;
    }

    @Override
    public String getDescription() {
        return "ImportSampler{" + defaultSampler.getDescription() + "}";
    }
}
