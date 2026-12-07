# Fase 4: tareas programadas (Scheduler)

**Objetivo:** que la aplicación trabaje sola. Un vigilante recarga un maestro en cuanto cambia su
Excel, sin `POST /api/loads`. Una tarea diaria guarda la calidad de cada paquete, para ver cómo
evoluciona. Y una API enseña las tareas, cuándo van a correr y cómo acabó la última ejecución, y
permite pausarlas.

**Qué aprendes:** `@Scheduled` con `every`, `delayed` y `cron` (Quartz), las expresiones de
configuración (`"{mto.jobs.…}"`) y `"off"`, `timeZone`, `concurrentExecution = SKIP`,
`skipExecutionIf`, la diferencia entre una tarea `void` (hilo de trabajo) y una `Uni<Void>` (event
loop), el bean `Scheduler` (listar, pausar, reanudar), y los eventos CDI que publica cada ejecución.

Esta guía explica el porqué de cada pieza y las trampas que salieron al probarla.

---

## Paso 1. Configuración — `application.yml` y `ExplorerConfig`

```yaml
mto:
  jobs:
    watch-every: 30s
    watch-delay: 1m
    quality-cron: "0 0 6 * * ?"     # Quartz: seg min hora día-mes mes día-semana
    time-zone: Europe/Madrid

"%test":
  mto:
    jobs:
      watch-every: "off"
      quality-cron: "off"
```

En `ExplorerConfig` va un grupo anidado, `Jobs jobs()`, con `timeZone()` como `ZoneId`: SmallRye
Config lo convierte solo, y una zona que no existe impide arrancar.

- **`"off"` apaga una tarea**: no se programa ni aparece en el `Scheduler`. Es lo que hacen los tests,
  para que un vigilante que importa en mitad de otro test no lo vuelva aleatorio. Cada test llama a
  la tarea cuando la necesita.
- ⚠️ **En YAML, `off` sin comillas es el booleano `false`**, no el texto `"off"`, y el Scheduler no
  entiende `false` como intervalo.
- ⚠️ **Un cron de Quartz tiene seis campos**, el primero los segundos. `0 6 * * *` (el de Unix) no
  vale. El `?` del día de la semana significa "me da igual": Quartz no admite `*` en el día del mes y
  en el de la semana a la vez.

📖 <https://quarkus.io/guides/scheduler-reference#intervals> ·
<https://www.quartz-scheduler.org/documentation/quartz-2.3.0/tutorials/crontrigger.html>

## Paso 2. El vigilante — `jobs/MasterWatchJob.java`

```java
@Scheduled(identity = IDENTITY,
        description = "Recarga los maestros que han cambiado",
        every = "{mto.jobs.watch-every}",
        delayed = "{mto.jobs.watch-delay}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
        skipExecutionIf = DataDirMissing.class)
void checkMasters() { … imports.importIfChanged() … }
```

- **`importIfChanged()` ya existía** (fase 1): compara la fecha y el tamaño de cada Excel con su
  última carga. Casi siempre no hace nada.
- **`identity`**: el nombre de la tarea en el `Scheduler`, la Dev UI y `/api/jobs`. Sin él, Quarkus
  inventa uno (`1_com.alejandro…#checkMasters`).
- **`delayed = 1m`**: la primera ejecución, un minuto después de arrancar. Sin él, el vigilante corría
  a la vez que `StartupImport` y se quedaba esperando su cerrojo.
- **`concurrentExecution = SKIP`**: si una importación tarda más que el intervalo, la siguiente
  ejecución se salta en vez de ponerse en cola detrás. Sin `SKIP` se ejecutarían dos a la vez.
- **`skipExecutionIf = DataDirMissing.class`**: un `Scheduled.SkipPredicate` que dice si hay que
  saltarse la ejecución. Sin carpeta de datos no hay nada que vigilar. ⚠️ **Tiene que ser un bean**
  (`@Singleton`): si no, Quarkus no arranca.
- **`void` → hilo de trabajo.** El Scheduler ejecuta un método `void` en un hilo que puede bloquearse.
  Es lo que necesita `MasterImportService`, que lee el Excel con Apache POI y espera a la base de
  datos con `VertxContextSupport.subscribeAndAwait`.

📖 <https://quarkus.io/guides/scheduler-reference#concurrent_execution> ·
<https://quarkus.io/guides/scheduler-reference#conditional_execution>

### Que el vigilante no inunde el SSE

Cada 30 s se llama a `importIfChanged()`. Antes de esta fase `MasterImportService` publicaba
`MastersImported` **siempre**, también cuando los dos ficheros venían `UNCHANGED`. Eso eran dos
eventos `import` cada 30 s en `GET /api/loads/events` y en `WatchImports`, y una invalidación de
caché que no hacía falta. Ahora el evento solo sale si algún fichero se ha cargado
(`anyMatch(FileImportResult::loaded)`). `ImportFeedTest.anImportThatLoadsNothingPublishesNothing` lo
fija.

## Paso 3. La foto de calidad — `V4`, `QualitySnapshot` y `QualityHistoryService`

`V4__foto_de_calidad.sql` crea `quality_snapshot`: una fila por paquete y día, con los cinco números
de `GET /api/quality` (perfiles, perfiles por revisar, ménsulas, ménsulas por revisar, valores sin
reconocer). `UNIQUE (snapshot_date, ep)` impide dos fotos del mismo paquete el mismo día.

- **Es la única tabla con histórico.** Las demás se borran y se reescriben en cada importación (manda
  el Excel); esta no la toca el importador.
- El campo se llama `snapshotDate` y no `day`: ⚠️ **`day` es una función de HQL**, y
  `find("day >= ?1")` no se entiende.

`QualityHistoryService.takeSnapshot()` es `@WithTransaction`:

```java
return quality.perExecutionPackage()                     // cacheada en Redis (fase 2)
        .map(all -> all.stream().map(q -> snapshot(today, now, q)).toList())
        .call(() -> snapshots.deleteDay(today))          // la de hoy, si ya había
        .call(this::persistAll);
```

- **Borrar y escribir en la misma transacción**: repetirla el mismo día sustituye la foto, y nunca
  queda un día a medias.
- **"Hoy" es el día de Madrid**, no el del servidor: `Clock.system(config.jobs().timeZone())`. En un
  contenedor en UTC, entre las 0:00 y la 1:00 de Madrid el día sería el anterior.
- `perExecutionPackage()` tiene su propio `@WithSession`: dentro de una transacción reutiliza su
  sesión, no abre otra.
- ⚠️ **Sin datos no se toca nada.** Si `perExecutionPackage()` viene vacío (la base de datos recién
  creada, o el cron cae mientras el arranque todavía importa), `takeSnapshot` no borra ni escribe, y
  la tarea lo dice en el log con un `WARN`. La primera versión borraba la foto del día antes de
  mirar, así que una ejecución en mal momento dejaba el día vacío. Salió probando con el cron cada
  minuto: la primera ejecución cayó entre la importación del LOV y la del maestro de perfiles.
  `QualityHistoryServiceTest` lo fija.

## Paso 4. La tarea diaria — `jobs/QualitySnapshotJob.java`

```java
@Scheduled(identity = IDENTITY,
        description = "Foto diaria de la calidad de cada paquete",
        cron = "{mto.jobs.quality-cron}",
        timeZone = "{mto.jobs.time-zone}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
Uni<Void> takeSnapshot() {
    return history.takeSnapshot().invoke(…log…).replaceWithVoid();
}
```

- **`Uni<Void>` → event loop.** El Scheduler se suscribe al `Uni` en el event loop, con un contexto de
  Vert.x, así que `@WithTransaction` funciona sin `VertxContextSupport`. ⚠️ **No puede bloquear**: es
  lo contrario de la tarea `void` del paso 2. Las dos formas en el mismo proyecto, cada una donde
  toca.
- **`timeZone`**: el cron se evalúa en Madrid. `GET /api/jobs` enseña la siguiente ejecución en UTC:
  `05:00Z` en invierno y `04:00Z` en verano, que en los dos casos son las 6:00 de Madrid.

📖 <https://quarkus.io/guides/scheduler-reference#scheduled_methods>

## Paso 5. Ver y controlar las tareas — `JobMonitor`, `JobControl` y `/api/jobs`

**`JobMonitor`** escucha los eventos CDI que publica el Scheduler al acabar cada ejecución
(`SuccessfulExecution`, `FailedExecution`) o al saltarla (`SkippedExecution`, con el motivo en
`getDetail()`). Guarda la última de cada tarea en un `ConcurrentHashMap`, porque las tareas terminan
en hilos distintos. Es el mismo patrón `@Observes` que `CacheInvalidator` en la fase 2.

- Una tarea que falla **no para el Scheduler**: la siguiente vez se vuelve a ejecutar. El fallo va al
  log desde `onFailure`.
- Está en memoria: al reiniciar se olvida. Para un histórico de verdad se guardaría en la base de datos,
  como la foto de calidad.

**`JobControl`** usa el bean `Scheduler`:

| `Scheduler` | Para |
|---|---|
| `getScheduledJobs()` | listar los `Trigger` (una tarea con `"off"` no está) |
| `getScheduledJob(id)` | uno; `null` si no existe → `ResourceNotFoundException` → 404 |
| `pause(id)` / `resume(id)` / `isPaused(id)` | pausar sin reiniciar; la pausa no sobrevive a un reinicio |
| `Trigger.getNextFireTime()` | la siguiente ejecución; con la tarea pausada se devuelve `null` |

⚠️ **No se enseña `Trigger.getPreviousFireTime()`.** En un cron, Quarkus lo inicializa con la hora
de arranque aunque la tarea no se haya ejecutado nunca, así que decía "se ejecutó a las 10:14" de una
tarea de las 6:00. `lastRun` (de `JobMonitor`) sí es una ejecución de verdad.

```
GET  /api/jobs                     las tareas, ordenadas por id
GET  /api/jobs/{id}                una
POST /api/jobs/{id}/pause          pausarla
POST /api/jobs/{id}/resume         reanudarla
GET  /api/quality/{ep}/history?days=30   las fotos de un paquete (1–366 días)
POST /api/quality/snapshots        sacar la foto de hoy ya, sin esperar a las 6:00
```

`JobResource` devuelve tipos normales (no `Uni`): Quarkus REST lo ejecuta en un hilo de trabajo, que
es lo correcto, porque el `Scheduler` no es reactivo.

📖 <https://quarkus.io/guides/scheduler-reference#scheduler> ·
<https://quarkus.io/guides/scheduler-reference#events>

## Paso 6. Probarlo a mano

```bash
MTO_DATA_DIR=/ruta/a/mto-configuration/data ./mvnw quarkus:dev
```

1. `curl -s localhost:8090/api/jobs | jq` → `master-watch` y `quality-snapshot`, con `nextRun`.
2. **El vigilante.** Pasado el minuto de `delayed`, en otra terminal `curl -N localhost:8090/api/loads/events`.
   Guarda el Excel (o `touch /ruta/a/data/lov-master.xlsx`). En menos de 30 s el log dice
   `Vigilante: recargados [lov-master.xlsx]` y el SSE recibe dos `import`: `LOV` en `LOADED` y
   `PROFILE` en `UNCHANGED` (el evento lleva el resultado de los dos ficheros). Si no cambia ninguno,
   el SSE no recibe nada.
3. **Pausar.** `curl -s -X POST localhost:8090/api/jobs/master-watch/pause | jq` → `"paused": true`
   y `nextRun: null`. Haz `touch` del Excel y espera un minuto: no pasa nada. Con `resume`, se recarga
   en la siguiente vuelta. Justo después de `resume`, `nextRun` puede enseñar una hora ya pasada (la
   que tenía al pausarla): el `Trigger` no la recalcula hasta que vuelve a ejecutarse.
4. **La foto.** `curl -s -X POST localhost:8090/api/quality/snapshots | jq` y después
   `curl -s localhost:8090/api/quality/EP11A/history | jq`.
5. **Dev UI** → tarjeta *Scheduler*: las dos tareas, con un botón para ejecutar una ya y otro para
   pausarla.

## Paso 7. Tests

En `%test` las dos tareas están en `"off"`: cada test llama al método de la tarea cuando quiere.

| Test | Qué demuestra | La técnica |
|---|---|---|
| `MasterWatchJobTest` | Sin cambios no publica nada; tras cambiar la fecha de un Excel lo recarga, y la siguiente vuelta ya no | Cambia la fecha con `Files.setLastModifiedTime` sobre una copia de los maestros inventados |
| `QualitySnapshotJobTest` | Dos fotos el mismo día dejan una por paquete, con los números de los maestros inventados | `@RunOnVertxContext` + `UniAsserter`: la tarea es un `Uni` |
| `QualityHistoryServiceTest` | Sin datos no borra la foto de hoy | Mockito, sin Quarkus: `@WithTransaction` no actúa al llamar al constructor |
| `DataDirMissingTest` | Sin carpeta, o con una que no existe, se salta | Mockito + `@TempDir`; sin Quarkus |
| `JobMonitorTest` | Guarda el resultado de cada evento, y el último manda | `Trigger` y `ScheduledExecution` de Mockito |
| `QualityHistoryApiTest` | `POST /snapshots`, el histórico de un paquete, uno sin fotos y `days` fuera de rango (400) | RestAssured |
| `JobApiTest` | Las dos tareas, la siguiente foto a las 6:00 de Madrid, pausar y reanudar, 404 en problem+json | `@TestProfile` que **enciende** las tareas, con intervalos de una hora para que no se disparen durante el test |
| `ImportFeedTest` | Una importación que no carga nada no publica nada | `AssertSubscriber` |

> ⚠️ **`@TestProfile` reinicia Quarkus.** Los tests con un perfil distinto no comparten la
> aplicación con los demás: Quarkus la para y la vuelve a arrancar con el otro perfil. Por eso solo
> lo usa `JobApiTest`, y conviene no multiplicarlos.

---

## Fase 4 terminada cuando
- `./mvnw verify` pasa (111 tests).
- `GET /api/jobs` enseña las dos tareas, y la foto de calidad está programada a las 6:00 de Madrid.
- Al guardar un Excel con la aplicación arrancada, se recarga solo y el SSE lo cuenta.

Siguiente: **fase 5**, un asistente para preguntar por los maestros en lenguaje natural, con
LangChain4j y Ollama en local.
