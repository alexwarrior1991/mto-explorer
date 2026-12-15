# Fase 6: observabilidad (OpenTelemetry, Micrometer y Grafana)

**Objetivo:** ver por dentro lo que hace la aplicación sin poner un `LOG.info` en cada sitio. Por
ejemplo:
- cuánto tarda cada petición;
- de los 15 s de importar el maestro de perfiles, cuánto es leer el Excel y cuánto escribir;
- a qué herramientas llama el asistente y cuántos tokens gasta;
- qué línea del log pertenece a qué petición.

Todo se ve en Grafana, que en desarrollo levanta Quarkus solo.

**Qué aprendes:**
- Las tres señales y para qué sirve cada una: **trazas**, **métricas** y **logs**.
- OpenTelemetry en Quarkus, y el puente que deja escribir las métricas con la API de Micrometer.
- El Dev Service de **Grafana LGTM**: un contenedor con el colector, Tempo, Prometheus, Loki y Grafana.
- Lo que se traza solo: HTTP, PostgreSQL, Redis, el Scheduler y LangChain4j.
- Spans propios: `@WithSpan`, el `Tracer`, atributos, eventos y errores.
- Un `Sampler` propio, para no guardar lo que sobra.
- Métricas propias con `MeterRegistry`: `Counter`, `Timer` y `Gauge`. También escuchando los eventos
  CDI de LangChain4j.
- El contexto de Vert.x, que es lo que lleva la traza de un hilo a otro.
- Un panel de Grafana que va dentro del proyecto.
- Cómo probarlo sin colector, con exportadores en memoria.

Esta guía explica el porqué de cada pieza. También cuenta lo que las trazas descubrieron al montarlas:
un fallo de medida en la importación (paso 5) y dos problemas de contexto (paso 4).

📖 <https://quarkus.io/guides/observability> (el índice) ·
<https://quarkus.io/guides/telemetry-micrometer-to-opentelemetry> (el puente) ·
<https://quarkus.io/guides/observability-devservices-lgtm> (el Dev Service) ·
<https://docs.quarkiverse.io/quarkus-langchain4j/dev/observability.html> (LangChain4j)

---

## Cómo funciona

```
mto-explorer (quarkus:dev)
  │  OpenTelemetry SDK: trazas + métricas (API de Micrometer) + logs
  │
  └─ OTLP (http/protobuf) ──►  contenedor grafana/otel-lgtm  (Dev Service, solo en dev)
                                 ├─ OpenTelemetry Collector ──┬─► Tempo       (trazas)
                                 │                             ├─► Prometheus  (métricas)
                                 │                             └─► Loki        (logs)
                                 └─ Grafana  ◄── tú, en el navegador
```

- **Traza**: el recorrido de una operación (una petición, una tarea, una importación). Se compone de
  **spans**, uno por paso, cada uno con su principio, su fin, su padre y sus atributos. Responde a «¿por
  qué esta petición tardó 15 s?».
- **Métrica**: un número agregado en el tiempo (peticiones por segundo, filas de la última carga,
  tokens gastados). Barata de guardar, sin detalle. Responde a «¿cuánto?» y «¿está subiendo?».
- **Log**: lo de siempre, pero cada línea lleva el id de la traza en la que se escribió. Así se salta
  de una línea a su traza y al revés.

**La aplicación empuja, no se le pregunta.** El SDK manda las trazas cada pocos segundos y las
métricas cada 10 s (en dev) por OTLP, el protocolo de OpenTelemetry. No hay un `/q/metrics` que
Prometheus venga a leer. En el paso 1 está por qué.

---

## Paso 0. Docker y la imagen de LGTM

No hace falta instalar nada más que Docker, que ya tienes para PostgreSQL y Redis. La primera vez que
arranques `quarkus:dev`, Quarkus descarga `grafana/otel-lgtm` (~2,9 GB, una sola vez) y la arranca.

- La URL de Grafana está en la Dev UI (<http://localhost:8090/q/dev-ui>, tarjeta de LGTM) y en el log
  del arranque, en la línea `Waiting for 180 seconds for URL: http://localhost:32833/ (where port 32833
  maps to container port 3000)`. El puerto cambia en cada arranque.
- Usuario y contraseña: `admin` / `admin`.
- En los tests **no** arranca: los tests leen lo exportado en memoria (paso 9).

Si no quieres el contenedor en un arranque concreto:
`./mvnw quarkus:dev -Dquarkus.observability.enabled=false`. La aplicación funciona igual; lo que
exporta no llega a ningún sitio.

---

## Paso 1. Dependencias y configuración

### Una sola extensión — `pom.xml`

```xml
<dependency>
    <groupId>io.quarkus</groupId>
    <artifactId>quarkus-micrometer-opentelemetry</artifactId>
</dependency>
```

Esta extensión (el **puente**) trae `quarkus-opentelemetry`, `quarkus-micrometer` y la pieza que
convierte cada métrica de Micrometer en una de OpenTelemetry. Un solo SDK exporta las tres señales por
el mismo camino.

**Por qué el puente y no Micrometer con Prometheus.** La primera versión de esta fase usaba
`quarkus-opentelemetry` (trazas y logs) más `quarkus-micrometer-registry-prometheus` (métricas en
`/q/metrics`). Salían trazas y logs, pero el panel de métricas estaba vacío. La razón:
- El Prometheus de LGTM corre **dentro del contenedor** y tiene que **ir a buscar** las métricas a la
  aplicación.
- En `quarkus:dev` la aplicación escucha en `localhost`, que dentro del contenedor es el propio
  contenedor.
- En Prometheus, `up{job="lgtm"}` valía 0: no llegaba.

Con el puente las métricas **salen** de la aplicación, por el mismo OTLP que las trazas, y el
problema desaparece. Lo que se pierde es `/q/metrics`: para ver una métrica, Grafana.

> La extensión está en estado *preview* en Quarkus 3.40: puede cambiar de una versión a otra. Para
> esta fase compensa (una sola configuración, un solo exportador), pero conviene saberlo.

Para los tests hay una dependencia más, `io.opentelemetry:opentelemetry-sdk-testing`, con los
exportadores en memoria (paso 9).

### Quarkus 3.40.2

Esta fase sube la plataforma de 3.40.1.1 a **3.40.2**, en un commit aparte. Al probar la
observabilidad en `quarkus:dev` con recargas en caliente, la **segunda** recarga fallaba siempre con
`UnknownServiceException: ReactiveConnectionPool` (Hibernate Reactive). Es
[quarkusio/quarkus#57289](https://github.com/quarkusio/quarkus/issues/57289) y pasaba igual en `master`,
sin esta fase. Está arreglado en 3.40.2: tres recargas seguidas, las tres bien.

### `application.yml`

```yaml
quarkus:
  observability:
    lgtm:
      shared: false
  micrometer:
    binder:
      http-server:
        enabled: true
      jvm: true
  scheduler:
    tracing:
      enabled: true
    metrics:
      enabled: true
  log:
    console:
      format: "%d{HH:mm:ss,SSS} %-5p traceId=%X{traceId} [%c{3.}] (%t) %s%e%n"
```

- **`observability.lgtm.shared: false`.** Por defecto el contenedor se comparte entre aplicaciones, y
  Quarkus lo **para en la primera recarga en caliente**. Desde ahí no llega nada a Grafana y no avisa.
  Es [quarkusio/quarkus#57067](https://github.com/quarkusio/quarkus/issues/57067), abierto en 3.40.2.
  Sin compartir, el contenedor dura lo que dura `quarkus:dev`.
- **`micrometer.binder.*`.** El puente deja apagadas las métricas automáticas de Micrometer. Aquí se
  encienden dos:
  - `http.server.requests`: cada petición, por método, ruta (la plantilla, `/api/profiles/{id}`, no
    cada id) y código.
  - Las de la JVM: memoria, hilos, GC y clases.
- **`scheduler.tracing` y `scheduler.metrics`.** Sin ellos, las tareas de la fase 4 no dejan traza.
  Con ellos, cada vuelta del vigilante es una traza, y de ella cuelga la importación si hubo cambios.
- **`log.console.format`.** El id de la traza en cada línea (paso 7).

Y en el bloque de LangChain4j:

```yaml
  langchain4j:
    tracing:
      include-prompt: false
      include-completion: false
      include-tool-arguments: false
      include-tool-result: false
```

Son los valores por defecto, pero se dejan escritos a propósito: dicen que **la pregunta, la respuesta
y lo que entra y sale de cada herramienta no van en las trazas**. Son datos de los maestros, y una
traza puede acabar en un colector que no está en tu máquina. Es la misma idea que Ollama por defecto
(fase 5). Pónlos a `true` solo para depurar, y sabiendo adónde va la traza.

---

## Paso 2. Lo que se traza solo

Sin escribir nada, solo con la extensión, en Tempo aparece:

| Span | De dónde sale | Ejemplo |
|---|---|---|
| Servidor HTTP (`SERVER`) | Quarkus REST | `POST /api/loads`, `GET /api/profiles` |
| PostgreSQL (`CLIENT`) | cliente reactivo de Vert.x | `SELECT master_load`, `INSERT lov` (uno por sentencia) |
| Redis (`CLIENT`) | cliente de Redis | `get`, `set`, `scan`, `del` |
| Tarea (`INTERNAL`) | Scheduler (con `tracing.enabled`) | `master-watch`, `quality-snapshot` |
| Asistente | quarkus-langchain4j | `langchain4j.aiservices.MasterAssistant.chat` |
| Llamada al modelo | quarkus-langchain4j | `completion qwen3:8b`, con `gen_ai.usage.*` (tokens) |
| Herramienta | quarkus-langchain4j | `langchain4j.tools.quality`, con `gen_ai.tool.name` |
| Cliente HTTP | REST Client | el `POST` a Ollama o a Anthropic |

Lo que da cada uno, mirando `GET /api/quality/EP11A` dos veces:
- **La primera vez**: el `GET`, un `get` de Redis que no encuentra nada, varios `SELECT` y un `set`.
- **La segunda**: el `GET` y un `get` de Redis, nada más.

Es la caché de la fase 2, vista desde fuera.

`quarkus.otel.instrument.vertx-sql-client` apagaría los spans de PostgreSQL, pero **todos**: no deja
elegir cuáles. Para quitar solo los que sobran, el paso 4.

---

## Paso 3. Spans propios — `imports/MasterImportService.java`

Lo automático no sabe qué es «importar un maestro». Para eso hay dos herramientas.

### `@WithSpan`: un método, un span

```java
@WithSpan
public List<FileImportResult> importIfChanged() { … }

@WithSpan
public List<FileImportResult> importAll() { … }
```

- El span se llama `MasterImportService.importAll`.
- Si ya hay uno abierto (la petición HTTP, la tarea del Scheduler), cuelga de él. Si no, empieza una
  traza.
- Es un **interceptor de CDI**, así que tiene las limitaciones de siempre:
  - solo actúa cuando el método se llama **desde otro bean**;
  - en un método `private`, o llamado desde la misma clase (`this.importMasters()`), no hace nada.

### El `Tracer`: un span a mano, con lo que solo se sabe dentro

Cada maestro es un span hijo, y sus atributos (el fichero, cómo acabó, las filas) solo se conocen
mientras se importa. Por eso se crea a mano:

```java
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
    span.recordException(e);
    span.setStatus(StatusCode.ERROR, e.getMessage());
    throw e;
} finally {
    span.end();
}
```

- **`Tracer`** se inyecta como cualquier bean.
- **`makeCurrent()`** lo hace el span activo: lo que pase dentro (las consultas a PostgreSQL) cuelga de
  él. Es un `Scope` y se cierra con el `try`.
- **`end()` en el `finally`.** Un span sin cerrar **no se exporta nunca**: si la importación fallara y
  el `end()` estuviera después del `return`, la traza se perdería justo cuando más falta hace.
- **`recordException` y `StatusCode.ERROR`.** La excepción queda en el span con su pila, y la traza
  sale en rojo en Grafana.
- **Los nombres de los atributos** están en `observability/ImportTelemetry.java`: `mto.master`,
  `mto.file`, `mto.import.status` y `mto.import.rows`. El prefijo `mto.` los separa de los de
  OpenTelemetry (`http.*`, `db.*`). Son `AttributeKey` con tipo, así que un `long` no puede llegar
  como texto.

### Un evento: un instante dentro del span

```java
M master = reader.read(new MasterWorkbook(path));
Span.current().addEvent("Excel leído", Attributes.of(ImportTelemetry.ROWS, (long) master.rows()));
```

En Grafana es una marca en la barra del span. Lo que hay antes es leer el Excel; lo que hay después,
escribirlo en PostgreSQL.

`Span.current()` devuelve el span activo, el del `makeCurrent()` de arriba. Si no hay ninguno devuelve
uno que no hace nada, así que la línea no falla nunca.

---

## Paso 4. La primera traza de la importación: dos problemas

Con lo del paso 3, la primera traza del arranque no se parecía a lo esperado. Salieron dos problemas,
y cada uno enseña algo.

### 4.1. 31.847 trazas sueltas — `imports/StartupImport.java`

Al arrancar con los maestros reales, Tempo tenía **31.847 trazas**, una por sentencia SQL, todas sin
padre. El span `MasterImportService.importIfChanged` existía, pero vacío.

**La causa** es cómo viaja el contexto en Quarkus reactivo:
- OpenTelemetry guarda el span activo en el **contexto de Vert.x** (un *duplicated context*), no en el
  hilo.
- Cada operación reactiva lo lleva consigo, aunque cambie de hilo.
- `VertxContextSupport.subscribeAndAwait` (fase 5, la forma de esperar a Hibernate Reactive desde
  código bloqueante) **reutiliza el contexto de quien llama si lo hay**. Si no lo hay, crea uno nuevo.
- Una petición HTTP o una tarea del Scheduler corren en un *worker* que ya tiene contexto. El span
  viaja con él hasta las consultas.
- El arranque (`@Observes StartupEvent`) corre en el hilo `main`, **sin contexto de Vert.x**. Cada
  `subscribeAndAwait` creaba uno nuevo y vacío, sin el span de la importación. Cada sentencia empezaba
  su propia traza.

**El arreglo:** llamar al importador desde un worker con contexto, como una petición más.

```java
void onStart(@Observes StartupEvent event, ExplorerConfig config, MasterImportService imports) {
    if (config.loadOnStartup()) {
        VertxContextSupport.executeBlocking(imports::importIfChanged).await().indefinitely();
    }
}
```

`executeBlocking` ejecuta el método en un worker con un contexto nuevo. El `await()` hace que el
arranque siga esperando a que termine: la aplicación no atiende peticiones con la base de datos a
medio cargar, como antes.

> **La regla:** el trabajo bloqueante que entra en código reactivo **desde `main`** (un observador de
> `StartupEvent`, un `main` propio) va dentro de `executeBlocking`. Desde una petición o una tarea
> programada no hace falta: ya hay contexto.

### 4.2. Una traza de 31.000 spans — `observability/ImportSampler.java`

Arreglado el contexto, las 31.847 sentencias pasaron a ser hijas de `import PROFILE`: una sola traza
con 31.000 spans. Grafana tarda en abrirla y no se lee: miles de `INSERT profile` iguales. Además, el
exportador las manda todas a Tempo en cada arranque.

El span `import PROFILE` ya dice lo importante: cuánto tardó, cuántas filas leyó, cómo acabó y cuánto
fue leer y cuánto escribir (el evento). Las sentencias de una en una no añaden nada.

**El arreglo es un `Sampler`**: la pieza que decide, **al empezar** cada span, si se guarda.

```java
@ApplicationScoped
public class ImportSampler implements Sampler {

    private final Sampler defaultSampler = Sampler.parentBased(Sampler.alwaysOn());

    @Override
    public SamplingResult shouldSample(Context parentContext, String traceId, String name, SpanKind spanKind,
                                       Attributes attributes, List<LinkData> parentLinks) {
        if (spanKind == SpanKind.CLIENT && isMasterImport(Span.fromContext(parentContext))) {
            return SamplingResult.drop();
        }
        return defaultSampler.shouldSample(parentContext, traceId, name, spanKind, attributes, parentLinks);
    }

    static boolean isMasterImport(Span parent) {
        return parent instanceof ReadableSpan readable && readable.getAttribute(ImportTelemetry.MASTER) != null;
    }
}
```

- **Un bean `Sampler` sustituye al de la configuración** (`quarkus.otel.traces.sampler`). Quarkus lo
  busca por CDI, igual que hace con los exportadores (paso 9).
- **Qué descarta:** los spans de cliente (`SpanKind.CLIENT`: PostgreSQL y Redis) cuyo padre directo sea
  el span de un maestro, el que lleva `mto.master`.
- **El resto se lo pasa al sampler por defecto de Quarkus**, `parentbased_always_on`: guarda todo lo
  que no cuelgue de un padre descartado.
- **`ReadableSpan`.** El `Span` de la API no deja leer atributos. Dentro de la aplicación, el que hay
  es el del SDK, que sí deja.
- **Solo mira al padre directo.** Las consultas de la caché (el `scan`/`del` de Redis tras importar)
  cuelgan de `importAll`, no de un maestro, y se siguen viendo.

Descartar no cuesta casi nada: el SDK crea un span vacío que no graba atributos ni se exporta. Que se
descartan se ve en la métrica del propio SDK: `otel_sdk_span_started_total` con `sampling_result="DROP"`
subió en 31.847.

**Por qué un sampler y no quitar los spans de otra forma:**
- `quarkus.otel.instrument.vertx-sql-client=false` los quita **todos**, también los de las consultas
  de la API, que sí interesan (paso 2).
- Un `SpanProcessor` que los filtre al terminar llega tarde: el span ya ha grabado sus atributos.

---

## Paso 5. Lo que la traza descubrió: la duración que no medía la escritura — `imports/store/MasterStore.java`

Con la traza limpia se vio que no cuadraba con los datos:

| Fuente | `import PROFILE` |
|---|---|
| Span de la importación (Tempo) | 12,5 s |
| `master_load.duration_ms` (la tabla de la fase 1, la que enseña `GET /api/loads`) | 5,3 s |

Las dos miden lo mismo. La diferencia estaba en **Hibernate**:
- `persist()` **no escribe**: deja la entidad en la sesión.
- Los `INSERT` salen al hacer *flush*, que si no se pide es al confirmar la transacción.
- `MasterStore.replace` pedía el registro de la carga (`load.get()`, que calcula la duración) después
  de los `persistAll`, que hasta ese momento no habían escrito nada. La duración de la tabla medía leer
  el Excel y poco más; los 7 s de escribir caían fuera.

**El arreglo:** un *flush* antes de medir.

```java
.chain(() -> persistAll(master.unrecognized()))
.chain(MasterStore::flush)
.chain(() -> loads.persist(load.get()));

private static Uni<Void> flush() {
    return Panache.getSession().chain(Mutiny.Session::flush);
}
```

Después del arreglo, `master_load` dice ~14,6 s para perfiles y ~0,5 s para LOV, lo mismo que la
traza. El total no cambia: los `INSERT` se lanzaban igual, solo que más tarde.

> **La lección:** una duración medida a mano mide lo que el código *cree* que pasa. La traza mide lo
> que pasa. Este fallo estaba desde la fase 1 y ningún test lo veía: los maestros de los tests son tan
> pequeños que la escritura no se nota.

---

## Paso 6. Métricas

### Las automáticas

Con el puente y los `binder` del paso 1, en Prometheus aparecen sin escribir nada:

| Métrica (nombre en Prometheus) | Qué es |
|---|---|
| `http_server_requests_milliseconds_count`/`_sum` | Peticiones y su tiempo, por `method`, `uri`, `status`, `outcome` |
| `jvm_memory_used_bytes{area="heap"}` | Memoria de la JVM |
| `scheduled_methods_milliseconds_*` | Cada vuelta de una tarea del Scheduler |
| `langchain4j_aiservices_counted_total` | Preguntas al asistente, con `result` y `exception` |
| `langchain4j_aiservices_timed_milliseconds_*` | Lo que tarda cada pregunta |
| `gen_ai_client_token_usage_total` | Tokens, por `gen_ai_token_type` (`input`/`output`) y modelo |
| `gen_ai_client_operation_duration_milliseconds_*` | Lo que tarda cada llamada al modelo |
| `redis_*`, `postgresql_*` | Los pools de conexiones |

Ojo con los nombres: en el código, Micrometer usa puntos (`http.server.requests`). Al pasar por OTLP a
Prometheus se cambian por `_`, se les añade la unidad (`_milliseconds`, `_bytes`) y, a los contadores,
`_total`. Además, todas llevan `service_name="mto-explorer"`.

### Las propias — `observability/ImportMetrics.java`

Tres tipos de medidor, uno de cada:

| Métrica | Tipo | Qué cuenta |
|---|---|---|
| `mto.import.loads` | `Counter` | Cuántas veces se ha cargado cada maestro. Solo sube. |
| `mto.import.duration` | `Timer` | Cuánto tardó cada carga: cuenta, suma y máximo. |
| `mto.import.rows` | `Gauge` | Filas de la última carga. Sube y baja. |

```java
void onImport(@Observes MastersImported event) {
    for (FileImportResult result : event.results()) {
        if (result.loaded()) {
            record(result);
        }
    }
}

private void record(FileImportResult result) {
    Tags tags = Tags.of("master", result.master());
    registry.counter("mto.import.loads", tags).increment();
    registry.timer("mto.import.duration", tags).record(Duration.ofMillis(result.durationMs()));
    rows.computeIfAbsent(result.master(), master -> registry.gauge("mto.import.rows", tags, new AtomicInteger()))
            .set(result.rows());
}
```

- **Escucha `MastersImported`**, el mismo evento que vacía la caché (fase 2) y avisa por SSE. El
  importador no sabe que las métricas existen.
- **`registry.counter(nombre, tags)`** devuelve siempre el mismo contador para el mismo nombre y
  etiquetas: se puede llamar cada vez, sin guardarlo.
- **El `Gauge` es distinto: no se le da un valor, se le da un objeto del que leerlo.** Micrometer lee
  el `AtomicInteger` cuando exporta, no cuando cambia. Además lo guarda con una **referencia débil**:
  si nadie más lo guarda, el recolector de basura se lo lleva y la métrica pasa a `NaN`. El mapa
  `rows` es esa otra referencia.
- **Etiquetas con pocos valores.** `master` solo puede ser `LOV` o `PROFILE`. Cada combinación de
  etiquetas es una serie distinta en Prometheus. Una etiqueta con el nombre del fichero o el id de
  una vía crearía una serie por valor, sin límite: es el error clásico de las métricas (*cardinalidad*).
  Lo que tiene muchos valores va en los atributos del span, no en la métrica.

### Las del asistente — `observability/AssistantMetrics.java`

quarkus-langchain4j ya mide cada pregunta y cada llamada al modelo (tabla de arriba), y deja un span
por herramienta. Lo que no da es **cuántas veces se usa cada herramienta**. Para eso publica los
eventos de LangChain4j como **eventos CDI**:

```java
void onTool(@Observes ToolExecutedEvent event) {
    registry.counter("mto.assistant.tool.calls", "tool", event.request().name()).increment();
}
```

Ni una línea en `MasterTools`. El evento sale también cuando la herramienta falla (lo que vuelve al
modelo es el texto de `toolFailed`), así que cuenta **llamadas**, no aciertos.

### Sin percentiles

Un `Timer` de Micrometer llega a OpenTelemetry como **histograma**, pero sin cubos: solo el `+Inf`.
`histogram_quantile(0.95, …)` no tiene con qué calcular y el p95 sale vacío. Por eso el panel usa
**medias** (`_sum / _count`) y el máximo. Para un p95 de verdad habría que definir los cubos del
histograma (una *View* de OpenTelemetry); queda como ejercicio (ver «Límites»).

---

## Paso 7. Logs con su traza

```yaml
format: "%d{HH:mm:ss,SSS} %-5p traceId=%X{traceId} [%c{3.}] (%t) %s%e%n"
```

OpenTelemetry pone `traceId` y `spanId` en el **MDC** del log mientras hay un span activo, y `%X{…}` lo
escribe. Una línea de la importación queda así:

```
09:01:16,630 INFO  traceId=df030950ca6440aaf297f4d918092e4c [com.ale.mto.imp.MasterImportService] (vert.x-worker-thread-1) Importado profile-master.xlsx: 30215 filas en 13997 ms
```

- Con ese id, en Grafana → Explore → Tempo → *TraceQL*, pegado tal cual como consulta, sale la
  traza. Es la del arranque: `vert.x-worker-thread-1` es el worker del paso 4.1.
- Las líneas que no salen de una petición, una tarea o la importación van con `traceId=` vacío.

Además, el puente **exporta los logs por OTLP a Loki**, cada uno con el `trace_id` y el `span_id`
del span en el que se escribió. En Grafana → Explore → Loki, una línea con `trace_id` tiene un botón
para abrir su traza en Tempo; el enlace ya viene configurado en LGTM.

---

## Paso 8. El panel de Grafana — `META-INF/grafana/grafana-dashboard-mto-explorer.json`

El Dev Service carga solo cualquier `src/main/resources/META-INF/grafana/grafana-dashboard-*.json`. En
Grafana → *Dashboards* aparece **mto-explorer**, con tres filas:

| Fila | Paneles |
|---|---|
| Peticiones (HTTP) | Peticiones por ruta · Latencia media por ruta · Respuestas de error |
| Importación de los maestros | Filas de la última carga · Cargas desde que arrancó · Duración media de una carga |
| Asistente (LangChain4j) | Preguntas (por resultado) · Tiempo medio de una pregunta y de una llamada al modelo · Tokens · Herramientas que usa el modelo |

Debajo hay un panel con la memoria de la JVM (*heap* usado y reservado).

- Las rutas de `/q/` (Dev UI, salud) no aparecen en los paneles de HTTP: son ruido.
- Al ser un fichero del proyecto, Grafana lo trata como **provisionado**: se puede tocar en pantalla,
  pero no guardar encima. Para cambiarlo:
  1. Edítalo en Grafana.
  2. *Export* → *Export as JSON*.
  3. Pega el JSON en el fichero.
  4. Reinicia `quarkus:dev`: el panel se lee al arrancar el contenedor.
- Las consultas de los paneles son PromQL normal. Por ejemplo, la duración media de una carga:
  ```
  sum by (master) (mto_import_duration_milliseconds_sum{service_name="mto-explorer"})
    / sum by (master) (mto_import_duration_milliseconds_count{service_name="mto-explorer"})
  ```

### Buscar trazas (TraceQL)

En Explore → Tempo → *Search* → *TraceQL*:

```
{ resource.service.name = "mto-explorer" && span.mto.master = "PROFILE" }   # las importaciones de perfiles
{ name = "import PROFILE" && duration > 10s }                                # las que tardaron más de 10 s
{ span.mto.import.status = "LOADED" }                                       # las que cargaron algo
{ resource.service.name = "mto-explorer" && status = error }                # lo que acabó en error
{ span.gen_ai.tool.name = "quality" }                                       # preguntas que usaron quality
{ kind = server && duration > 1s }                                          # peticiones lentas
```

Y en Loki: `{service_name="mto-explorer"} |= "Importado"`.

---

## Paso 9. Tests

Los tests no tienen Grafana. Las tres preguntas que responden son: ¿sale la traza con la forma
esperada?, ¿descarta el sampler lo que debe?, ¿llegan las métricas?

### Exportadores en memoria — `src/test/.../observability/InMemoryTelemetry.java`

Quarkus elige los exportadores **por CDI** (`quarkus.otel.*.exporter=cdi`, el valor por defecto): si
hay un bean `SpanExporter`, `MetricExporter` o `LogRecordExporter`, usa ese en lugar del de OTLP.
`InMemoryTelemetry` produce los tres de `opentelemetry-sdk-testing`:

```java
@Produces
@Singleton
InMemorySpanExporter spanExporter() {
    return spans;
}
```

- Como está en `src/test`, vale para **todos** los `@QuarkusTest`: ninguno intenta mandar nada a un
  colector que no existe.
- **Los exportadores van por lotes**: las trazas cada pocos segundos, las métricas cada minuto.
  `flush()` llama a `forceFlush()` en los tres proveedores del SDK. Por eso un test no espera.
- **`spans(ready)` repite hasta que se cumple la condición** (máximo 10 s). El span del servidor HTTP
  se cierra cuando la respuesta ya ha salido, así que el test puede tener la respuesta antes de que el
  span exista. Un `flush()` solo no basta.
- **`OpenTelemetry` se pide con `Instance<>`**, al usarlo. Para crearlo, Quarkus necesita los
  exportadores que produce esta misma clase: pedirlo en el constructor sería un ciclo.

### Los tests

| Test | Qué fija |
|---|---|
| `ImportSamplerTest` (unitario) | Descarta el SQL hijo de un maestro; guarda el de lo demás; solo mira al padre directo |
| `ImportMetricsTest` (unitario) | Un `Counter` y un `Timer` por maestro; el `Gauge` tiene las filas de la última carga; lo `UNCHANGED` no cuenta |
| `TelemetryTest` (`@QuarkusTest`) | `POST /api/loads` → `importAll` → `import LOV` y `import PROFILE`, con sus atributos y el evento, sin hijos SQL; el log de la importación lleva el span de su maestro; una pregunta es una traza con su herramienta, sin argumentos ni resultado; las métricas propias y las de las extensiones llegan a OpenTelemetry |

`ImportSamplerTest` monta un `SdkTracerProvider` con el sampler y un `InMemorySpanExporter`, sin
Quarkus: el sampler es una clase normal.

**Por qué `ImportMetricsTest` usa `SimpleMeterRegistry` y no el de Quarkus.** Con el puente, los
medidores del `MeterRegistry` de la aplicación **no se pueden leer**: `counter.count()` devuelve `NaN`
y avisa de que no está soportado. Las métricas viven en OpenTelemetry, no en Micrometer. Así que:
- **La lógica** (qué se cuenta y con qué etiquetas) se prueba con un registro de Micrometer en
  memoria.
- **Que llega a OpenTelemetry** se prueba en `TelemetryTest`, leyendo el `InMemoryMetricExporter`.

**Se comprobó que los tests detectan el fallo.** Con el sampler desactivado (que guarde todo),
`anImportIsOneTraceWithASpanPerMaster` falla: aparecen los `INSERT` como hijos de `import LOV`.

---

## Fuera de desarrollo

El Dev Service solo existe en `quarkus:dev`. En un despliegue:
- **Hace falta un colector OTLP**: un OpenTelemetry Collector, Grafana Alloy, Grafana Cloud, Jaeger,
  etc.
- **Se indica con una variable de entorno**: `QUARKUS_OTEL_EXPORTER_OTLP_ENDPOINT=http://colector:4317`.
  Fuera de dev el protocolo por defecto es gRPC, puerto 4317.
- **Sin colector**: `QUARKUS_OTEL_SDK_DISABLED=true` apaga el SDK al arrancar. No hay que recompilar.
- **Antes de mandar trazas a un colector que no es tuyo**, recuerda el paso 1: los atributos de los
  spans llevan nombres de ficheros y de herramientas, y con `include-*` a `true` llevarían datos de los
  maestros.

---

## Límites y siguientes pasos

- **Sin percentiles** (paso 6). Para un p95 de la importación o de las peticiones, una *View* de
  OpenTelemetry con cubos explícitos para `mto.import.duration` y `http.server.requests`.
- **Las métricas propias viven en memoria.** Tras un reinicio sin cambios en los Excel,
  `mto.import.rows` no aparece hasta la siguiente carga. El dato persistente es `master_load`.
- **Sin alertas.** Grafana puede avisar (p. ej., un span de importación en error, o respuestas 5xx);
  en local no compensa.
- **El puente es *preview*** (paso 1): al subir de Quarkus, revisar las notas de versión.
- **#57067 sigue abierto**: cuando se arregle, `shared: false` sobra.
- **Muestreo por porcentaje.** Con mucho tráfico se guardaría, por ejemplo, el 10 % de las trazas
  (`Sampler.traceIdRatioBased(0.1)` como sampler por defecto dentro de `ImportSampler`). Aquí el
  tráfico es una persona.

---

## Fase 6 terminada cuando
- `./mvnw verify` pasa (144 tests), sin colector ni Grafana.
- En `quarkus:dev`, el panel **mto-explorer** de Grafana enseña datos en las tres filas tras
  importar, hacer unas peticiones y una pregunta.
- La traza de una importación es `importIfChanged`/`importAll` → `import LOV` + `import PROFILE`, con
  sus atributos y el evento «Excel leído», y sin miles de spans de SQL.
- `GET /api/loads` y la traza dan la misma duración para cada maestro.
- Una línea del log de la importación lleva `traceId=…`, y ese id abre su traza en Grafana.

Siguiente: [fase 7](fase-7.md), que el asistente aguante a un modelo que falla.
