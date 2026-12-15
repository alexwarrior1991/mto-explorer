/**
 * Fase 6. Lo que la aplicación cuenta de sí misma, además de lo que Quarkus instrumenta solo (HTTP,
 * gRPC, PostgreSQL, Redis, el Scheduler y el asistente):
 *
 * <ul>
 *   <li>{@link com.alejandro.mtoexplorer.observability.ImportSampler}: qué spans no se guardan (las
 *       sentencias SQL de cada fila de una importación).
 *   <li>{@link com.alejandro.mtoexplorer.observability.ImportMetrics} y
 *       {@link com.alejandro.mtoexplorer.observability.AssistantMetrics}: métricas propias con Micrometer,
 *       sacadas de eventos CDI que ya existían, sin tocar al que los publica.
 *   <li>{@link com.alejandro.mtoexplorer.observability.ImportTelemetry}: los atributos del span de cada
 *       maestro, que comparten {@code MasterImportService} (los pone) y el sampler (los lee).
 * </ul>
 */
package com.alejandro.mtoexplorer.observability;
