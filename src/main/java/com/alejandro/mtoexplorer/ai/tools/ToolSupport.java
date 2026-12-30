package com.alejandro.mtoexplorer.ai.tools;

import com.alejandro.mtoexplorer.entity.Track;
import com.alejandro.mtoexplorer.kp.Kp;
import com.alejandro.mtoexplorer.service.exception.InvalidSearchException;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Lo que comparten las herramientas: leer lo que escribe un modelo y esperar a los servicios. */
final class ToolSupport {

    /** Cuántas filas devuelve como mucho una búsqueda: cada una gasta contexto del modelo. */
    static final int MAX_ROWS = 30;

    /**
     * Cuántas filas faltan en una lista. Se dice aunque sea 0: con solo el total y las filas, el modelo real
     * mandó una lista completa de once con el aviso "la lista no está completa".
     */
    static long missing(long total, List<?> rows) {
        return total - rows.size();
    }

    private ToolSupport() {
    }

    /** Los modelos pequeños escriben "ep11a" o " EP11A": los códigos van en mayúsculas y sin espacios. */
    static String code(String ep) {
        return ep == null ? null : ep.strip().toUpperCase(Locale.ROOT);
    }

    /** Un parámetro opcional que el modelo no quiere usar puede llegar como null o como "". */
    static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    /**
     * Un parámetro obligatorio. La descripción de la herramienta ya dice que lo es, pero nadie obliga al
     * modelo: si lo olvida llega null.
     */
    static <T> T required(String name, T value) {
        if (value == null) {
            throw new InvalidSearchException("Falta el parámetro obligatorio " + name);
        }
        return value;
    }

    static Double kp(String text) {
        String value = blankToNull(text);
        return value == null ? null : Kp.parse(value);
    }

    /** El nombre de una vía opcional. */
    static String trackName(Track track) {
        return track == null ? null : track.name;
    }

    /** Espera un {@code Uni} desde el worker: ver la nota de hilos del paquete. */
    static <T> T await(Supplier<Uni<T>> work) {
        try {
            return VertxContextSupport.subscribeAndAwait(work);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
