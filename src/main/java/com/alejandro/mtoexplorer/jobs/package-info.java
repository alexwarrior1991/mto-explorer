/**
 * Fase 4. Tareas programadas con {@code @Scheduled}: vigilar los Excel y recargarlos cuando cambian
 * ({@link com.alejandro.mtoexplorer.jobs.MasterWatchJob}) y sacar cada mañana la foto de calidad
 * ({@link com.alejandro.mtoexplorer.jobs.QualitySnapshotJob}). {@link com.alejandro.mtoexplorer.jobs.JobControl}
 * las consulta, pausa y reanuda con el {@code Scheduler}, y {@link com.alejandro.mtoexplorer.jobs.JobMonitor}
 * recuerda cómo acabó la última ejecución de cada una.
 *
 * <p>Las tareas no tienen lógica: llaman a un servicio, igual que un recurso REST. Así se pueden
 * llamar también a mano (un endpoint, un test) sin esperar a que toque.
 */
package com.alejandro.mtoexplorer.jobs;
