package com.alejandro.mtoexplorer.observability;

import io.opentelemetry.api.common.AttributeKey;

/**
 * Los atributos del span de la importación de un maestro ({@code import LOV}, {@code import PROFILE}).
 * En Grafana se buscan con TraceQL: {@code { span.mto.master = "PROFILE" }}.
 *
 * <p>El prefijo {@code mto.} los separa de los de OpenTelemetry ({@code http.*}, {@code db.*}…), que
 * siguen sus convenciones semánticas.
 */
public final class ImportTelemetry {

    /** LOV o PROFILE. Lo lleva el span desde que empieza: el sampler lo busca en el padre. */
    public static final AttributeKey<String> MASTER = AttributeKey.stringKey("mto.master");

    /** El nombre del fichero (lov-master.xlsx). */
    public static final AttributeKey<String> FILE = AttributeKey.stringKey("mto.file");

    /** LOADED, UNCHANGED o MISSING: cómo acabó. */
    public static final AttributeKey<String> STATUS = AttributeKey.stringKey("mto.import.status");

    /** Las filas leídas del Excel. */
    public static final AttributeKey<Long> ROWS = AttributeKey.longKey("mto.import.rows");

    private ImportTelemetry() {
    }
}
