# mto-explorer

Explorador de los maestros de infraestructura de MTO (`lov-master.xlsx` y `profile-master.xlsx`),
hecho con **Quarkus** para aprenderlo con datos reales.

**No depende del ecosistema MTO**: no habla con `mto-configuration`, ni con RabbitMQ, ni con
Keycloak. Lee los mismos Excel que genera `mto-configuration/data/tools` y los sirve para
consultarlos, también en lenguaje natural con un modelo que corre en local (Ollama) o, si se elige,
con Claude.

## Requisitos

- Java 21 o superior.
- Docker arrancado: Dev Services levanta PostgreSQL y Redis en desarrollo y en los tests, y Keycloak
  solo en desarrollo.
- Para el asistente (fase 5), [Ollama](https://ollama.com/download) con un modelo descargado:
  `ollama pull qwen3:8b`. O, en su lugar, una clave de API de Anthropic para usar Claude
  (`MTO_AI_PROVIDER=anthropic`). Sin ninguno la aplicación arranca igual y `POST /api/assistant`
  responde 503. Los tests no necesitan ninguno.
- Para ver trazas, métricas y logs (fase 6), nada más: en desarrollo Quarkus levanta Grafana en
  Docker (imagen `grafana/otel-lgtm`, ~2,9 GB la primera vez).
- Para provocar fallos del modelo a mano (fase 7), Python 3: `tools/fake_ollama.py` es un Ollama
  falso que falla o tarda cuando se le dice.
- Para la seguridad (fase 8), nada más: en desarrollo Quarkus levanta Keycloak en Docker (imagen
  `quay.io/keycloak/keycloak`, ~750 MB la primera vez). `tools/token.sh` le pide un token (`jq`).
- Nada más: Maven viene con el wrapper (`./mvnw`).

## Arrancar

```bash
MTO_DATA_DIR=/ruta/a/mto-configuration/data ./mvnw quarkus:dev
```

- Dev UI: <http://localhost:8090/q/dev-ui>
- Swagger UI: <http://localhost:8090/q/swagger-ui> (con *Authorize* y un token de `tools/token.sh`)
- Salud: <http://localhost:8090/q/health>
- Grafana (trazas, métricas y logs): el enlace está en la Dev UI; usuario `admin` / `admin`

`/api` y el servicio gRPC piden un token (fase 8, «Seguridad»). En desarrollo:

```bash
T=$(tools/token.sh alice)      # administradora; bob solo lee y pregunta al asistente
curl -s -H "Authorization: Bearer $T" localhost:8090/api/eps | jq length
```

Tests: `./mvnw verify`.

Una pasada a mano por todo, fase a fase, con los comandos y lo que debe salir:
[docs/probar.md](docs/probar.md).

## Los datos no van al repositorio

Los maestros son de ingeniería. El `.gitignore` excluye cualquier `.xlsx`, y la aplicación los lee
de la carpeta de `MTO_DATA_DIR`. Los tests usan unos maestros pequeños e inventados
(`src/test/java/.../imports/MasterFixtures.java`).

## Plan

Cada fase deja algo funcionando y con tests. La guía de cada una, paso a paso, está en `docs/`.

| Fase | Qué | Qué se aprende | Guía |
|---|---|---|---|
| 1 | Cargar los Excel en PostgreSQL y servirlos por REST | Dev Services, `@ConfigMapping`, Flyway, Panache reactivo, Mutiny (`Uni`), REST, validación, OpenAPI, `@QuarkusTest` | [fase-1.md](docs/fase-1.md) |
| 2 | Caché en Redis y avisos en directo de las importaciones | `@CacheResult`, invalidación con eventos CDI, `Multi` caliente, SSE | [fase-2.md](docs/fase-2.md) |
| 3 | Servicio gRPC (unario, streaming y bidireccional) y cliente | `.proto`, `@GrpcService`, stubs Mutiny, `Status`, interceptores, `@GrpcClient`, `grpcurl` | [fase-3.md](docs/fase-3.md) |
| 4 | Recargar cuando cambia un Excel; foto diaria de calidad; ver y pausar las tareas | `@Scheduled` (`every`, `cron`, `"off"`), `concurrentExecution`, `skipExecutionIf`, el bean `Scheduler`, sus eventos CDI | [fase-4.md](docs/fase-4.md) |
| 5 | Asistente para preguntar por los maestros en lenguaje natural | LangChain4j, `@RegisterAiService`, `@Tool`, memoria de conversación, `@HandleToolExecutionError`, Ollama en local, un `ChatModel` falso para los tests | [fase-5.md](docs/fase-5.md) |
| 6 | Ver por dentro lo anterior: trazas, métricas y logs en Grafana | OpenTelemetry y el puente de Micrometer, Dev Service de Grafana LGTM, `@WithSpan` y el `Tracer`, un `Sampler` propio, `MeterRegistry` (`Counter`, `Timer`, `Gauge`), los eventos CDI de LangChain4j, el contexto de Vert.x, exportadores en memoria para los tests | [fase-6.md](docs/fase-6.md) |
| 7 | Que el asistente aguante a un modelo que falla: una pregunta a la vez, reintentar lo pasajero, dejar de llamar a quien no contesta | SmallRye Fault Tolerance (`@Bulkhead`, `@Retry`, `@CircuitBreaker`; por qué no `@Timeout`), excepciones reintentables de LangChain4j, configuración por método, métricas `ft.*`, `CircuitBreakerMaintenance` en los tests | [fase-7.md](docs/fase-7.md) |
| 8 | Que no cualquiera pueda hacer cualquier cosa: leer con sesión, recargar y pausar solo los administradores, cada conversación del asistente de quien la empieza | OIDC con `quarkus-oidc` (*bearer token*), Dev Services de Keycloak, `@Authenticated` y `@RolesAllowed`, `deny-unannotated-endpoints`, `SecurityIdentity`, 401/403 en problem+json y en gRPC, `@TestSecurity` y `OidcWiremockTestResource` | [fase-8.md](docs/fase-8.md) |
| 9 | Preguntar a un equipo de agentes: uno reparte, varios consultan, otro redacta y Java comprueba la respuesta con los datos | `quarkus-langchain4j-agentic` (`@Agent`, `@SequenceAgent`, `@ConditionalAgent`, `@LoopAgent`, `AgenticScope`, `@ErrorHandler`), respuestas que son objetos, `@OutputGuardrails`, agentes sin modelo, no fiarse de un modelo | [fase-9.md](docs/fase-9.md) |

## Estructura

Por capas: cada una solo conoce la de debajo.

```
            HTTP y gRPC (los dos en el 8090)
             │
  api/            recursos REST: leen y validan parámetros, llaman a un servicio, devuelven DTO.
                  Aquí y en grpc/ se decide quién puede llamar (fase 8; los roles, en Roles)
  ├── dto/        el contrato JSON (records)
  ├── mapper/     entidad / modelo → DTO (formato: PK "17+858.5", tangente "1:9"…)
  └── error/      excepciones → application/problem+json (RFC 9457)
  grpc/           el servicio gRPC (la misma capa que api/): @GrpcService, ProtoMapper,
                  excepciones → Status, y un interceptor que escribe cada llamada en el log.
                  El contrato: src/main/proto; las clases generadas, en grpc.v1 (target/)
             │
  service/        lógica de negocio; abren la sesión reactiva (@WithSession)
  ├── model/      lo que devuelven (Page, ProfileDetail, EpQuality…)
  ├── cache/      caché en Redis: nombres, de qué maestro depende cada una y cuándo se vacían
  └── exception/  excepciones de negocio (ResourceNotFoundException)
             │
  repository/     consultas, un repositorio Panache por entidad
  ├── criteria/   filtros de búsqueda (ProfileSearch, LovSearch)
  ├── projection/ resultados de agregados (EpCount, LovFamilyCount)
  └── support/    QueryFilter: el WHERE con filtros opcionales y sus parámetros
             │
  entity/         las tablas (BaseEntity + 11 entidades con sus relaciones, sin lógica)

  imports/        la importación de los maestros
  ├── excel/      abrir un .xlsx en streaming y leer filas por nombre de columna
  ├── reader/     hojas → entidades (código puro, sin base de datos)
  ├── store/      sustituir un maestro en la base de datos, en una transacción
  ├── event/      el evento MastersImported y el canal en directo (ImportFeed) para el SSE
  └── MasterImportService   qué importar y cuándo; puente bloqueante → reactivo

  jobs/           tareas programadas (@Scheduled): el vigilante de los Excel, la foto diaria de
                  calidad, y JobMonitor / JobControl para verlas y pausarlas desde /api/jobs

  ai/             el asistente (fase 5): MasterAssistant (@RegisterAiService, con su tolerancia a
                  fallos de la fase 7), sus herramientas (ai/tools, @Tool sobre los servicios) y
                  AssistantService (conversaciones). ModelFailures convierte los fallos en
                  AssistantUnavailableException, AssistantBusyException o
                  AssistantPausedException, también los del equipo. Se usa desde api/
  ai/team/        el equipo de agentes (fase 9): TeamService, la entrada;
                  TeamGate, su tolerancia a fallos; TeamWorkflow, el flujo; Coordinator, que
                  reparte la pregunta en un Plan; los
                  especialistas: ProfileSpecialist (perfiles y ménsulas), SectioningSpecialist
                  (seccionadores y aisladores) y CatalogSpecialist (qué significa un código
                  y dónde se usa); y Writer, que une lo que encuentran. FactCheck comprueba, sin
                  modelo, que las cifras y los códigos de la respuesta están en los datos, y
                  Corrector la escribe otra vez si no. Interpreter completa las preguntas de
                  seguimiento con lo que recuerda Conversations. Se usa desde api/ (/api/team)

  observability/  trazas y métricas propias (fase 6): ImportSampler (qué spans no se guardan),
                  ImportMetrics y AssistantMetrics (escuchan eventos, no los llama nadie) e
                  ImportTelemetry (los nombres de los atributos de los spans)

  config/  configuración tipada (mto.*)      kp/    puntos kilométricos
```

`src/main/resources/db/migration/` tiene las migraciones Flyway, y `docs/maestros.md` las hojas y
columnas de los maestros. `tools/fake_ollama.py` es un Ollama falso para provocar fallos a mano
(fase 7), y `tools/token.sh` pide un token al Keycloak de desarrollo (fase 8).

### Relaciones

```
execution_package ─┬─< station ─┐
                   │            ├─< track_station >─ track      @ManyToMany ordenada (@OrderColumn)
                   └─< track ───┘
track ─< profile ─< cantilever                                  @ManyToOne / @OneToMany
profile ─< disconnector (su poste, opcional)
station ─< section_insulator ─< section_insulator_switch
```

Todas son `LAZY`, y en Hibernate Reactive una relación `LAZY` **no se carga sola al tocarla**:
leer `profile.track.name` sin haberla cargado falla con `LazyInitializationException`. Hay dos formas
de cargarlas, y el proyecto usa las dos:

- **`join fetch` en la consulta**, cuando se sabe de antemano qué hace falta: los listados
  (`ProfileRepository.search`, `TrackRepository.listByEp`, `SectionInsulatorRepository.search`…).
- **`Mutiny.fetch(...)`**, para cargar una colección de una entidad ya leída:
  `ProfileService.get` pide así las ménsulas y los seccionadores del perfil.

`ProfileMasterReader` enlaza los objetos al leer el Excel (cada hijo apunta al objeto de su padre) y
Hibernate escribe las claves foráneas al guardar. Un hijo cuyo padre no existe hace fallar la
importación con la fila y la clave. El poste de un seccionador se resuelve con `PoleResolver`
(PROFILE_ID, después KP_POSTE, después la vía), las mismas reglas que `mto-configuration`.

### Caché en Redis

Se cachean con `@CacheResult` los agregados que recorren tablas enteras y solo cambian al importar:

| Caché | Método | Clave | Se vacía al importar |
|---|---|---|---|
| `ep-overview` | `ExecutionPackageService.overview()` | (ninguna) | PROFILE |
| `quality` | `QualityService.perExecutionPackage()` | (ninguna) | LOV y PROFILE |
| `quality-by-ep` | `QualityService.ofExecutionPackage(ep)` | el paquete | LOV y PROFILE |
| `lov-families` | `LovService.families()` | (ninguna) | LOV |

- **Solo datos planos** (records sin entidades): Redis guarda JSON, y una entidad de Hibernate con
  relaciones `LAZY` no se puede convertir a JSON y volver.
- **Invalidación por eventos.** `MasterImportService` publica el evento CDI `MastersImported` y
  `CacheInvalidator` lo escucha (`@Observes`) y vacía solo las cachés de los maestros que se han
  cargado. Al arrancar se vacían todas: Redis sobrevive a un reinicio y la base de datos ha podido
  cambiar mientras tanto.
- **`prefix: mto-explorer:{cache-name}`** en `application.yml`. Sin `{cache-name}` todas las cachés
  comparten claves en Redis, y una lee los datos de otra.

### Importaciones en directo (SSE)

`GET /api/loads/events` deja la conexión abierta y manda un evento `import` por cada fichero
importado, venga de donde venga la importación (el arranque, `POST /api/loads` o el vigilante del
Scheduler). Una importación que no carga nada (los dos ficheros `UNCHANGED`) no avisa. Además manda
`connected` al conectar y un comentario `: ping` cada 25 s.

```bash
A="Authorization: Bearer $(tools/token.sh alice)"        # en las dos terminales
curl -N -H "$A" localhost:8090/api/loads/events         # en una
curl -X POST -H "$A" localhost:8090/api/loads           # en otra
```

### gRPC

`src/main/proto/infrastructure.proto` define el servicio `mto.explorer.v1.Infrastructure`, que
comparte el puerto 8090 con REST:

| rpc | Tipo | Equivale a |
|---|---|---|
| `GetExecutionPackage` | unaria | una fila de `GET /api/eps/overview` (de la caché) |
| `GetProfile` | unaria | `GET /api/profiles/{ep}/{track}/{order}` |
| `StreamProfiles` | streaming del servidor | `GET /api/profiles/stream` |
| `LookupProfiles` | bidireccional | un `GetProfile` por cada clave que manda el cliente; la que no existe responde `error` y el stream sigue |
| `WatchImports` | streaming del servidor, sin fin | `GET /api/loads/events` |

Los errores salen como `Status` (`GrpcExceptionMapper`): `NOT_FOUND`, `INVALID_ARGUMENT`,
`UNAUTHENTICATED` (sin token) o `INTERNAL` sin detalle.
Con el servicio de reflexión encendido, `grpcurl` lo descubre solo:

```bash
grpcurl -plaintext localhost:8090 list
grpcurl -plaintext -H "authorization: Bearer $(tools/token.sh bob)" \
  -d '{"ep":"EP11A","track":"TRACK 1","order":3}' localhost:8090 mto.explorer.v1.Infrastructure/GetProfile
```

### Tareas programadas

| Tarea (`identity`) | Cuándo | Qué hace |
|---|---|---|
| `master-watch` | cada `mto.jobs.watch-every` (30 s), la primera un minuto después de arrancar | `importIfChanged()`: recarga el Excel que ha cambiado. Método `void`, en un hilo de trabajo (la importación bloquea) |
| `quality-snapshot` | `mto.jobs.quality-cron` (las 6:00 de `mto.jobs.time-zone`, Madrid) | guarda la calidad de cada paquete en `quality_snapshot`, una fila por paquete y día. Devuelve `Uni<Void>`: corre en el event loop |

- Las dos con `concurrentExecution = SKIP`: si una ejecución sigue en marcha, la siguiente se salta.
- `"off"` apaga una tarea (en YAML, entre comillas). En `%test` están las dos apagadas y los tests
  las llaman a mano.
- `GET /api/jobs` las lista con su siguiente ejecución y cómo acabó la última (`JobMonitor` escucha
  los eventos `SuccessfulExecution`, `FailedExecution` y `SkippedExecution`). `POST
  /api/jobs/{id}/pause` y `/resume` las paran sin reiniciar.
- `GET /api/quality/{ep}/history?days=30` da la serie de fotos de un paquete, y `POST
  /api/quality/snapshots` saca la de hoy sin esperar.

### Asistente (LangChain4j + Ollama)

`POST /api/assistant` con `{"question": "…"}` contesta en lenguaje natural con los datos de los
maestros. Por defecto el modelo corre en Ollama, en `localhost:11434`: los datos no salen de la
máquina.

```bash
curl -s -X POST localhost:8090/api/assistant -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $(tools/token.sh bob)" \
  -d '{"question":"¿Cuántos seccionadores de EP11A unen dos vías?"}' | jq
```

- **`MasterAssistant`** es una interfaz `@RegisterAiService`: Quarkus la implementa. Lleva el mensaje
  de sistema (contestar en español y solo con lo que digan las herramientas) y la memoria por
  conversación (`@MemoryId`). Es `@ApplicationScoped`: con el `@RequestScoped` por defecto, la
  memoria se borraría en cada petición.
- **`ai/tools`**, una clase por tema. `PackageTools`, `ProfileTools` y `SectioningTools`: siete `@Tool` (paquetes, vías, calidad, ficha y búsqueda de perfiles,
  seccionadores y aisladores) que llaman a los servicios y devuelven records planos. Son bloqueantes:
  esperan a los servicios con `VertxContextSupport.subscribeAndAwait`, en el worker de la petición.
- En el mismo paquete, pero **no** para este asistente, están las del equipo de agentes (fase 9):
  `ProfileQueryTools` y `CantileverQueryTools` (contar por un campo, buscar por un valor, buscar por una
  medida), `SectioningQueryTools` (contar y listar, con el poste de cada seccionador) y `CatalogTools` (qué significa un código y dónde se usa). El campo es
  siempre un enum (`repository/criteria/ProfileField`…): el modelo elige una constante, nunca escribe
  HQL. Un paquete o una vía que no existe es un error, no un 0.
- Una herramienta que falla no rompe la petición: el «No existe …» vuelve al modelo, que se lo dice
  al usuario (`MasterAssistant.toolFailed`, `@HandleToolExecutionError`).
- Con Ollama apagado o el modelo sin descargar: **503** `/problems/assistant-unavailable`, con el
  `ollama pull` que falta. Ocupado o en pausa tras varios fallos: otros dos 503, en «Tolerancia a
  fallos».
- La conversación sigue con el `conversation` de la respuesta; `DELETE /api/assistant/{conversation}`
  la olvida. La memoria está en RAM: un reinicio la borra. Es de quien la empezó («Seguridad»).
- Modelo y dirección: `MTO_AI_MODEL` (por defecto `qwen3:8b`) y `OLLAMA_URL`. Tiene que ser un modelo
  que sepa usar herramientas.
- **Claude en vez de Ollama**: `MTO_AI_PROVIDER=anthropic` y `ANTHROPIC_API_KEY` (de
  console.anthropic.com; la suscripción de claude.ai no sirve). Modelo: `MTO_CLAUDE_MODEL` (por
  defecto `claude-haiku-5-5`). ⚠️ Lo que devuelven las herramientas sale de la máquina, y la aplicación
  lo avisa al arrancar. El proveedor es una propiedad de build: se cambia reiniciando.
  [fase-5.md](docs/fase-5.md), paso 8.

### Equipo de agentes

`POST /api/team` recibe lo mismo que `/api/assistant`, para poder hacer la misma pregunta a los dos. Aquí la
contesta un equipo: se reparte entre especialistas y se comprueba, sin modelo, que lo que dice la respuesta está
en los datos.

```bash
curl -s -X POST localhost:8090/api/team -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $(tools/token.sh bob)" \
  -d '{"question":"¿Cuántos seccionadores hay en EP6?"}' | jq
```

| Campo | Qué es |
|---|---|
| `answer` | La respuesta |
| `question` | Lo que se ha entendido. En una pregunta de seguimiento («¿y en EP7?»), la pregunta completa: si no es la que querías hacer, la respuesta tampoco |
| `warning` | Por qué no fiarse del todo: algo no está en los datos consultados, o una parte se ha quedado sin averiguar. `null` si todo cuadra |
| `consulted` | A quién se ha preguntado y qué, en orden |
| `conversation` | Para seguir preguntando; `DELETE /api/team/{conversation}` la olvida. Se recuerda solo la última pregunta |

- Los fallos del modelo son los mismos **503** que en el asistente. Uno es propio: **422**
  `/problems/question-not-understood`, si ni repitiéndolo sale un plan que valga. No falla nada: hay que escribir
  la pregunta de otra forma.
- Si un especialista no puede con su parte, lo de los demás se contesta igual y `warning` lo dice. Lo normal es que
  se atasque repitiendo la misma consulta: se corta a las 6 rondas (`Specialist.MAX_ROUNDS`).
- En CPU tarda de unos 20 segundos a varios minutos: son varias llamadas al modelo por pregunta.
- La respuesta se comprueba, pero no del todo: el verificador ve una cifra inventada, no una cifra buena en el
  sitio equivocado, ni lo que falta en una lista.

[fase-9.md](docs/fase-9.md) cuenta cómo está montado, lo que se midió con el modelo real (también frente al
asistente) y las trampas.

### Observabilidad (OpenTelemetry + Grafana)

La aplicación exporta **trazas, métricas y logs** por OTLP con un solo SDK de OpenTelemetry
(`quarkus-micrometer-opentelemetry`; las métricas se escriben con la API de Micrometer). En
`quarkus:dev` el Dev Service de **Grafana LGTM** levanta un contenedor con el colector, Tempo,
Prometheus, Loki y Grafana, y carga el panel **mto-explorer**
(`src/main/resources/META-INF/grafana/`). En los tests no arranca.

- **Lo automático**: un span por petición HTTP, sentencia SQL, operación de Redis, ejecución de tarea
  programada, pregunta al asistente, llamada al modelo (con los tokens) y herramienta. Métricas de
  HTTP por ruta, de la JVM, de las tareas y de LangChain4j.
- **Lo propio**:
  - La importación es un span (`@WithSpan`), con uno hijo por maestro (`import LOV`,
    `import PROFILE`), creado con el `Tracer`.
  - Cada hijo lleva atributos `mto.*` y el evento «Excel leído», que separa leer de escribir.
  - Métricas `mto.import.loads|duration|rows` por maestro, y `mto.assistant.tool.calls` por
    herramienta.
- **`ImportSampler`** no guarda las sentencias SQL de la importación de un maestro: con el maestro real
  eran ~31.000 spans en una traza. El resto se guarda.
- **Los logs** llevan `traceId=` en la consola y van a Loki con su traza: de una línea se salta a su
  traza en Tempo.
- **Privacidad**: las trazas del asistente no llevan la pregunta, la respuesta ni lo que entra y sale
  de las herramientas (`quarkus.langchain4j.tracing.include-*: false`).
- Fuera de desarrollo: `QUARKUS_OTEL_EXPORTER_OTLP_ENDPOINT` apunta a un colector, o
  `QUARKUS_OTEL_SDK_DISABLED=true` lo apaga.
- `quarkus.observability.lgtm.shared: false` esquiva
  [quarkusio/quarkus#57067](https://github.com/quarkusio/quarkus/issues/57067): con el contenedor
  compartido, la primera recarga en caliente lo para.

[fase-6.md](docs/fase-6.md) cuenta también lo que las trazas descubrieron al montarlas: la importación
del arranque no tenía contexto de Vert.x (`StartupImport`), y `master_load.duration_ms` no contaba la
escritura (`MasterStore.flush`).

### Tolerancia a fallos (SmallRye Fault Tolerance)

La única llamada a algo que no controla la aplicación es la del asistente al modelo, y es la que
lleva tolerancia a fallos: tres anotaciones de MicroProfile en `MasterAssistant.chat`. SmallRye las
anida siempre igual, `Retry(CircuitBreaker(Bulkhead(chat)))`.

| Qué | Anotación | Cuándo | Respuesta |
|---|---|---|---|
| Una pregunta a la vez | `@Bulkhead` (`mto.ai.max-concurrent`, `MTO_AI_MAX_CONCURRENT`, 1) | Llega una pregunta mientras el modelo contesta otra | **503** `/problems/assistant-busy` al momento, `Retry-After: 10` |
| Reintentar lo pasajero | `@Retry` (2 reintentos, 1 s ± 0,5 s, 5 min como mucho) | `RetriableException` de LangChain4j: 429, 5xx, timeout del proveedor | 200 si un reintento sale bien; si no, el 503 `assistant-unavailable` de siempre |
| Dejar de llamar a quien no contesta | `@CircuitBreaker` (3 fallos de 4; `mto.ai.circuit-open-seconds`, 30 s) | Varios fallos seguidos (Ollama apagado, saturado) | **503** `/problems/assistant-paused` al momento, sin llegar al modelo, `Retry-After: 30` |

El equipo de agentes (fase 9) lleva lo mismo repartido: el `@Bulkhead` y el `@CircuitBreaker` en `TeamGate.run`,
que cuentan preguntas, y el `@Retry` en cada agente, para no repetir lo que ya han hecho los demás. Son otro
bulkhead y otro circuito: una pregunta al asistente y otra al equipo sí pueden coincidir.

- **No se reintenta** lo que repetir no arregla (`NonRetriableException`: modelo sin descargar, clave
  mala), ni Ollama apagado (`ProcessingException`: para eso está el circuito). LangChain4j ya repite
  una vez dentro del modelo de Ollama, así que cada intento son hasta dos llamadas.
- **No abren el circuito**: un `NonRetriableException` (es un error de configuración, y su 503 dice
  qué hacer) ni un rechazo del bulkhead (estar ocupado no es estar caído).
- **Sin `@Timeout`**: en un método síncrono interrumpe el hilo, LangChain4j lo toma por un fallo y
  vuelve a llamar al modelo. El límite de una llamada es `quarkus.langchain4j.timeout` (3 min).
- Las excepciones de Fault Tolerance no salen de `AssistantService`: las traduce a
  `AssistantBusyException` y `AssistantPausedException`, y `api/error` les pone la cabecera
  `Retry-After` (en segundos).
- La configuración por método va en `quarkus.fault-tolerance."…MasterAssistant$$QuarkusImpl/chat"`:
  ⚠️ con la clase que genera Quarkus, no con la interfaz, que no aplica y no avisa. Las duraciones son
  un número y su `*-unit` (`delay: 30`, `delay-unit: seconds`).
- Métricas `ft.*` por Micrometer, como las de la fase 6; la fila **Tolerancia a fallos** del panel
  `mto-explorer` enseña el estado del circuito, los reintentos y los rechazos del bulkhead.
- Redis caído no necesita nada: la caché de Quarkus recalcula sin ella.

[fase-7.md](docs/fase-7.md) cuenta lo que se midió antes de escribirla y las trampas: el `@Timeout`
que tardaba 38,6 s en lugar de 8, la clave `$$QuarkusImpl` y los rechazos del bulkhead que abrían el
circuito.

### Seguridad (OIDC con Keycloak)

La aplicación no tiene login: recibe un token (`Authorization: Bearer …`), comprueba con
`quarkus-oidc` que es del servidor de identidad y que no ha caducado, y saca de él quién es y sus
roles.

| Quién | Puede | Anotación |
|---|---|---|
| Cualquiera con token | Leer: los `GET` de `/api` (también el SSE) y el servicio gRPC | `@Authenticated` en la clase |
| Rol `user` | Preguntar al asistente y olvidar **sus** conversaciones | `@RolesAllowed(Roles.USER)` en `AssistantResource` |
| Rol `admin` | Recargar los maestros, pausar y reanudar tareas, sacar la foto de calidad | `@RolesAllowed(Roles.ADMIN)` en cada método |
| Sin token | `/q/*`: salud, OpenAPI y Swagger UI (`/q/dev-ui` solo existe en desarrollo) | |

- **En desarrollo**, Dev Services levanta un Keycloak propio con dos usuarios: `alice` (`admin` y
  `user`) y `bob` (`user`), con la contraseña igual al nombre. `tools/token.sh alice` pide un token;
  dura 10 minutos.
- **En producción**, `MTO_OIDC_URL` es la dirección del realm
  (`https://sso.example.com/realms/mto`). Sin ella la aplicación no arranca. ⚠️ Vale cualquier token
  del realm, también el que se pidió para otra aplicación: si el realm es compartido, exige el tuyo
  con `QUARKUS_OIDC_TOKEN_AUDIENCE`.
- **Cerrado por defecto**: con `deny-unannotated-endpoints`, un endpoint REST sin anotar
  queda cerrado para todos (401 sin token, 403 con cualquiera). `SecurityApiTest` lee el OpenAPI y falla
  si hay uno sin anotar, o uno que cambia algo sin pedir un rol. ⚠️ gRPC no tiene ese ajuste: un `@GrpcService` nuevo sin `@Authenticated` queda
  abierto.
- **La seguridad va en `api/` y `grpc/`**, nunca en los servicios: la importación del arranque y las
  tareas los llaman sin usuario, y con `@RolesAllowed` en un servicio la aplicación no arranca.
- **Errores**: 401 `/problems/unauthenticated` (sin token, o con uno que no vale) y 403
  `/problems/forbidden` (sin el rol); en gRPC, `UNAUTHENTICATED` y `PERMISSION_DENIED`. El 401 no
  cuenta por qué no vale un token (el motivo va al log en DEBUG) y lleva `WWW-Authenticate: Bearer`.
- **Un token malo es un 401 en todas partes**, también en `/q/health`: Quarkus lo mira antes que la
  ruta. Quien consulte la salud no debe mandar ninguno.
- **La conversación es de quien la empieza**: el asistente guarda la memoria con usuario e id
  (`AssistantService.memoryId`). Con el id de otro se empieza una conversación nueva, sin un 403 que
  confirme que ese id existe.
- **El token se mira al conectar**: un SSE ya abierto sigue aunque el token caduque.

[fase-8.md](docs/fase-8.md) cuenta lo que se midió y las trampas.

### Dónde hay `Multi`

- `GET /api/profiles/stream`: los perfiles en streaming (NDJSON). `ProfileService.stream` pide
  páginas con `Multi.createBy().repeating()` hasta la primera vacía y emite sus perfiles uno a uno.
- `GET /api/eps/overview`: `ExecutionPackageService.overview` pasa la lista de paquetes a un `Multi`,
  lanza los recuentos de cada uno con `transformToUniAndConcatenate` (uno detrás de otro: una sesión
  reactiva no admite dos consultas a la vez) y lo junta de nuevo con `collect().asList()`.
- `GET /api/loads/events`: `ImportFeed` es un `Multi` **caliente** (`BroadcastProcessor`): emite
  aunque no haya nadie escuchando, y cada cliente recibe lo que pasa mientras está conectado.
  `LoadResource.events` lo junta con el evento `connected` y el latido con
  `Multi.createBy().merging()`. Los dos anteriores son **fríos**: cada cliente recibe todo desde el
  principio.
- gRPC: `StreamProfiles` y `WatchImports` devuelven esos mismos `Multi`, y `LookupProfiles` además
  **recibe** uno (las claves del cliente) y lo transforma con `transformToUniAndConcatenate`.

### Tests

| Nivel | Ejemplos | Qué necesita |
|---|---|---|
| Unitario | `KpTest`, `MasterWorkbookTest`, `*MasterReaderTest` | Nada: JUnit a secas |
| Servicio con mocks | `QualityServiceTest` | Mockito; sin Quarkus ni base de datos |
| Repositorio | `ProfileRepositoryTest` | `@QuarkusTest` + `@RunOnVertxContext` + `UniAsserter` |
| Importación | `MasterImportServiceTest`, `MissingDataDirTest` | `@QuarkusTest`, sin HTTP |
| Caché | `CacheBehaviourTest` (y `CacheNamesTest`, unitario) | `@QuarkusTest` + Redis; cambia la base de datos por debajo para saber si la respuesta sale de Redis |
| Multi caliente | `ImportFeedTest` | `AssertSubscriber` de Mutiny |
| API | `ExplorerApiTest`, `SectioningApiTest`, `ProblemDetailsTest`, `ProfileStreamTest` | `@QuarkusTest` + RestAssured |
| SSE | `ImportEventsSseTest` | `HttpClient` de Java leyendo el stream línea a línea |
| gRPC | `InfrastructureGrpcServiceTest` (y `ProtoMapperTest`, `GrpcExceptionMapperTest`, unitarios) | `@QuarkusTest` + `@GrpcClient`: el cliente de Mutiny llama al servidor por la red |
| Tareas | `MasterWatchJobTest`, `QualitySnapshotJobTest`, `QualityHistoryApiTest` (y `QualityHistoryServiceTest`, `DataDirMissingTest`, `JobMonitorTest`, unitarios) | `@QuarkusTest` con las tareas en `"off"`: el test llama al método `@Scheduled` cuando quiere |
| Scheduler encendido | `JobApiTest` | `@TestProfile` que programa las tareas con intervalos largos, para ver `nextRun`, pausar y reanudar |
| Herramientas del asistente | `MasterToolsTest` (y `MasterAssistantTest`, unitario) | `@QuarkusTest` llamando a cada `@Tool` directamente, sin modelo |
| Herramientas de contar, medir y catálogo | `QueryToolsTest` | Igual, y una vuelta por cada constante de los enums de campos (`@ParameterizedTest`): su HQL es texto y el compilador no lo comprueba |
| Asistente | `AssistantApiTest` (y `AssistantServiceTest`, unitario) | `ScriptedChatModel`: un `ChatModel` falso (`@Alternative @Priority(1)`) con un guion por test, que pide herramientas de verdad o simula que Ollama falla. Ningún test necesita Ollama ni una clave de Anthropic |
| Agentes | `SpecialistsTest` | Todos los especialistas pasan por lo mismo. `ScriptedChatModel` haciendo de modelo que se equivoca: argumentos que no valen, un obligatorio olvidado, una herramienta inventada |
| El equipo | `TeamServiceTest` | A quién llega la pregunta y qué parte ve cada uno, que trabajan de uno en uno, los encargos encadenados, qué recibe el redactor y cuándo no hace falta, qué pasa si el plan no vale, qué se corrige y qué se avisa, qué se salva si falla uno, las preguntas de seguimiento, que una conversación solo la ve su usuario, y dos preguntas a la vez sin mezclarse |
| El equipo por HTTP | `TeamApiTest` | Qué se ve de él, cada fallo con su código, el circuito, dos preguntas a la vez, y que la traza dice quién ha trabajado pero no de qué se ha hablado |
| La memoria del equipo | `ConversationsTest` | Que las conversaciones no se mezclan, qué se recuerda de cada una y sus topes |
| El verificador | `FactCheckTest` | Qué se da por comprobado (redondeos, miles, un PK escrito de otra forma) y qué no (una vía, un código parecido, una cifra) |
| Tolerancia a fallos | `AssistantFaultToleranceTest` | `ScriptedChatModel` con pasos que fallan (`fail`) o esperan a que el test los suelte (`answerWhenReleased`, para tener dos preguntas a la vez) + `CircuitBreakerMaintenance.resetAll()` en el `@BeforeEach` de cada test que pregunta: el circuito es uno para toda la aplicación. En `%test` los reintentos no esperan y el circuito se cierra en 1 s |
| Seguridad | `SecurityApiTest` | `@TestSecurity(user, roles)`: la identidad sin token ni Keycloak (en `%test`, OIDC está apagado). La llevan todas las clases que llaman a la API; esta prueba quién no puede, y vigila los endpoints que se añadan |
| Tokens de verdad | `RealTokensTest` | `@TestProfile` que enciende OIDC + `OidcWiremockTestResource`: un servidor OIDC falso que firma tokens. Un token inventado, el token por gRPC, y dos usuarios en la misma conversación |
| Asistente con Claude | `AssistantWithClaudeTest` | `@TestProfile` con `mto.ai.provider=anthropic` (es de build: reinicia Quarkus) + `ScriptedChatModel` |
| Sampler y métricas | `ImportSamplerTest`, `ImportMetricsTest` | Unitarios: un `SdkTracerProvider` con el sampler, y un `SimpleMeterRegistry` (los medidores del puente no se pueden leer: dan `NaN`) |
| Telemetría | `TelemetryTest` | `@QuarkusTest` + `InMemoryTelemetry`: exportadores en memoria como beans CDI (Quarkus los usa en lugar de OTLP); lee la forma de las trazas, la relación log–traza y las métricas exportadas |

## Imagen nativa

```bash
./mvnw package -Dnative -Dquarkus.native.container-build=true
```

Los `Dockerfile` de `src/main/docker` los generó code.quarkus.io.
