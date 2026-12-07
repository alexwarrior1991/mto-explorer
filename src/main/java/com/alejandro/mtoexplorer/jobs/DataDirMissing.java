package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.ScheduledExecution;
import jakarta.inject.Singleton;

import java.nio.file.Files;

/**
 * Salta una ejecución si no hay carpeta de datos (mto.data-dir sin definir, o que no existe). El
 * Scheduler llama a {@link #test} antes de cada ejecución; si devuelve {@code true}, no ejecuta el
 * método y publica un evento {@code SkippedExecution} (lo recoge {@link JobMonitor}).
 *
 * <p>Tiene que ser un bean (aquí {@code @Singleton}): el Scheduler lo busca en CDI.
 */
@Singleton
public class DataDirMissing implements Scheduled.SkipPredicate {

    private final ExplorerConfig config;

    DataDirMissing(ExplorerConfig config) {
        this.config = config;
    }

    @Override
    public boolean test(ScheduledExecution execution) {
        return config.dataDir().map(dir -> !Files.isDirectory(dir)).orElse(true);
    }
}
