package com.alejandro.mtoexplorer.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.nio.file.Path;
import java.util.Optional;

import java.time.ZoneId;

/** Propiedades mto.* de application.yml. */
@ConfigMapping(prefix = "mto")
public interface ExplorerConfig {

    /** Carpeta de los maestros. Sin ella la aplicación arranca vacía. */
    Optional<Path> dataDir();

    @WithDefault("lov-master.xlsx")
    String lovFile();

    @WithDefault("profile-master.xlsx")
    String profileFile();

    @WithDefault("true")
    boolean loadOnStartup();

    /** Cuántos perfiles pide a la base de datos cada página del streaming (/api/profiles/stream). */
    @WithDefault("500")
    int streamPageSize();

    /** Las tareas programadas (fase 4). */
    Jobs jobs();

    /**
     * mto.jobs.*. Los {@code @Scheduled} leen estas mismas propiedades con expresiones
     * ({@code every = "{mto.jobs.watch-every}"}); aquí están tipadas y documentadas, y Quarkus falla
     * al arrancar si falta alguna.
     */
    interface Jobs {

        /** Cada cuánto mira si ha cambiado un Excel ("30s", "5m"…; "off" lo apaga). */
        String watchEvery();

        /** Cuánto espera tras arrancar antes de mirar por primera vez. */
        String watchDelay();

        /** Cuándo saca la foto de calidad: cron de Quartz, con segundos ("off" lo apaga). */
        String qualityCron();

        /** La zona horaria del cron y del día de la foto. */
        ZoneId timeZone();
    }
}
