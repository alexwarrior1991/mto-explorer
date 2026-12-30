# CLAUDE.md

## Proyecto
`mto-explorer`: explorador de los maestros de infraestructura de MTO (`lov-master.xlsx` y
`profile-master.xlsx`) hecho con Quarkus **para aprender Quarkus**. No depende del ecosistema
MTO: no llama a `mto-configuration`, ni a RabbitMQ, ni al Keycloak de MTO; solo lee los Excel. El
Keycloak de la fase 8 es propio: lo levanta Dev Services en `quarkus:dev`.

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
- **Asistente** (README, «Asistente»; `docs/fase-5.md`): `ai/tools` es la misma capa que `api/`,
  sin lógica, con una clase por tema: cada `@Tool` llama a un servicio y devuelve records planos (nunca
  entidades), pocos (`ToolSupport.MAX_ROWS`), con una descripción que el modelo entienda y los opcionales en
  `@P(required = false)`. Las herramientas bloquean (`VertxContextSupport.subscribeAndAwait`), así que
  el asistente se llama desde un worker: el recurso devuelve un tipo normal, no un `Uni`.
  `MasterAssistant` es `@ApplicationScoped` (la memoria dura entre peticiones), su `@SystemMessage` no
  lleva llaves (es Qute) y `toolFailed` decide qué recibe el modelo cuando una herramienta falla. Los
  fallos del modelo se traducen en `AssistantService` (503, con el consejo de `AiProvider`). El
  proveedor es `mto.ai.provider` (de él sale `quarkus.langchain4j.chat-model.provider`, que es de
  build); uno nuevo es un valor más de `AiProvider`, con su propiedad de modelo y su consejo. Los tests
  no llaman a ningún modelo: `ScriptedChatModel`.
  Las siete de `MasterAssistant` (`PackageTools`, `ProfileTools`, `SectioningTools`) no cambian: una
  herramienta nueva va en otra clase. Lo que se puede contar o filtrar es un enum que implementa
  `QueryField`, con su HQL escrito en él; el texto del modelo entra solo como parámetro.
- **Agentes** (README, «Equipo de agentes»; `docs/fase-9.md`): `ai/team/`. Cada agente es una interfaz con `@Agent` y `@RegisterAiService`
  **sin memoria** (`NoChatMemoryProviderSupplier`: por defecto la comparten todos los agentes y todas las
  peticiones), con sus herramientas en `@ToolBox`. Un modelo se equivoca al llamarlas: cada agente lleva
  `@HandleToolExecutionError`, `@HandleToolArgumentError` y `toolHallucinationStrategy`, los tres de
  `ToolErrors` (sin los dos últimos, un valor fuera de un enum o una herramienta inventada tira la pregunta). Un
  parámetro obligatorio de una herramienta se comprueba con `ToolSupport.required`. Llevan `@Retry`; el
  `@Bulkhead` y el `@CircuitBreaker` van a la entrada del equipo. La clave de Fault Tolerance es
  `"…ProfileSpecialist$$QuarkusAgentImpl/investigate"`. Un agente solo compila si otro agente da valor a sus
  parámetros o lo inyecta un bean **que se use**; que lo inyecte un test lo esconde. Un especialista nuevo se
  añade a `SpecialistsTest.Who`. Las listas de un agente llevan total y tope, y fallan si el sitio no existe:
  por eso el de seccionamiento no usa `SectioningTools`. Un filtro que no encuentra nada tampoco da un 0: dice
  cuántos hay sin filtrar y qué valores tienen (`SearchScope.explainNone`), o el modelo contesta «no hay». Lo
  que tiene nombre se puede buscar por él (`NAME`, `PROFILE_ID`): sin eso, el modelo contestó que un seccionador
  no tenía poste. Lo que un modelo tendería a deducir se le dice: cuántas filas faltan, aunque sean 0
  (`notShown`), y con una frase, no con un null, lo que no está (`CatalogTools.NO_DESCRIPTION`,
  `DisconnectorRepository.NO_POLE`). Dónde se usa un código se cuenta en los perfiles (`LovFamily`), nunca con
  la columna `EPS` del catálogo.
  El **flujo** es `TeamWorkflow`: el `Coordinator` (sin herramientas) devuelve un `Plan`, una lista **ordenada**
  de encargos; un `@LoopAgent` hace uno por vuelta, y el `Writer` une lo encontrado, solo si hay más de un
  hallazgo (con uno, copiarlo tarda y puede estropear una cifra). Cada especialista recibe un `Briefing`: solo
  su encargo, y no la pregunta entera, o contesta por los demás. Si todo es para uno, la pregunta tal cual: al
  reescribirla se pierden matices («qué vanos» pasó a «cuántos»). Y un encargo encadenado (`usesPrevious`)
  recibe la pregunta y lo averiguado, y no la frase del plan, que se escribió antes de que se averiguara nada y
  lleva inventado lo que faltaba. Las condiciones de un `@ConditionalAgent` son **excluyentes**: con dos ciertas
  lanza los agentes en paralelo y en hilos ajenos a Quarkus. Un parámetro que nadie ha dejado en el
  `AgenticScope` es una excepción, no un null: lo que puede faltar se lee de él. `maxIterations` corta sin
  avisar: lo que da vueltas al bucle se limita antes (`Plan.MAX_TASKS`).
  Lo que un modelo devuelve como objeto lleva `@OutputGuardrails`, que pide otro sin citar la respuesta;
  `PlanGuardrail` comprueba además que los encargos nombran los mismos paquetes que la pregunta, y que qué
  significa algo se le pregunta al catálogo. Es una lista de cosas y no un campo por cosa, porque un modelo
  rellena los campos que sobran («no aplica»). Cada campo lleva `@JsonProperty(required = true)`, y no contestar
  tiene que decirse (`offTopic`): un `{}` o una lista vacía son la salida fácil, y el modelo la usa. Ollama hace
  escribir los campos por orden **alfabético**, no el del esquema, y un modelo decide cada uno con lo ya
  escrito: el nombre importa (`usesPrevious` va tras `task`). Un especialista nuevo: un valor en `Specialist`,
  su sitio y su condición en `TeamWorkflow.WhoeverItIsFor` y su línea en las instrucciones del `Coordinator`. Un
  cambio en las instrucciones se prueba con el modelo real: los tests no saben si reparte o redacta bien.
  La **entrada** es `TeamService` → `TeamGate` → `TeamWorkflow`, desde `api/TeamResource`. `TeamGate` lleva el
  `@Bulkhead` y el `@CircuitBreaker` (cuentan preguntas; el `@Retry`, en cada agente) y saca la excepción original
  de las que la envuelven: `skipOn` mira su clase. Lo que está en `skipOn` cuenta como un acierto. Los fallos los
  traduce `ModelFailures`, el mismo del asistente. Qué se salva si falla un agente lo decide
  `TeamWorkflow.recover` (`@ErrorHandler`), por el nombre del agente: el de un especialista es el de su `Specialist`.
  Un fallo del modelo no se salva nunca con un especialista: es un 503. Un especialista nuevo lleva
  `maxToolCallingRoundTrips = Specialist.MAX_ROUNDS`. La API no enseña `Finding.data`.
  El **verificador** es Java, no un modelo: `FactCheck` busca cada cifra, PK, vía y código de la respuesta en lo
  que devolvieron las herramientas (`Finding.data`; por eso un especialista devuelve `Result<String>`), nunca en
  los hallazgos, que los ha escrito un modelo. Mira que el dato esté, no que esté bien colocado, ni lo que
  falta. Si algo no está, `Corrector` la escribe otra vez, dos vueltas como mucho, y lo que siga mal, o lo que
  no cabe en el contexto del modelo (`Review.MAX_DATA`), sale en `TeamAnswer.warning`. Un JSON sin redactar va
  al `Writer`: el corrector lo copiaba otra vez. Un aviso falso también es un error: antes de endurecer una
  regla, se pasa por respuestas reales. En una plantilla Qute, un campo de un record no se puede llamar `raw` ni
  `safe`: existen en cualquier valor y lo tapan sin avisar.
  Las **preguntas de seguimiento** las completa el `Interpreter`, el único agente que ve la conversación; los
  demás reciben una pregunta completa y no saben que la hay. Lo que escribe solo se usa si la pregunta no se
  entendía sola (`dependsOnPrevious`), y `InterpretationGuardrail` pide otra si añade un número que nadie ha
  dicho, si sigue a medias, si se deja el paquete o si cambia «cuáles» por «cuántos». La pregunta completa sale
  en `TeamAnswer.question`: hay que enseñársela al usuario. La memoria es `Conversations` y guarda solo la
  última pregunta, completa: con varias, el modelo se agarraba a la primera. Está en memoria y con tope; no es
  la de LangChain4j, y su clave es `AssistantService.memoryId(usuario, id)`. Un «gracias» no pasa por él
  (`TeamWorkflow.IfItFollowsAnother.COURTESY`): repetía la pregunta anterior. Un cambio en el intérprete se mide
  con el modelo real y con preguntas que no se hayan usado para ajustarlo.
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
- **Tolerancia a fallos** (README, «Tolerancia a fallos»; `docs/fase-7.md`): solo en la llamada al
  modelo, `MasterAssistant.chat`, con anotaciones de MicroProfile (`@Bulkhead`, `@Retry`,
  `@CircuitBreaker`). Se reintenta solo `RetriableException` y se corta con `NonRetriableException`;
  el circuito no cuenta `NonRetriableException` ni `BulkheadException` (`skipOn`). **Sin `@Timeout`**
  (en un método síncrono no corta y duplica la llamada): el límite es `quarkus.langchain4j.timeout`.
  Las excepciones de Fault Tolerance se traducen en `AssistantService` (`AssistantBusyException`,
  `AssistantPausedException`) y salen como 503 con `Retry-After`. La configuración por método usa la
  clase generada, `"…ai.MasterAssistant$$QuarkusImpl/chat"` (con la interfaz no aplica y no avisa), y
  las duraciones son un número con su `*-unit`. Las anotaciones de SmallRye (`@CircuitBreakerName`…)
  no llegan a esa clase: quarkus-langchain4j solo copia las de `org.eclipse.microprofile.faulttolerance`.
  El circuito es uno para toda la aplicación, y los tests sin `@TestProfile` comparten aplicación: cada
  clase de test que pregunta al asistente llama a `CircuitBreakerMaintenance.resetAll()` en su
  `@BeforeEach`. Sin `@Fallback`: el 503 que dice qué
  pasa es la respuesta honrada.
- **Seguridad** (README, «Seguridad»; `docs/fase-8.md`): OIDC en modo *bearer token*. Las anotaciones van
  solo en `api/` y `grpc/`, nunca en un servicio (el arranque y las tareas lo llaman sin usuario, y la
  aplicación no arranca). Un recurso nuevo lleva `@Authenticated` en la clase, y cada método que cambia
  algo, `@RolesAllowed(Roles.…)`; lo vigila `SecurityApiTest`. Un `@GrpcService` nuevo lleva
  `@Authenticated`: `deny-unannotated-endpoints` no le afecta. Los roles son las constantes de `Roles`.
  El usuario se saca de `SecurityIdentity` en el recurso y se pasa al servicio como parámetro; la
  memoria del asistente, y la del equipo, va siempre con `AssistantService.memoryId(usuario, id)`. Un 401 lleva
  `WWW-Authenticate` y no dice por qué no vale el token. Los tests no arrancan Keycloak: cada clase que
  llama a la API o a gRPC lleva `@TestSecurity`, y los tokens de verdad solo en `RealTokensTest`.

## Comandos
- `MTO_DATA_DIR=/ruta/a/mto-configuration/data ./mvnw quarkus:dev`
- `./mvnw verify` (necesita Docker: Dev Services levanta PostgreSQL y Redis)
- Token para la API en `quarkus:dev` (fase 8): `T=$(tools/token.sh alice)` (admin) o `bob` (solo lee y
  pregunta), y `curl -H "Authorization: Bearer $T" …`
- Grafana (fase 6): en `quarkus:dev`, enlace en la Dev UI (`admin`/`admin`)
- Fallos del modelo a mano (fase 7): `python3 tools/fake_ollama.py 11434 /tmp/modo.txt` con Ollama parado
- Para el asistente: `ollama pull qwen3:8b` (o `MTO_AI_MODEL=<otro>`); Ollama en `localhost:11434`.
  Con Claude: `MTO_AI_PROVIDER=anthropic ANTHROPIC_API_KEY=… ./mvnw quarkus:dev`
