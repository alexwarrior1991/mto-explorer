package com.alejandro.mtoexplorer.imports;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.vertx.VertxContextSupport;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * Importa los maestros al arrancar, si han cambiado desde la última vez.
 *
 * <p>No llama al importador desde el hilo de arranque ({@code main}), que no tiene contexto de Vert.x,
 * sino desde un worker con uno ({@link VertxContextSupport#executeBlocking}), como una petición o una
 * tarea del Scheduler. La razón son las trazas (fase 6): el span abierto va en ese contexto, y el
 * importador lo comparte con Hibernate Reactive. Desde {@code main}, cada sentencia SQL de la
 * importación salía como una traza suelta, sin padre: más de 30.000 con el maestro real.
 *
 * <p>El arranque sigue esperando a que termine ({@code await}): la aplicación no atiende peticiones
 * con la base de datos a medio cargar.
 */
@ApplicationScoped
class StartupImport {

    void onStart(@Observes StartupEvent event, ExplorerConfig config, MasterImportService imports) {
        if (config.loadOnStartup()) {
            VertxContextSupport.executeBlocking(imports::importIfChanged).await().indefinitely();
        }
    }
}
