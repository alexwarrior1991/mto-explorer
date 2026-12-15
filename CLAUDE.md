# CLAUDE.md

## Proyecto
`mto-explorer`: explorador de los maestros de infraestructura de MTO (`lov-master.xlsx` y
`profile-master.xlsx`) hecho con Quarkus **para aprender Quarkus**. No depende del ecosistema
MTO: no llama a `mto-configuration`, ni a RabbitMQ, ni a Keycloak; solo lee los Excel.

## Modo de trabajo: el código lo escribe Alejandro
- Claude **explica, da pistas, revisa y propone**. No escribe código de `src/main` salvo que
  se le pida expresamente para algo concreto.
- Al revisar: primero lo que está mal o es frágil, después lo mejorable. Explicar el porqué y
  enlazar la guía de Quarkus correspondiente.
- La guía de cada fase está en `docs/`. Ir paso a paso; no adelantar fases.

## Reglas
- **Ningún Excel al repo** (`.gitignore` los excluye). Se leen de `MTO_DATA_DIR`. Los tests usan
  `MasterFixtures` (maestros inventados).
- Persistencia **reactiva**: Hibernate Reactive + Panache. Flyway migra por JDBC al arrancar.
- LangChain4j con **Ollama en local por defecto** (fase 5): los datos de ingeniería no salen de la
  máquina. Claude (Anthropic) es opcional y solo si se elige (`MTO_AI_PROVIDER=anthropic`): el valor
  por defecto sigue siendo `ollama`, la clave nunca va al repo y la aplicación avisa al arrancar. Ningún
  otro proveedor en la nube, ni Dev Services de Ollama (descarga el modelo sin avisar).
- Columnas de los maestros: `docs/maestros.md`.
- **Capas** (README, «Estructura»): los recursos de `api/` no tienen lógica ni tocan repositorios;
  los servicios no devuelven DTO ni saben de HTTP (lanzan excepciones de negocio, que `api/error`
  convierte en problem+json); los repositorios no abren sesión. La importación lee en `imports/reader`
  (sin base de datos) y escribe en `imports/store` (una transacción por maestro).
- **Relaciones LAZY** (README, «Relaciones»): en Hibernate Reactive no se cargan solas. Lo que lee un
  DTO se trae con `join fetch` en la consulta del repositorio, o con `Mutiny.fetch` en el servicio.
- **gRPC** (README, «gRPC»; `docs/fase-3.md`): `grpc/` es la misma capa que `api/`, sin lógica. Los
  errores pasan a `Status` en `GrpcExceptionMapper`; los obligatorios se validan dentro de un
  `deferred` (en proto3 lo que no se manda llega como `""`). Un campo que puede ser null es `optional`
  y se pone con `ifPresent`. Un número de campo publicado no se cambia ni se reutiliza.
- **Caché** (README, «Caché en Redis»): `@CacheResult` solo en métodos de servicio que devuelven datos
  planos (records sin entidades). Cada caché nueva va en `CacheNames`, con los maestros de los que
  depende; se vacía por el evento `MastersImported`, nunca a mano desde el importador.
- **Tareas programadas** (README, «Tareas programadas»; `docs/fase-4.md`): `jobs/` es la misma capa
  que `api/`, sin lógica: el método `@Scheduled` llama a un servicio. Cada tarea lleva `identity`,
  `concurrentExecution = SKIP` y sus tiempos en `mto.jobs.*` (`"{…}"`), y en `%test` va en `"off"`
  (el test la llama a mano). Una tarea que bloquea es `void`; una reactiva devuelve `Uni<Void>` y no
  bloquea. `MastersImported` solo sale si algo se cargó.
- **Asistente** (README, «Asistente»; `docs/fase-5.md`): `ai/MasterTools` es la misma capa que `api/`,
  sin lógica: cada `@Tool` llama a un servicio y devuelve records planos (nunca entidades), pocos
  (`MAX_PROFILES`), con una descripción que el modelo entienda y los opcionales en
  `@P(required = false)`. Las herramientas bloquean (`VertxContextSupport.subscribeAndAwait`), así que
  el asistente se llama desde un worker: el recurso devuelve un tipo normal, no un `Uni`.
  `MasterAssistant` es `@ApplicationScoped` (la memoria dura entre peticiones), su `@SystemMessage` no
  lleva llaves (es Qute) y `toolFailed` decide qué recibe el modelo cuando una herramienta falla. Los
  fallos del modelo se traducen en `AssistantService` (503, con el consejo de `AiProvider`). El
  proveedor es `mto.ai.provider` (de él sale `quarkus.langchain4j.chat-model.provider`, que es de
  build); uno nuevo es un valor más de `AiProvider`, con su propiedad de modelo y su consejo. Los tests
  no llaman a ningún modelo: `ScriptedChatModel`.
- **Observabilidad** (README, «Observabilidad»; `docs/fase-6.md`): OpenTelemetry con el puente de
  Micrometer (`quarkus-micrometer-opentelemetry`): trazas, métricas y logs salen por OTLP, no hay
  `/q/metrics`. `observability/` escucha eventos (`MastersImported`, `ToolExecutedEvent`); nadie la
  llama, y el importador o las herramientas no miden nada. Las métricas propias se llaman `mto.*` y
  solo llevan etiquetas de pocos valores (`master`, `tool`); lo que tiene muchos valores va en un
  atributo de span. Los atributos propios son las `AttributeKey` de `ImportTelemetry`. Un span hecho a
  mano se cierra en un `finally`. `ImportSampler` no guarda los spans de cliente (SQL, Redis) hijos
  directos de un maestro; quitar `vertx-sql-client` los quitaría todos. Lo bloqueante que entra en
  código reactivo desde `main` (un `@Observes StartupEvent`) va en `VertxContextSupport.executeBlocking`:
  sin contexto de Vert.x, la traza se rompe. Las `quarkus.langchain4j.tracing.include-*` siguen en
  `false` (los datos de los maestros no van en las trazas). `observability.lgtm.shared: false` hasta que
  se arregle quarkusio/quarkus#57067. Los tests leen lo exportado de `InMemoryTelemetry`, nunca de
  Grafana; los medidores del puente no se pueden leer (`NaN`), así que la lógica de una métrica se
  prueba con `SimpleMeterRegistry`.

## Comandos
- `MTO_DATA_DIR=/ruta/a/mto-configuration/data ./mvnw quarkus:dev`
- `./mvnw verify` (necesita Docker: Dev Services levanta PostgreSQL y Redis)
- Grafana (fase 6): en `quarkus:dev`, enlace en la Dev UI (`admin`/`admin`)
- Para el asistente: `ollama pull qwen3:8b` (o `MTO_AI_MODEL=<otro>`); Ollama en `localhost:11434`.
  Con Claude: `MTO_AI_PROVIDER=anthropic ANTHROPIC_API_KEY=… ./mvnw quarkus:dev`
