package com.alejandro.mtoexplorer.imports;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import com.alejandro.mtoexplorer.entity.MasterLoad;
import com.alejandro.mtoexplorer.imports.event.MastersImported;
import com.alejandro.mtoexplorer.imports.excel.MasterWorkbook;
import com.alejandro.mtoexplorer.imports.reader.LovMaster;
import com.alejandro.mtoexplorer.imports.reader.LovMasterReader;
import com.alejandro.mtoexplorer.imports.reader.MasterReader;
import com.alejandro.mtoexplorer.imports.reader.ProfileMaster;
import com.alejandro.mtoexplorer.imports.reader.ProfileMasterReader;
import com.alejandro.mtoexplorer.imports.reader.ReadMaster;
import com.alejandro.mtoexplorer.imports.store.MasterStore;
import com.alejandro.mtoexplorer.observability.ImportTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import org.jboss.logging.Logger;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * Orquesta la importación de los dos maestros: decide cuáles hay que cargar, los lee y los guarda.
 * No sabe leer Excel (eso es {@code reader}) ni escribir en la base de datos (eso es {@code store}).
 *
 * <p>Al terminar publica un evento CDI {@link MastersImported}: la caché se vacía y el canal SSE avisa
 * sin que este servicio sepa nada de ellos.
 *
 * <p>Es BLOQUEANTE a propósito: leer un Excel es E/S bloqueante. Se llama desde hilos que pueden
 * bloquearse (el de arranque, un endpoint {@code @Blocking}, el Scheduler de la fase 4), y entra en
 * Hibernate Reactive con {@link VertxContextSupport#subscribeAndAwait}. Nunca desde el event loop.
 *
 * <p>Trazas (fase 6): cada importación es un span ({@code @WithSpan}) con uno hijo por maestro
 * ({@code import LOV}, {@code import PROFILE}) que se crea a mano con el {@link Tracer}, porque sus
 * atributos (el fichero, cómo acabó, las filas) solo se saben dentro. Las sentencias SQL de un maestro
 * no se guardan: ver {@code ImportSampler}.
 */
@ApplicationScoped
public class MasterImportService {

    private static final Logger LOG = Logger.getLogger(MasterImportService.class);

    private final ExplorerConfig config;
    private final LovMasterReader lovReader;
    private final ProfileMasterReader profileReader;
    private final MasterStore store;
    private final Tracer tracer;

    private final Event<MastersImported> imported;

    MasterImportService(ExplorerConfig config, LovMasterReader lovReader, ProfileMasterReader profileReader,
                        MasterStore store, Tracer tracer, Event<MastersImported> imported) {
        this.config = config;
        this.lovReader = lovReader;
        this.profileReader = profileReader;
        this.store = store;
        this.tracer = tracer;
        this.imported = imported;
    }

    /**
     * Importa los ficheros que han cambiado desde su última carga (o que no se han cargado nunca).
     *
     * <p>{@code @WithSpan}: un span con el nombre de la clase y del método. Si ya hay uno abierto (la
     * petición HTTP, la tarea del Scheduler) cuelga de él; si no (el arranque), empieza una traza.
     * Como todo interceptor de CDI, solo funciona en un método que se llama desde otro bean: en
     * {@link #importMasters}, privado y llamado desde aquí, no haría nada.
     */
    @WithSpan
    public List<FileImportResult> importIfChanged() {
        return importMasters(false);
    }

    /** Importa los dos ficheros aunque no hayan cambiado. */
    @WithSpan
    public List<FileImportResult> importAll() {
        return importMasters(true);
    }

    /**
     * synchronized: dos importaciones a la vez (el arranque, una petición, el vigilante de la
     * fase 4) se pisarían.
     *
     * <p>El evento solo se publica si se ha cargado algún fichero: el vigilante pregunta cada 30 s,
     * y casi siempre la respuesta es "nada ha cambiado". Sin esta condición, cada cliente del SSE y
     * de gRPC recibiría dos avisos UNCHANGED cada 30 s. Se publica dentro del {@code synchronized},
     * para que los avisos salgan en el mismo orden que las importaciones.
     */
    private synchronized List<FileImportResult> importMasters(boolean force) {
        List<FileImportResult> results = importBoth(force);
        if (results.stream().anyMatch(FileImportResult::loaded)) {
            imported.fire(new MastersImported(Instant.now(), results));
        }
        return results;
    }

    private List<FileImportResult> importBoth(boolean force) {
        Optional<Path> dataDir = config.dataDir();
        if (dataDir.isEmpty()) {
            LOG.warn("mto.data-dir (MTO_DATA_DIR) no está definido: no hay maestros que importar");
            return List.of(
                    FileImportResult.missing(LovMasterReader.MASTER, config.lovFile(), "mto.data-dir no definido"),
                    FileImportResult.missing(ProfileMasterReader.MASTER, config.profileFile(),
                            "mto.data-dir no definido"));
        }
        // El de LOVs primero, como en mto-configuration: los perfiles usan sus códigos.
        return List.of(
                importMaster(LovMasterReader.MASTER, dataDir.get().resolve(config.lovFile()), force, lovReader,
                        (LovMaster master, Supplier<MasterLoad> load) -> store.replace(master, load)),
                importMaster(ProfileMasterReader.MASTER, dataDir.get().resolve(config.profileFile()), force,
                        profileReader,
                        (ProfileMaster master, Supplier<MasterLoad> load) -> store.replace(master, load)));
    }

    /**
     * Un span por maestro, a mano: {@code makeCurrent()} lo hace el padre de lo que pase dentro (las
     * consultas a la base de datos, que el sampler descarta), y {@code end()} va en el {@code finally}
     * para que se cierre también si la importación falla. Un span sin cerrar no se exporta nunca.
     */
    private <M extends ReadMaster> FileImportResult importMaster(
            String masterName, Path path, boolean force, MasterReader<M> reader,
            BiFunction<M, Supplier<MasterLoad>, Uni<MasterLoad>> save) {

        Span span = tracer.spanBuilder("import " + masterName)
                .setAttribute(ImportTelemetry.MASTER, masterName)
                .setAttribute(ImportTelemetry.FILE, path.getFileName().toString())
                .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            FileImportResult result = doImport(masterName, path, force, reader, save);
            span.setAttribute(ImportTelemetry.STATUS, result.status().name());
            span.setAttribute(ImportTelemetry.ROWS, (long) result.rows());
            return result;
        } catch (RuntimeException e) {
            // La excepción queda en el span (con su traza de pila) y la traza sale en rojo en Grafana.
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage());
            throw e;
        } finally {
            span.end();
        }
    }

    private <M extends ReadMaster> FileImportResult doImport(
            String masterName, Path path, boolean force, MasterReader<M> reader,
            BiFunction<M, Supplier<MasterLoad>, Uni<MasterLoad>> save) {

        String name = path.getFileName().toString();
        if (!MasterFile.exists(path)) {
            LOG.warnf("No existe %s", path);
            return FileImportResult.missing(masterName, name, "no existe " + path);
        }
        MasterFile file = MasterFile.of(path);
        if (!force && file.sameAs(await(() -> store.latestLoad(name)))) {
            LOG.infof("%s no ha cambiado desde la última carga", name);
            return FileImportResult.unchanged(masterName, name);
        }

        long start = System.nanoTime();
        M master = reader.read(new MasterWorkbook(path));
        // Un evento es un instante dentro del span: en Grafana separa lo que tardó leer el Excel de lo
        // que tardó escribirlo.
        Span.current().addEvent("Excel leído", Attributes.of(ImportTelemetry.ROWS, (long) master.rows()));
        MasterLoad saved = await(() -> save.apply(master, () -> loadRecord(file, master.rows(), start)));
        LOG.infof("Importado %s: %d filas en %d ms", name, saved.rowCount, saved.durationMs);
        return FileImportResult.loaded(masterName, name, saved.rowCount, saved.durationMs);
    }

    private static MasterLoad loadRecord(MasterFile file, int rows, long start) {
        MasterLoad load = new MasterLoad();
        load.fileName = file.name();
        load.lastModified = file.lastModified();
        load.sizeBytes = file.size();
        load.rowCount = rows;
        load.loadedAt = Instant.now();
        load.durationMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
        return load;
    }

    /** Ejecuta código reactivo desde un hilo bloqueante y espera su resultado. */
    private static <T> T await(Supplier<Uni<T>> work) {
        try {
            return VertxContextSupport.subscribeAndAwait(work);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
