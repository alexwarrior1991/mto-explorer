package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.imports.FileImportResult;
import com.alejandro.mtoexplorer.imports.MasterImportService;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

import java.util.List;

/**
 * Mira cada {@code mto.jobs.watch-every} (30 s) si ha cambiado algún Excel y, si ha cambiado, lo
 * importa. Es {@code importIfChanged}: compara la fecha y el tamaño del fichero con su última carga,
 * así que casi siempre no hace nada.
 *
 * <ul>
 *   <li>{@code every} y {@code delayed} con expresiones de configuración ({@code "{...}"}): el
 *       intervalo se cambia en application.yml, y {@code "off"} apaga la tarea (los tests).
 *   <li>{@code delayed}: la primera vez, un minuto después de arrancar. El arranque ya importa
 *       ({@code StartupImport}).
 *   <li>{@code concurrentExecution = SKIP}: si una importación tarda más de 30 s (el maestro real
 *       tarda unos 10), la siguiente ejecución se salta en vez de ponerse en cola.
 *   <li>{@code skipExecutionIf}: sin carpeta de datos no hay nada que vigilar.
 * </ul>
 *
 * <p>Un método {@code void} se ejecuta en un hilo de trabajo, que puede bloquearse: justo lo que
 * necesita {@link MasterImportService}, que es bloqueante.
 */
@ApplicationScoped
public class MasterWatchJob {

    public static final String IDENTITY = "master-watch";

    private static final Logger LOG = Logger.getLogger(MasterWatchJob.class);

    private final MasterImportService imports;

    MasterWatchJob(MasterImportService imports) {
        this.imports = imports;
    }

    @Scheduled(identity = IDENTITY,
            description = "Recarga los maestros que han cambiado",
            every = "{mto.jobs.watch-every}",
            delayed = "{mto.jobs.watch-delay}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
            skipExecutionIf = DataDirMissing.class)
    void checkMasters() {
        List<FileImportResult> loaded = imports.importIfChanged().stream()
                .filter(FileImportResult::loaded)
                .toList();
        if (!loaded.isEmpty()) {
            LOG.infof("Vigilante: recargados %s", loaded.stream().map(FileImportResult::file).toList());
        }
    }
}