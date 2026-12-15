package com.alejandro.mtoexplorer.config;

import com.alejandro.mtoexplorer.ai.AiProvider;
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

    /** El asistente (fase 5). */
    Ai ai();

    /** mto.ai.*. */
    interface Ai {

        /**
         * Dónde corre el modelo: {@code ollama} (en esta máquina) o {@code anthropic} (Claude, en la
         * nube). Un valor que no sea ninguno de los dos impide arrancar.
         */
        @WithDefault("ollama")
        AiProvider provider();

        /**
         * Cuántas preguntas puede atender el modelo a la vez (fase 7, el {@code @Bulkhead} de
         * {@code MasterAssistant.chat}). Las que no caben se rechazan al momento con un 503. Ollama en CPU
         * contesta de una en una: 1. Con Claude caben más, pero cada una se paga.
         */
        @WithDefault("1")
        int maxConcurrent();

        /**
         * Cuántos segundos deja de preguntar al modelo tras varios fallos seguidos (fase 7, el
         * {@code @CircuitBreaker} de {@code MasterAssistant.chat}). Es un número y no un
         * {@code Duration} porque Fault Tolerance lo lee como número ({@code delay} + {@code delay-unit}).
         */
        @WithDefault("30")
        int circuitOpenSeconds();
    }
}
