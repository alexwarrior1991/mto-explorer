# Fase 5: asistente en lenguaje natural (LangChain4j + Ollama)

**Objetivo:** preguntar por los maestros en lenguaje normal («¿cuántos seccionadores de EP11A unen
dos vías?», «¿qué queda por revisar en EP6?») y que conteste con los datos de la base de datos, no con
lo que se invente. Por defecto el modelo corre en **Ollama, en tu máquina**: los datos de ingeniería
no salen de ella. Si no puedes instalar Ollama, puede contestar **Claude** (paso 8), a cambio de que
los resultados de las herramientas salgan de tu máquina.

**Qué aprendes:**
- `@RegisterAiService`: una interfaz que Quarkus implementa al compilar.
- `@SystemMessage`, `@UserMessage` y `@MemoryId`, y la memoria de conversación.
- `@Tool` y `@P`: funciones que el modelo decide llamar.
- `@HandleToolExecutionError`: qué recibe el modelo cuando una herramienta falla.
- La configuración de Ollama, y cambiar de proveedor (Ollama o Claude) con una variable de entorno.
- Cómo esperar a servicios reactivos desde código bloqueante.
- Cómo probar todo esto sin modelo, con un `ChatModel` falso como alternativa CDI.

Esta guía explica el porqué de cada pieza y las trampas que salieron al montarla.

📖 <https://docs.quarkiverse.io/quarkus-langchain4j/dev/> (la extensión) ·
<https://docs.langchain4j.dev/> (la librería)

---

## Cómo funciona

```
POST /api/assistant {"question": "¿Qué queda por revisar en EP11A?"}
  │
  AssistantResource (worker) → AssistantService → MasterAssistant.chat(conversation, question)
  │
  ├─► Ollama:  mensaje de sistema + memoria + pregunta + la lista de herramientas
  │◄─  "llama a quality con {"ep": "EP11A"}"          (el modelo no contesta: pide un dato)
  ├─  MasterTools.quality("EP11A") → QualityService → PostgreSQL / Redis
  ├─► Ollama:  todo lo anterior + el resultado de la herramienta, en JSON
  │◄─  "En EP11A quedan … perfiles y … ménsulas por revisar"   (ahora sí, texto)
  │
  {"conversation": "…", "answer": "En EP11A quedan…"}
```

- **El modelo nunca ve la base de datos.** Ve el nombre y la descripción de cada herramienta, y
  decide si llamar a una y con qué argumentos. LangChain4j la ejecuta (código Java normal, el tuyo)
  y le devuelve el resultado. Puede encadenar varias antes de contestar: primero `tracks` para saber
  cómo se llama la vía y después `profiles`.
- **Cada vuelta es otra llamada al modelo.** Una pregunta que usa dos herramientas son tres llamadas
  a Ollama. En un portátil sin GPU eso son decenas de segundos.
- El modelo puede equivocarse al elegir herramienta o al leer el resultado. Por eso las herramientas
  devuelven poco y claro, y el mensaje de sistema le prohíbe inventar.

---

## Paso 0. Ollama en tu máquina

1. Instálalo desde <https://ollama.com/download>. En Windows es un instalador: deja Ollama en la
   bandeja del sistema, escuchando en `http://localhost:11434`. En Linux:
   `curl -fsSL https://ollama.com/install.sh | sh`.
2. Descarga un modelo **que sepa usar herramientas** (*tools*). Solo la primera vez:
   ```bash
   ollama pull qwen3:8b      # ~5 GB de disco, ~6 GB de RAM
   ollama pull qwen3:4b      # ~2.5 GB, para una máquina justa
   ollama list
   ```
3. Comprueba que responde:
   ```bash
   curl -s localhost:11434/api/tags | jq '.models[].name'
   ollama run qwen3:8b "di hola"          # Ctrl+D para salir
   ```

¿Qué modelo usar? Uno pequeño que siga instrucciones y llame a herramientas en español. `qwen3:8b`
es el que viene configurado. Si va lento, prueba `qwen3:4b` o `llama3.2` (3B). Uno sin herramientas
(`gemma`, `phi`…) hace que Ollama responda `does not support tools`, y la API da 503.

> **¿Y Dev Services?** La extensión puede arrancar Ollama en Docker y descargar el modelo sola si no
> encuentra uno en `localhost:11434`. Está apagado a propósito: descarga varios GB sin avisar, y en
> Docker sin GPU va aún más lento que Ollama instalado.

## Paso 1. Configuración — `application.yml`

```yaml
quarkus:
  langchain4j:
    timeout: 3m
    chat-memory:
      memory-window:
        max-messages: 30
    devservices:
      enabled: false
    ollama:
      devservices:
        enabled: false
      base-url: ${OLLAMA_URL:http://localhost:11434}
      chat-model:
        model-id: ${MTO_AI_MODEL:qwen3:8b}
        temperature: 0
        model-options:
          num-ctx: 16384
          think: false
        log-requests: false
        log-responses: false
```

- **`model-id`** lleva un valor por defecto con dos puntos: `${MTO_AI_MODEL:qwen3:8b}`. SmallRye
  Config toma como valor por defecto todo lo que va detrás del *primer* `:`, así que el resultado es
  `qwen3:8b`. Para cambiarlo sin tocar el fichero: `MTO_AI_MODEL=qwen3:4b`.
- **`temperature: 0`**: la respuesta más probable, siempre la misma. Para consultar datos no
  interesa la creatividad.
- **`num-ctx`**: el contexto del modelo en tokens. Ollama usa 4096 si no se le dice nada, y eso se
  llena con el mensaje de sistema, la descripción de las 7 herramientas y un par de resultados. Al
  llenarse, Ollama recorta por el principio **sin avisar**, y el modelo pierde las instrucciones. A
  más contexto, más RAM.
- **`think: false`**: qwen3 «piensa en voz alta» antes de contestar. Para estas consultas solo lo
  hace más lento.
- **`max-messages: 30`**: la memoria de cada conversación. ⚠️ **Las llamadas a herramientas y sus
  resultados también son mensajes.** Con la ventana por defecto (10), una pregunta que encadena tres
  herramientas ya ocupa 7, y en la siguiente pregunta el asistente ha olvidado de qué se hablaba.
- **`timeout: 3m`**: lo que puede tardar *una* llamada a Ollama. La primera de la mañana es la más
  lenta, porque Ollama carga el modelo en memoria.
- **`log-requests` / `log-responses`**: ponlos a `true` para ver en el log exactamente qué se manda
  (con las herramientas en JSON Schema) y qué contesta (con los `tool_calls`). Es la mejor forma de
  entender qué hace el modelo.

📖 <https://docs.quarkiverse.io/quarkus-langchain4j/dev/ollama.html>

## Paso 2. Las herramientas — `ai/MasterTools.java`

> Desde la fase 9, `MasterTools` está repartida en tres clases del paquete `ai/tools` (`PackageTools`,
> `ProfileTools` y `SectioningTools`), con las mismas siete herramientas.

Un bean normal (`@ApplicationScoped`) con un método `@Tool` por consulta:

| Herramienta | Llama a | Devuelve |
|---|---|---|
| `executionPackages()` | `ExecutionPackageService.overview()` (de la caché) | `List<EpOverview>` |
| `tracks(ep)` | `ExecutionPackageService.tracks` | `List<TrackFacts>`: nombre y estaciones |
| `quality(ep)` | `QualityService.ofExecutionPackage` (de la caché) | `EpQuality` |
| `profile(ep, track, order)` | `ProfileService.get` | `ProfileFacts`: con ménsulas y seccionadores |
| `profiles(ep, track?, kpFrom?, kpTo?, toReview?)` | `ProfileService.search` | `ProfileList`: el total y los 30 primeros |
| `disconnectors(ep, station?, track?)` | `SectioningService.disconnectors` | `List<DisconnectorFacts>` |
| `sectionInsulators(ep, station?)` | `SectioningService.sectionInsulators` | `List<InsulatorFacts>` |

```java
@Tool("Los seccionadores de un paquete, opcionalmente de una estación o de una vía. connectedTrack es la otra vía en los que unen dos vías")
public List<DisconnectorFacts> disconnectors(
        @P("código del paquete") String ep,
        @P(value = "nombre de la estación; SIN ESTACION para los que no tienen", required = false) String station,
        @P(value = "nombre exacto de la vía", required = false) String track) { … }
```

- **La descripción es la documentación para el modelo**, y lo único que sabe de la herramienta. Con
  ella decide cuándo llamarla. Escríbela como para alguien que no conoce el proyecto, y di qué
  significan los campos raros (`connectedTrack`).
- **`@P(required = false)`** marca un parámetro opcional en el JSON Schema que recibe el modelo. Sin
  eso todos son obligatorios, y el modelo se inventa una estación para poder llamar.
- **Records planos, nunca entidades.** El resultado se convierte a JSON. Una entidad con relaciones
  `LAZY` sin cargar falla al convertirse, y llevaría campos que el modelo no necesita y que gastan
  contexto. Los records (`TrackFacts`, `ProfileFacts`…) son como los DTO de la
  API, pero pensados para el modelo: PK ya formateado (`"12+054.5"`), nombres en vez de ids, y solo
  lo útil para contestar.
- **Pocos datos.** `profiles` devuelve el total y como mucho 30 (`MAX_PROFILES`): una vía tiene
  cientos de perfiles, y 200 filas en JSON llenan el contexto. Con el total, el modelo puede decir
  «hay 201, estos son los 30 primeros».
- **Tolerante con lo que escribe el modelo.** Un modelo pequeño manda `"ep11a"`, `" EP11A"` o `""`
  para un filtro que no quiere usar. `code()` pone el código en mayúsculas y `blankToNull()` trata
  `""` como «sin filtro». Los nombres de vía y estación no se tocan, porque tienen que ser exactos:
  para eso está la herramienta `tracks`.
- **Sin lógica**, como `api/` y `grpc/`: llama al servicio y convierte el resultado. Es la tercera
  puerta a los mismos servicios.

### Hilos: herramientas bloqueantes sobre servicios reactivos

Las herramientas se ejecutan **en el hilo que llamó al asistente**. Ese hilo es un worker (paso 5),
así que pueden bloquear. Pero los servicios devuelven `Uni`, y Hibernate Reactive necesita un
contexto de Vert.x. La solución es la misma que en la importación (fase 1):

```java
private static <T> T await(Supplier<Uni<T>> work) {
    return VertxContextSupport.subscribeAndAwait(work);     // (con el try/catch de Throwable)
}
```

`subscribeAndAwait` se suscribe al `Uni` en un contexto de Vert.x nuevo (ahí `@WithSession` puede
abrir su sesión) y bloquea el worker hasta tener el resultado.

- ⚠️ Un `.await().indefinitely()` a secas no sirve: el `Uni` se ejecuta sin contexto de Vert.x, y
  `@WithSession` falla con `IllegalStateException: No current Vertx context found` (probado).
- ⚠️ Nunca desde el event loop: bloquearlo para toda la aplicación. La extensión lo comprueba: una
  herramienta bloqueante que le toca ejecutarse en el event loop falla con «Cannot execute blocking
  tools on event loop thread».
- Una herramienta también puede devolver `Uni` (tampoco en el event loop), y entonces la que espera
  es la extensión. Con `await` explícito se ve en el código dónde se bloquea.

> **Trampa del compilador.** El método auxiliar `trackName(Track)` se llamaba `name(Track)` y no
> compilaba. Dentro de un record anidado, `name(...)` encuentra primero el método `name()` del propio
> record (que no lleva parámetros), y Java no sigue buscando en la clase de fuera.

📖 <https://docs.quarkiverse.io/quarkus-langchain4j/dev/function-calling.html> ·
<https://quarkus.io/guides/vertx-reference#use-the-vert-x-context-support>

## Paso 3. El asistente — `ai/MasterAssistant.java`

```java
@RegisterAiService(tools = MasterTools.class)
@ApplicationScoped
public interface MasterAssistant {

    @SystemMessage("""
            Eres el asistente de mto-explorer … Contesta siempre en español, breve y concreto.
            Reglas:
            - Los datos salen SOLO de las herramientas. No inventes …
            """)
    String chat(@MemoryId String conversation, @UserMessage String question);

    @HandleToolExecutionError
    static String toolFailed(Throwable error) { … }
}
```

- **Una interfaz sin implementación.** Quarkus genera la clase al compilar. Cada llamada a `chat`
  junta el mensaje de sistema, la memoria de esa conversación y la pregunta, llama al modelo y ejecuta
  las herramientas que pida, hasta que conteste con texto.
- **`tools = MasterTools.class`**: las herramientas que puede usar *este* asistente. Otro asistente
  podría tener otras.
- **`@ApplicationScoped`.** ⚠️ Un `@RegisterAiService` es **`@RequestScoped`** si no se dice nada, y
  al acabar la petición HTTP se borra la memoria de las conversaciones que ha usado. Aquí una
  conversación dura varias peticiones, así que el bean vive toda la aplicación.
- **`@MemoryId`**: el id de la conversación. Cada id tiene su ventana de mensajes (paso 1). Sin
  `@MemoryId` hay una sola memoria para todos.
- **`@SystemMessage` es una plantilla Qute**, igual que `@UserMessage`. ⚠️ Una llave `{` en el texto
  abre una expresión: «escribe el PK como {km}+{m}» no compila. Por eso el ejemplo es `12+345`, sin
  llaves.
- **El mensaje de sistema es lo que más cambia la calidad.** Las reglas que lleva salieron de lo que
  hacen mal los modelos pequeños: inventar cifras, llamar «TRACK 1» a una vía que se llama «TRACK 1
  RISHPON-HERZLIYA» (EP6), o contestar en inglés porque los datos están en inglés.

### Cuando una herramienta falla — `@HandleToolExecutionError`

Si una herramienta lanza una excepción, la petición **no** falla: el texto que diga el manejador vuelve
al modelo como resultado, y el modelo se lo cuenta al usuario («No existe el perfil EP1 / TRACK 9 / 1»).

Sin manejador propio, Quarkus manda al modelo el mensaje de cualquier excepción y la escribe en el log
como `ERROR [Tool Error]`, también un simple «no existe». El nuestro distingue:

- **`ResourceNotFoundException` e `InvalidKpException`**: no son fallos, son la respuesta. Su
  mensaje va al modelo y no se escribe nada en el log.
- **Cualquier otra**: es un fallo de verdad. Va al log con su traza, y el modelo recibe un texto
  genérico. El mensaje de una excepción inesperada puede llevar SQL o nombres internos que el modelo
  repetiría al usuario.

`@HandleToolExecutionError` solo vale en un método **estático** de la interfaz del asistente, que
recibe el `Throwable` (y opcionalmente un `ToolErrorContext`) y devuelve el texto. Hay otro para
cuando el modelo manda argumentos que no encajan con los parámetros: `@HandleToolArgumentError`.

📖 <https://docs.quarkiverse.io/quarkus-langchain4j/dev/ai-services.html> ·
<https://docs.quarkiverse.io/quarkus-langchain4j/dev/messages-and-memory.html>

## Paso 4. Alrededor del asistente — `AssistantService` y el 503

`MasterAssistant` es una interfaz generada: no se le puede añadir código. `AssistantService` lo
envuelve:

- **Abre la conversación** si la petición no trae una (un UUID).
- **Olvida** una conversación con `ChatMemoryRemover.remove(assistant, id)`.
- **Traduce los fallos del modelo** a `AssistantUnavailableException`, una excepción de negocio que
  `ProblemMappers` convierte en **503** (`/problems/assistant-unavailable`). Así el servicio no sabe de
  HTTP y la API no sabe de LangChain4j.

Qué excepción sale en cada caso no se adivinó: se provocó, con Ollama apagado y con un Ollama falso
(un servidor HTTP de diez líneas en Python) que devolvía errores o tardaba demasiado.

| Situación | Lo que llega | Mensaje (la causa más profunda) |
|---|---|---|
| Ollama apagado | `jakarta.ws.rs.ProcessingException` | `Connection refused` |
| Modelo sin descargar (Ollama da 404) | `ModelNotFoundException` | `model "qwen3:8b" not found, try pulling it first` |
| Modelo sin herramientas (400) | `InvalidRequestException` | `… does not support tools` |
| Tarda más que `timeout` | `ProcessingException` | `The timeout period of …ms has been exceeded while executing POST /api/chat …` |
| Claude con una clave mala (401) | `AuthenticationException` | `{"type": "error", "error": {"type": "authentication_error", "message": "invalid x-api-key"}}` |

Las de LangChain4j (`ModelNotFoundException`, `InvalidRequestException`, `AuthenticationException`)
heredan de `dev.langchain4j.exception.LangChain4jException`. Por eso el `catch` es
`LangChain4jException | ProcessingException`. El `detail` del 503 dice qué hacer, según el proveedor
(`AiProvider.hint`):

- Ollama: `… (ollama, modelo qwen3:8b): Connection refused. Comprueba que Ollama está arrancado y
  que el modelo está descargado: ollama pull qwen3:8b`.
- Claude: `… (anthropic, modelo claude-haiku-5-5): … invalid x-api-key …. Comprueba la clave
  (ANTHROPIC_API_KEY), que el modelo claude-haiku-5-5 existe y que hay salida a api.anthropic.com`.

⚠️ No es un 500: la aplicación está bien y la pregunta también. Es una dependencia que no está, y
eso es un 503.

## Paso 5. La API — `api/AssistantResource.java`

```
POST   /api/assistant                  {"question": "…", "conversation": "…"}  → {"conversation", "answer"}
DELETE /api/assistant/{conversation}   olvida la conversación (204)
```

- **Devuelve `AnswerDto`, no `Uni<AnswerDto>`.** Con una firma no reactiva, Quarkus REST ejecuta el
  método en un **worker**, que puede bloquear. Es lo que necesita: el asistente espera a Ollama
  (segundos) y sus herramientas esperan a la base de datos (paso 2). Con un `Uni` iría al event loop,
  y la extensión se negaría a ejecutar las herramientas.
- **`QuestionDto`** valida con Bean Validation: `question` obligatoria (`@NotBlank`, hasta 2000
  caracteres) y `conversation` opcional (hasta 100). Una pregunta vacía da el 400 de siempre
  (`/problems/validation`).
- **La memoria está en RAM** (la que trae la extensión por defecto). Se pierde al reiniciar, y una
  conversación sigue ahí hasta un `DELETE` o un reinicio. Para guardarla, la extensión permite un
  `ChatMemoryStore` propio, por ejemplo en Redis.

## Paso 6. Probarlo a mano

Con Ollama arrancado y el modelo descargado (paso 0):

```bash
MTO_DATA_DIR=/ruta/a/mto-configuration/data ./mvnw quarkus:dev
B=localhost:8090
ask() { curl -s -X POST $B/api/assistant -H 'Content-Type: application/json' -d "$1" | jq; }

ask '{"question":"¿Qué paquetes hay y cuántos perfiles tiene cada uno?"}'
```

Seguir una conversación:

```bash
C=$(curl -s -X POST $B/api/assistant -H 'Content-Type: application/json' \
      -d '{"question":"¿Cuántos seccionadores tiene EP11A?"}' | jq -r .conversation)
ask "{\"conversation\":\"$C\",\"question\":\"¿Cuáles unen dos vías?\"}"
curl -i -X DELETE $B/api/assistant/$C                    # 204
```

Compara siempre con la API normal: `curl -s "$B/api/sectioning/disconnectors?ep=EP11A" | jq length`.
El asistente tiene que decir lo mismo. Si no coincide, mira en el log qué herramienta llamó
(`log-requests: true`).

Y el 503: cierra Ollama y vuelve a preguntar.

La guía con más preguntas de ejemplo y lo que debe salir: [probar.md](probar.md), fase 5.

## Paso 7. Tests

**Ningún test necesita Ollama.** `ScriptedChatModel` (en `src/test`) es un `ChatModel` falso:

```java
@Alternative
@Priority(1)
@ApplicationScoped
public class ScriptedChatModel implements ChatModel { … }
```

- La extensión de Ollama crea un bean `ChatModel`. Un bean del mismo tipo marcado `@Alternative`
  con `@Priority` gana a todos los demás, en **todos** los `@QuarkusTest`, sin `@TestProfile` y sin
  reiniciar Quarkus.
- Cada test le da un **guion**: las respuestas en orden.
  - `callTool("quality", "{\"ep\":\"ep1\"}")`: el modelo pide la herramienta. El asistente la
    ejecuta de verdad, contra la base de datos de Dev Services, y vuelve a llamar al modelo con el
    resultado.
  - `answer(request -> …)`: el modelo contesta con texto.
  - `then(request -> { throw … })`: simula un fallo de Ollama.
- `requests()` guarda lo que recibió el modelo en cada llamada: el mensaje de sistema, las
  herramientas, la memoria y el resultado de cada herramienta.

| Test | Qué demuestra | La técnica |
|---|---|---|
| `MasterToolsTest` | Cada herramienta, con los maestros inventados: los records, el PK formateado, `"ep1"` y `""` aceptados, «no existe» y PK mal escrito como excepción | `@QuarkusTest` llamando al bean, sin modelo: el hilo del test es como el worker |
| `AssistantApiTest` | La vuelta completa (pregunta → herramienta → base de datos → modelo → respuesta); que el modelo recibe las 7 herramientas y el mensaje de sistema; que un fallo de herramienta vuelve al modelo; la memoria por conversación y el `DELETE`; el 400; el 503 con Ollama sin modelo y con Ollama apagado | `ScriptedChatModel` + RestAssured |
| `MasterAssistantTest` | Qué texto recibe el modelo cuando falla una herramienta: el mensaje de negocio, o uno genérico sin detalles internos | JUnit a secas: es un método estático |
| `AssistantServiceTest` | El 503 de cada proveedor: `ollama pull` con Ollama, `ANTHROPIC_API_KEY` con Claude | Mockito, sin Quarkus: el asistente, `ExplorerConfig` y `Config` son mocks |
| `AssistantWithClaudeTest` | La aplicación arranca con `mto.ai.provider=anthropic` y el 503 habla de la clave | `@TestProfile` (el proveedor es de build: hay que reiniciar Quarkus) + `ScriptedChatModel`, que también sustituye al modelo de Claude |

> ⚠️ El resultado de una herramienta llega al modelo como **JSON con sangría**
> (`"profilesToReview" : 1`). Un test que busca `"profilesToReview":1` en el texto falla. El test lo
> lee como JSON (`ObjectMapper.readTree`) y compara campos.

Lo que los tests **no** pueden demostrar es que un modelo de verdad elija bien la herramienta. Eso
se prueba a mano (paso 6), y depende del modelo, del mensaje de sistema y de las descripciones.

## Paso 8. Claude en vez de Ollama (opcional)

Si no puedes instalar Ollama, o va demasiado lento, el asistente puede usar Claude a través de la API
de Anthropic. El código del asistente y de las herramientas no cambia: solo cambia a quién se manda
la conversación.

### Antes de activarlo
- ⚠️ **Los datos salen de tu máquina.** Claude no ve la base de datos, pero sí recibe lo que devuelven
  las herramientas: nombres de vías y estaciones, PK, seccionadores, perfiles. Si los maestros son de
  un cliente o de tu empresa, pregunta antes si se pueden mandar fuera. Por eso Ollama sigue siendo el
  valor por defecto, y la aplicación lo avisa al arrancar con un `WARN`.
- **La suscripción de claude.ai no sirve.** Una aplicación necesita una **clave de API**, que se saca
  en <https://console.anthropic.com> con facturación aparte, por uso.
- La red tiene que dejar salir a `api.anthropic.com` (HTTPS). Con un proxy corporativo puede que no.

### Cómo se elige el proveedor
Las dos extensiones (`quarkus-langchain4j-ollama` y `quarkus-langchain4j-anthropic`) están en el
`pom.xml`. Con dos proveedores de modelo, LangChain4j necesita saber cuál usar:

```yaml
mto:
  ai:
    provider: ${MTO_AI_PROVIDER:ollama}       # ollama | anthropic

quarkus:
  langchain4j:
    chat-model:
      provider: ${mto.ai.provider}            # el mismo valor elige la extensión
    anthropic:
      api-key: ${ANTHROPIC_API_KEY:sin-clave}
      timeout: 1m
      chat-model:
        model-name: ${MTO_CLAUDE_MODEL:claude-haiku-5-5}
        temperature: 0
        max-tokens: 2048
```

- **Una sola variable** (`MTO_AI_PROVIDER`) decide las dos cosas: qué extensión crea el modelo y
  qué sabe la aplicación de él. `ExplorerConfig.ai().provider()` es el enum `AiProvider`, y un valor
  que no sea `ollama` ni `anthropic` impide arrancar. `AssistantService` lee el modelo de la propiedad
  de ese proveedor (`AiProvider.modelProperty()`) y adapta el 503 (`AiProvider.hint`).
- ⚠️ **`quarkus.langchain4j.chat-model.provider` es de build.** Se lee al arrancar `quarkus:dev` o
  al empaquetar. Cambiar la variable con la aplicación arrancada no hace nada: hay que reiniciar
  (`s` en la consola de Dev Mode). Por eso `AssistantWithClaudeTest` necesita un `@TestProfile`.
- **Los valores por defecto de la extensión no sirven**, por eso se fijan:
  - el modelo es un Claude 3 Haiku antiguo;
  - el timeout, 10 s, se queda corto si encadena herramientas;
  - `max-tokens`, 1024, corta una lista larga;
  - la temperatura es 0.7.
- **La clave nunca va en `application.yml`.** `sin-clave` solo evita que falte la propiedad cuando se
  usa Ollama. Con Claude y sin clave, la API responde 401 y la aplicación da el 503 que lo dice.

### Activarlo
En IntelliJ, en la configuración de arranque, junto a `MTO_DATA_DIR` (o en un fichero `.env` en la
raíz del proyecto, que está en `.gitignore`):

```
MTO_AI_PROVIDER=anthropic
ANTHROPIC_API_KEY=sk-ant-...
```

Al arrancar sale en el log:
```
WARN  [AssistantService] Asistente: anthropic, modelo claude-haiku-5-5. Lo que devuelven las herramientas sale de esta máquina
```
(con Ollama, `INFO … Asistente: Ollama, modelo qwen3:8b (en esta máquina)`).

- **Modelo:** `claude-haiku-5-5` es rápido y barato, y de sobra para elegir entre 7 herramientas y
  resumir lo que devuelven. Si se queda corto, `MTO_CLAUDE_MODEL=claude-sonnet-5-5`.
- **Para ver qué se manda:** `quarkus.langchain4j.anthropic.chat-model.log-requests: true`. Es la mejor
  forma de ver exactamente qué datos salen.
- **Para volver a Ollama:** quita `MTO_AI_PROVIDER` (o pon `ollama`) y reinicia.

### Cómo se comprobó sin clave
Con un servidor falso que imita la API de mensajes de Anthropic (`POST /v1/messages`, en Python) y
`quarkus.langchain4j.anthropic.base-url` apuntando a él:

- La petición lleva la clave en `x-api-key`, las 7 herramientas, el mensaje de sistema,
  `temperature: 0`, `max_tokens: 2048` y el modelo.
- Cuando el servidor contesta con un `tool_use` de `quality`, la herramienta se ejecuta contra la base
  de datos y su resultado vuelve en un `tool_result`.
- Con un 401, el 503 dice que revises `ANTHROPIC_API_KEY`.

Con la API de verdad no se ha probado. Es lo primero que hay que hacer al activarlo (paso 6, con las
preguntas de [probar.md](probar.md)).

## Límites y siguientes pasos

- **Lento en CPU.** Cada herramienta es otra vuelta al modelo. `log-requests` enseña cuántas hace. Con
  Claude (paso 8) cada vuelta tarda poco, pero cada una se paga.
- **Puede equivocarse.** Un modelo de 4–8B a veces no llama a la herramienta y contesta de memoria, o
  lee mal una lista larga. Las respuestas se comprueban contra la API normal.
- **Memoria en RAM**, sin caducidad: para uso local basta. Un `ChatMemoryStore` en Redis la haría
  persistente.
- **Streaming**: con `Multi<String>` como tipo de retorno, la respuesta saldría palabra a palabra
  (SSE, como en la fase 2). Tiene la limitación de hilos del paso 2.
- **RAG**: para preguntas sobre documentos (normativa, pliegos) en vez de sobre tablas, la extensión
  tiene `RetrievalAugmentor` con embeddings. Para datos tabulares, las herramientas son mejores:
  devuelven el número exacto.

---

## Fase 5 terminada cuando
- `./mvnw verify` pasa (134 tests), sin Ollama ni clave de Anthropic.
- Con Ollama y el modelo descargado, `POST /api/assistant` contesta con los mismos números que la
  API normal.
- Con Ollama apagado, la respuesta es un 503 que dice qué hacer.
- Opcional: con `MTO_AI_PROVIDER=anthropic` y una clave, contesta Claude con los mismos números.

Siguiente: [fase 6](fase-6.md), ver por dentro todo lo anterior (trazas, métricas y logs en
Grafana).
