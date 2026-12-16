# Fase 7: tolerancia a fallos (SmallRye Fault Tolerance)

**Objetivo:** que el asistente aguante a un modelo que falla. Hoy, cuando Ollama (o Claude) va
mal, la respuesta es un 503 sin más, y algunos problemas ni siquiera tienen eso:
- **Dos preguntas a la vez** van las dos al modelo. En un portátil sin GPU, Ollama las atiende de una
  en una y las dos tardan el doble.
- **Un error pasajero** (un 429 o un 503 de Anthropic por saturación) se convierte en un 503 para el
  usuario, aunque un segundo después habría funcionado.
- **Con Ollama caído**, cada pregunta vuelve a intentarlo y espera su error.

**Qué aprendes:**
- Las cinco estrategias de MicroProfile Fault Tolerance (`@Bulkhead`, `@Retry`, `@CircuitBreaker`,
  `@Timeout` y `@Fallback`) y en qué orden se anidan.
- Cuándo reintentar y cuándo no: excepciones *reintentables* y *no reintentables*.
- Por qué un `@Timeout` en un método bloqueante puede no cortar nada.
- Cómo se configuran sin tocar el código, y la trampa del nombre del método.
- Las métricas `ft.*` en Grafana.
- Cómo probarlo: un modelo que falla a propósito y `CircuitBreakerMaintenance`.

**Esta fase la escribes tú.** La guía no trae la solución, sino lo que hace falta saber para escribirla:
- qué hace cada pieza y por qué;
- lo que se midió al prepararla (paso 0);
- las trampas que salieron;
- en cada paso, una tarea (**Tu tarea**) y cómo comprobar que está bien.

Todo lo que aquí se dice que pasa se comprobó con la aplicación y el Ollama falso de
`tools/fake_ollama.py`.

La solución de referencia ya está en el código: `MasterAssistant.chat` (anotaciones y javadoc),
`AssistantService`, `ProblemMappers`, `application.yml` y `AssistantFaultToleranceTest`. Si quieres
escribir la tuya, léela después, para comparar.

📖 <https://quarkus.io/guides/smallrye-fault-tolerance> ·
<https://smallrye.io/docs/smallrye-fault-tolerance/6.11.5/index.html> (Quarkus 3.40 trae la 6.11.5) ·
<https://docs.quarkiverse.io/quarkus-langchain4j/dev/guide-fault-tolerance.html>

---

## Paso 0. Antes de escribir nada: qué pasa hoy

Antes de añadir tolerancia a fallos hay que saber qué falla y qué ya está cubierto. Si no, se acaba
reintentando lo que ya se reintenta o protegiendo lo que ya está protegido.

### El Ollama falso

`tools/fake_ollama.py` contesta como Ollama, pero hace lo que diga un fichero de modo, que se puede
cambiar sin reiniciar:

```bash
# Ollama de verdad, parado (en Windows: bandeja del sistema → Quit)
echo ok > /tmp/modo.txt
python3 tools/fake_ollama.py 11434 /tmp/modo.txt        # en una terminal aparte
MTO_DATA_DIR=… ./mvnw quarkus:dev                         # en otra

ask() { curl -s -w ' HTTP %{http_code} %{time_total}s\n' -X POST localhost:8090/api/assistant \
          -H 'Content-Type: application/json' -d '{"question":"hola"}'; }
```

Cada petición que recibe aparece en su consola, así que se ve **cuántas veces llama la aplicación al
modelo por cada pregunta**.

### Lo que se midió

| Situación (modo) | Respuesta | Llamadas al modelo | Excepción que llega a `AssistantService` |
|---|---|---|---|
| Modelo no descargado (`err:404:model "qwen3:8b" not found…`) | 503 al momento | 1 | `ModelNotFoundException` |
| Error interno (`err:500:…`) | 503 en 0,6 s | **2** | `InternalServerException` |
| Saturado (`err:429:…`, `err:503:…`) | 503 en 0,6 s | **2** | `RateLimitException`, `InternalServerException` |
| Ollama apagado (sin el falso) | 503 en 0,6 s | **2** intentos de conexión | `ProcessingException` (`Connection refused`) |
| Lento (`sleep:15`) | 200 en 15 s | 1 | — |
| Tres preguntas a la vez (`sleep:5`) | Las tres, 200 en 5 s | 3 a la vez | — |

Tres cosas que salen de aquí y que vas a necesitar:

1. **LangChain4j ya reintenta una vez.** La extensión de Ollama crea el modelo con `maxRetries(1)`.
   Los errores que LangChain4j considera pasajeros se repiten una vez, tras una pausa corta. En el log
   se ve así: `WARN [dev.lan.int.RetryUtils] A retriable exception occurred. Remaining retries: 1 of 1`.
   Para Ollama no hay propiedad que lo cambie (la de Anthropic sí: `max-retries`). Si añades un
   `@Retry`, los intentos **se multiplican**.
2. **Las excepciones ya vienen clasificadas.** Desde LangChain4j 1.x, `dev.langchain4j.exception`
   tiene dos familias:

   | Familia | Excepciones | Qué significa |
   |---|---|---|
   | `RetriableException` | `RateLimitException`, `InternalServerException`, `TimeoutException` | Puede funcionar si se repite |
   | `NonRetriableException` | `ModelNotFoundException`, `AuthenticationException`, `InvalidRequestException` | Repetir no arregla nada |

   Es lo que necesita `@Retry`. Ojo: `ProcessingException` (no se ha podido conectar) no es de
   ninguna de las dos.
3. **El tiempo de cada llamada ya tiene límite**: `quarkus.langchain4j.timeout: 3m`. La extensión de
   Ollama usaría 10 s si no lo hubiera; se comprobó que con esta configuración espera los 15 s.

### Lo que no hace falta tocar: Redis

Con Redis parado (`docker stop` del contenedor de Dev Services), `/api/quality` y `/api/eps/overview`
siguen contestando 200. La caché de Quarkus lo resuelve sola. En el log:

```
WARN  [io.qua.cac.red.run.RedisCacheImpl] Unable to connect to Redis, recomputing cached value: …Connection refused
```

Calcula el valor sin caché. Ponerle un `@Fallback` encima sería repetir lo que ya hace la extensión.

> **Lo que queda es el asistente.** Es la única llamada a algo que no controlas, que puede tardar
> minutos y que cuesta (en CPU, o en dinero con Claude). Esta fase trata de él.

---

## Paso 1. La extensión y dónde van las anotaciones

```xml
<dependency>
    <groupId>io.quarkus</groupId>
    <artifactId>quarkus-smallrye-fault-tolerance</artifactId>
</dependency>
```

### Dónde: en `MasterAssistant.chat`

La tolerancia a fallos va en la frontera con lo que falla, y esa frontera es `MasterAssistant.chat`:
la llamada al modelo. quarkus-langchain4j admite las anotaciones de Fault Tolerance directamente en
los métodos de un `@RegisterAiService` (es lo que enseña su guía), y se comprobó que funcionan.

**Por qué no en `AssistantService.ask`:**
- `ask` captura las excepciones del modelo y las convierte en `AssistantUnavailableException`. Fault
  Tolerance ya no vería si el error era reintentable o no.
- Fault Tolerance es un **interceptor** de CDI, como `@WithSpan` en la fase 6. No actúa si un método
  del bean llama a otro del mismo bean. `ask` → `chat` sí pasa por él, porque son beans distintos.

### En qué orden se aplican

Da igual en qué orden escribas las anotaciones: SmallRye las anida siempre así, de fuera a dentro:

```
Fallback(
  Retry(
    CircuitBreaker(
      RateLimit(
        Timeout(
          Bulkhead(
            … el método …
```

Consecuencias que vas a ver:
- **Cada reintento vuelve a pasar por el circuito, el timeout y el bulkhead.** Para el circuito, una
  pregunta con dos reintentos son tres llamadas.
- **El `@Fallback` es lo último:** recibe lo que quede después de reintentar.

### Modo «no compatible»

Quarkus activa por defecto el modo no compatible con la especificación. Para esta fase importa una
cosa: `@Retry`, `@CircuitBreaker` y `@Fallback` **miran también la cadena de causas** de la excepción
si la excepción de fuera no basta para decidir. Lo explica la guía de Quarkus, en «Additional
resources».

---

## Paso 2. Una pregunta a la vez — `@Bulkhead`

Un *bulkhead* (mamparo, como los compartimentos estancos de un barco) limita cuántas ejecuciones del
método puede haber **a la vez**. En un método síncrono, como `chat`, es un semáforo:
- la que no cabe **no espera**: falla al momento con `BulkheadException`;
- no hay cola; `waiting-task-queue` solo vale para métodos asíncronos.

Con Ollama en CPU, dos preguntas a la vez no van más rápido que una detrás de otra. Van más lentas, y
las dos se acercan al timeout. Es mejor contestar al momento «ocupado, prueba en unos segundos» que
dejar a dos personas esperando el doble.

Lo que se vio con `@Bulkhead(1)` y tres preguntas a la vez (`sleep:4`):

```
q2 HTTP 200 4.02s
q1 HTTP 503 0.017s     …MasterAssistant$$QuarkusImpl#chat rejected from bulkhead
q3 HTTP 503 0.019s
```

**Tu tarea**
1. `@Bulkhead` en `chat`. ¿Cuántas a la vez? Con Ollama en CPU, 1. Con Claude caben más, pero cada
   una se paga. Que se pueda cambiar desde la configuración (paso 6).
2. Que la `BulkheadException` no acabe en un 500:
   - Hoy `AssistantService.ask` solo captura `LangChain4jException | ProcessingException`, así que
     una excepción de Fault Tolerance la atravesaría y caería en el mapper de «lo inesperado».
   - Según las capas (CLAUDE.md), el servicio la traduce a una excepción de negocio y `api/error` la
     convierte en problem+json.
   - Propuesta: `AssistantBusyException` → un tipo nuevo, `/problems/assistant-busy`, con status
     **503** y la cabecera **`Retry-After`** (en segundos).
3. Pistas:
   - Todas las de Fault Tolerance heredan de
     `org.eclipse.microprofile.faulttolerance.exceptions.FaultToleranceException`. Captura cada una
     por su nombre, no la madre: el circuito abierto (paso 4) merece otro mensaje.
   - `ProblemMappers.problem(...)` construye la `Response`. Para la cabecera hace falta poder añadirla
     antes del `build()`: o un parámetro más, o devolver el `ResponseBuilder`.

**Por qué 503 y no 429.** 429 dice «*tú* has pedido demasiado», y aquí no es culpa del cliente: el
servidor está ocupado. 503 con `Retry-After` es «vuelve dentro de un rato» (RFC 9110, §15.6.4).

**Cómo comprobarlo.** Modo `sleep:5`, y tres `ask &` seguidos: uno contesta y los otros dos tienen
503 `assistant-busy` en milisegundos.

---

## Paso 3. Reintentar lo pasajero — `@Retry`

```java
@Retry(maxRetries = …, delay = …, jitter = …,
       retryOn = …, abortOn = …)
```

| Parámetro | Por defecto | Qué es |
|---|---|---|
| `maxRetries` | 3 | Reintentos (no intentos): 2 son 3 intentos |
| `delay` / `delayUnit` | 0 ms | Espera entre intentos |
| `jitter` | 200 ms | Variación aleatoria de la espera, ±. Evita que muchos clientes reintenten a la vez |
| `maxDuration` | 180 s | Tiempo total máximo; pasado este, no se reintenta más |
| `retryOn` | `Exception` | Qué excepciones se reintentan |
| `abortOn` | ninguna | Qué excepciones cortan sin reintentar; gana a `retryOn` |

**Tu tarea**
1. Que **solo** se reintente lo pasajero:
   - `retryOn` con la familia reintentable de LangChain4j;
   - `abortOn` con la no reintentable.
   
   Reintentar un «modelo no descargado» o una clave mala solo retrasa el 503 y su consejo útil
   (`ollama pull …`).
2. Pocos reintentos y con espera. LangChain4j ya ha hecho los suyos (paso 0), así que cada intento de
   `@Retry` son **dos** llamadas al modelo. Lo que se vio con `maxRetries = 2` y dos 500 seguidos
   (`failfirst:2:500`):
   ```
   #1 modo=failfirst:2:500 mensajes=2 10:14:21   ┐ primer intento de @Retry:
   #2 modo=failfirst:2:500 mensajes=2 10:14:22   ┘ la llamada y el reintento de LangChain4j
   #3 modo=failfirst:2:500 mensajes=2 10:14:22     segundo intento de @Retry: bien → 200
   ```
3. Elige `maxDuration` sabiendo que una sola llamada puede tardar hasta `quarkus.langchain4j.timeout`
   (3 min). Si `maxDuration` es menor, no habrá reintento tras una llamada lenta.

**Lo que se comprobó, para que no te preocupe:**
- **La memoria de la conversación no se duplica al reintentar.** En una conversación con una
  pregunta anterior, todos los intentos llevan los mismos 4 mensajes: sistema, pregunta 1, respuesta
  1 y pregunta 2.
- **Con Ollama apagado (`ProcessingException`) no se reintenta**, porque no está en `retryOn`. Es lo
  correcto: si no hay nadie escuchando, reintentar en medio segundo no lo arregla. Para eso está el
  paso 4.

---

## Paso 4. Dejar de llamar a quien no contesta — `@CircuitBreaker`

Un circuito (como el diferencial de casa) cuenta los fallos recientes. Si pasan de un umbral, se
**abre**: durante un tiempo, las llamadas fallan **al momento** con `CircuitBreakerOpenException`, sin
llegar al modelo. Pasado ese tiempo se queda **medio abierto**: deja pasar una llamada de prueba. Si
sale bien, se cierra; si no, se vuelve a abrir.

```
cerrado ──(fallos ≥ umbral)──► abierto ──(delay)──► medio abierto ──(éxito)──► cerrado
                                  ▲                        │
                                  └────────(fallo)─────────┘
```

| Parámetro | Por defecto | Qué es |
|---|---|---|
| `requestVolumeThreshold` | 20 | Tamaño de la ventana: las últimas N llamadas |
| `failureRatio` | 0,5 | Proporción de fallos en la ventana que lo abre |
| `delay` / `delayUnit` | 5 s | Cuánto está abierto |
| `successThreshold` | 1 | Éxitos seguidos en medio abierto para cerrarlo |
| `failOn` / `skipOn` | todas / ninguna | Qué cuenta como fallo y qué no |

Lo que se vio con Ollama apagado, `requestVolumeThreshold = 4` y `failureRatio = 0.75`:

```
503 en 0.59s   ProcessingException: Connection refused
503 en 0.55s   ProcessingException: Connection refused
503 en 0.02s   CircuitBreakerOpenException: …MasterAssistant$$QuarkusImpl#chat circuit breaker is open
503 en 0.01s   CircuitBreakerOpenException …
… (20 s después, con el Ollama falso arrancado) 200: el medio abierto deja pasar una y se cierra.
```

**Ojo:**
- **Se abrió antes de 4 preguntas.** La ventana cuenta **llamadas al método**, y cada reintento del
  paso 3 es una (el circuito está dentro de `@Retry`). Los fallos de las pruebas anteriores también
  seguían en la ventana.
- **No todo error debería abrirlo.** Con `failOn` por defecto, cuatro «modelo no descargado» seguidos
  lo abren, y el usuario pasa de ver «ollama pull qwen3:8b» a ver «circuito abierto», que no dice qué
  hacer. Un error de configuración no es una caída.
- **Ni estar ocupado.** El circuito está *fuera* del bulkhead (paso 1), así que ve sus rechazos como
  excepciones, y para él una excepción es un fallo. Con `@Bulkhead(1)`, una pregunta que el modelo
  está contestando y cuatro más a la vez: los rechazos llenan la ventana, el circuito se abre y la
  quinta recibe «en pausa» con el modelo funcionando. Se comprobó con un test que fallaba así antes
  de arreglarlo (`aBusyModelDoesNotOpenTheCircuit`).

**Tu tarea**
1. `@CircuitBreaker` en `chat`. Valores razonables para una persona usando el asistente: que se abra
   tras unos pocos fallos seguidos y esté abierto lo bastante para que Ollama pueda arrancar (decenas
   de segundos).
2. Decide qué **no** cuenta como fallo (`skipOn`). La familia no reintentable es buena candidata, y
   `BulkheadException` también (el «Ojo» de arriba).
3. `CircuitBreakerOpenException` → 503 con un mensaje distinto del de `assistant-unavailable`:
   - Que diga que el asistente ha fallado varias veces seguidas y que se volverá a intentar en un
     rato.
   - `Retry-After` con el `delay` del circuito.
   - ¿Reutilizas `assistant-unavailable` con otro texto, o un tipo nuevo? Decídelo y razónalo en el
     javadoc.

**Extra que no se puede hacer aquí: dar nombre al circuito.** En un bean normal,
`@CircuitBreakerName("assistant")` le da nombre, y con el bean
`io.smallrye.faulttolerance.api.CircuitBreakerMaintenance` se consulta su estado
(`currentState("assistant")`) o se escuchan sus cambios (`onStateChange`): un
`GET /api/assistant/status` sería un buen ejercicio. En `MasterAssistant` **no funciona**:
- quarkus-langchain4j copia a `MasterAssistant$$QuarkusImpl` las anotaciones de
  `org.eclipse.microprofile.faulttolerance` (`@Bulkhead`, `@Retry`, `@CircuitBreaker`…), y
  `@CircuitBreakerName` es de SmallRye (`io.smallrye.faulttolerance.api`): se queda en la interfaz;
- se ve con `javap -v` sobre la clase generada (`target/quarkus-app/quarkus/generated-bytecode.jar`):
  están las tres de MicroProfile y falta la de SmallRye;
- `currentState("assistant")` lanza `IllegalArgumentException: Circuit breaker 'assistant' doesn't
  exist`, también después de usar el circuito.

Lo que sí funciona con un circuito sin nombre es `resetAll()` (paso 8), y su estado está en la
métrica `ft.circuitbreaker.state.current` (paso 7). Para tener nombre habría que poner la llamada al
modelo detrás de un bean propio, y las anotaciones en él. Si lo haces, no lo pongas en
`/q/health/ready`: un asistente caído no es motivo para que nadie deje de mandar peticiones al resto
de la API.

---

## Paso 5. El tiempo: por qué **no** hay `@Timeout` en `chat`

La tentación es `@Timeout(value = 2, unit = MINUTES)` en `chat`, para que una pregunta no pase de dos
minutos. Se probó con `@Timeout` de 8 s y un modelo que tarda 30 (`sleep:30`):

```
#2 modo=sleep:30 10:15:10     la llamada
#3 modo=sleep:30 10:15:19     ¡otra llamada, a los 8 s!
→ 503 a los 38,6 s   TimeoutException: …#chat timed out
WARN [dev.lan.int.RetryUtils] A retriable exception occurred. Remaining retries: 1 of 1:
     jakarta.ws.rs.ProcessingException: java.lang.InterruptedException
```

Lo que pasó:
1. En un método **síncrono**, `@Timeout` no puede parar el método: **interrumpe su hilo** y espera a
   que el método lo note. La documentación de SmallRye lo dice: *«interruption requires cooperation
   from the executing code»*.
2. El cliente HTTP notó la interrupción y lanzó `ProcessingException(InterruptedException)`.
3. LangChain4j la tomó por un error pasajero y **volvió a llamar al modelo** (paso 0, punto 1).
4. Esa segunda llamada esperó los 30 s enteros. Solo entonces salió el `TimeoutException`.

Resultado: 38,6 s en lugar de 8, y dos llamadas al modelo en lugar de una.

**Dónde está el límite de tiempo, entonces:**
- **Por llamada al modelo:** `quarkus.langchain4j.timeout`. Es el del cliente HTTP, y ese sí corta.
  Con 5 s y `sleep:30`, cada llamada se cortó a los 5 s. Fueron dos (otra vez el reintento de
  LangChain4j): 16,5 s en total.
- **Para el total de los reintentos:** `@Retry(maxDuration = …)`.
- **El peor caso de una pregunta** es, más o menos: llamadas por intento (2) × intentos de `@Retry`
  × `quarkus.langchain4j.timeout`. Con los valores actuales, muchos minutos. Revísalo al elegir los
  números del paso 3.

`@Timeout` sí avisa a tiempo en un método **asíncrono** (`Uni`, `CompletionStage`): el resultado se
ignora aunque la llamada siga. No es el caso de `chat`, que es síncrono porque sus herramientas
bloquean (fase 5).

**Tu tarea.** Ninguna línea de código: escribe en el javadoc de `chat` por qué no lleva `@Timeout` y
dónde está el límite. Dentro de un año, alguien lo pondría «porque falta».

> **La lección:** una anotación no garantiza un comportamiento. Esta se probó, y no hacía lo que
> parecía.

---

## Paso 6. Configuración sin tocar el código

Cada parámetro de cada anotación se puede cambiar en `application.yml`:

```yaml
quarkus:
  fault-tolerance:
    "<clase>/<método>":
      bulkhead:
        value: 1
      retry:
        max-retries: 2
        delay: 500
        delay-unit: millis
      circuit-breaker:
        delay: 30
        delay-unit: seconds
```

Hay dos trampas, las dos comprobadas.

### La clase no es `MasterAssistant`

`MasterAssistant` es una interfaz. La clase que Quarkus genera al compilar se llama
**`MasterAssistant$$QuarkusImpl`**, y es la que cuenta para Fault Tolerance. Aparece en los mensajes
(`…MasterAssistant$$QuarkusImpl#chat rejected from bulkhead`) y en la etiqueta `method` de las
métricas.

| Clave | ¿Aplica? |
|---|---|
| `"com.alejandro.mtoexplorer.ai.MasterAssistant/chat"` | **No**, y no avisa: el bulkhead seguía en 1 |
| `"com.alejandro.mtoexplorer.ai.MasterAssistant$$QuarkusImpl/chat"` | Sí |

Es un detalle interno de quarkus-langchain4j: si cambia el nombre, la configuración deja de aplicarse
**sin avisar**. Por eso el paso 8 tiene un test que comprueba que la de `%test` aplica.

### Las duraciones son números

`delay`, `jitter` y `max-duration` son un número, en la unidad de su `*-unit`. Con `delay: 1s` la
aplicación no arranca:

```
SRCFG00039: The config property …circuit-breaker.delay with the config value "1s" threw an Exception
whilst being converted SRCFG00030: Expected a long value, got "1s"
```

Pon el número y su unidad: `delay: 1` y `delay-unit: seconds`. Si no pones la unidad, vale la de la
anotación.

### Otras claves útiles

| Clave | Qué hace |
|---|---|
| `quarkus.fault-tolerance."<id>".retry.enabled: false` | Apaga una estrategia de un método. Igual con `bulkhead`, `circuit-breaker`… |
| `quarkus.fault-tolerance.enabled: false` | Apaga todo menos `@Fallback`. Útil para comparar con y sin |
| `quarkus.fault-tolerance.global.…` | Lo mismo para todos los métodos |

**Tu tarea**
1. Los valores de producción, en las anotaciones o en `application.yml`; elige una cosa y sé
   coherente.
2. En `%test`, lo que haga rápidos los tests:
   - reintentos sin espera (`delay: 0`, `jitter: 0`);
   - el circuito abierto poco tiempo (`delay: 1`, `delay-unit: seconds`).
3. ¿Quieres que `bulkhead.value` dependa del proveedor (1 con Ollama, 3 con Claude)? Una pista:
   `quarkus.fault-tolerance."…".bulkhead.value: ${mto.ai.max-concurrent:1}`.

---

## Paso 7. Verlo en Grafana

Fault Tolerance publica sus métricas por Micrometer, y con el puente de la fase 6 llegan solas a
Prometheus. Las que salieron en la prueba, todas con
`method="com.alejandro.mtoexplorer.ai.MasterAssistant$$QuarkusImpl.chat"`:

| Métrica (en el código) | Etiquetas | Qué cuenta |
|---|---|---|
| `ft.invocations.total` | `result` (`valueReturned`/`exceptionThrown`), `fallback` | Llamadas a `chat`, con todo aplicado |
| `ft.retry.calls.total` | `retried`, `retryResult` (`valueReturned`, `exceptionNotRetryable`, `maxRetriesReached`…) | Cómo acabó cada llamada |
| `ft.retry.retries.total` | — | Reintentos hechos |
| `ft.circuitbreaker.state.current` | `state` (`closed`, `open`, `halfOpen`) | 1 en el estado actual, 0 en los otros |
| `ft.circuitbreaker.opened.total` | — | Veces que se ha abierto |
| `ft.circuitbreaker.calls.total` | `circuitBreakerResult` (`success`, `failure`, `circuitBreakerOpen`) | Lo que vio el circuito |
| `ft.bulkhead.calls.total` | `bulkheadResult` (`accepted`, `rejected`) | Preguntas aceptadas y rechazadas |
| `ft.bulkhead.executionsRunning` | — | Preguntas en curso |

En Prometheus los puntos pasan a `_`, como en la fase 6, y lo que estaba en *camelCase* se queda así.
Los que salieron, en Grafana → *Explore* → Prometheus → *Metrics browser*, escribiendo `ft_`:
`ft_invocations_total`, `ft_retry_calls_total`, `ft_retry_retries_total`,
`ft_circuitbreaker_state_current`, `ft_circuitbreaker_state_total_milliseconds`,
`ft_circuitbreaker_opened_total`, `ft_circuitbreaker_calls_total`, `ft_bulkhead_calls_total`,
`ft_bulkhead_executionsRunning` y `ft_bulkhead_runningDuration_milliseconds_*`.

Un rechazo del bulkhead que el circuito no cuenta (`skipOn`, paso 4) aparece en
`ft_circuitbreaker_calls_total` como `circuitBreakerResult="success"`: para el circuito, `skipOn` es
«salió bien».

**Tu tarea.** Añade al panel `mto-explorer` (la fila «Asistente» de la fase 6) dos o tres paneles. Por
ejemplo:
- el estado del circuito: un *stat* con `ft_circuitbreaker_state_current{state="open"}`, en rojo si
  vale 1;
- reintentos por minuto;
- preguntas rechazadas por el bulkhead.

Recuerda (fase 6, paso 8) que el panel es un fichero: se edita en Grafana, se exporta y se pega en
`grafana-dashboard-mto-explorer.json`.

---

## Paso 8. Tests

Los tests no tienen Ollama: el modelo es `ScriptedChatModel` (fase 5). Así es más fácil probar los
fallos que con el modelo de verdad: **no está el reintento interno de LangChain4j** (va dentro del
modelo de Ollama, y aquí el modelo es el guion). Cada intento de `@Retry` es exactamente una llamada a
`doChat`.

**Herramientas:**
- **Un guion que falla.** `ScriptedChatModel.then(...)` recibe una función. Una que lance
  `new RateLimitException("…")` es un modelo saturado, y una que lance `ModelNotFoundException`, uno
  sin descargar. Un método `fail(Supplier<RuntimeException>)` en el guion lo dejaría más claro.
- **`CircuitBreakerMaintenance`** (`io.smallrye.faulttolerance.api`) se inyecta como un bean. Su
  `resetAll()` cierra todos los circuitos.
  ⚠️ **El estado del circuito vive lo que vive la aplicación, y en los tests es una para todos.** Un
  test que lo abre hace fallar al siguiente que pregunte, y el resultado depende del orden. Hay que
  llamar a `resetAll()` en el `@BeforeEach` de **todos** los tests que usan el asistente, también los
  de la fase 5 y `TelemetryTest`.
- **`%test` del paso 6**, para que los reintentos no esperen y el circuito se cierre en 1 s.

**Qué probar** (`AssistantFaultToleranceTest`, o donde te encaje):

| Caso | Guion | Esperado |
|---|---|---|
| Reintenta lo pasajero | 429, después texto | 200, y `model.requests()` tiene 2 |
| No reintenta lo que no arregla | `ModelNotFoundException`, después texto | 503 `assistant-unavailable` con `ollama pull`, y 1 llamada |
| Se rinde | 429 tantas veces como intentos | 503, y tantas llamadas como `maxRetries + 1` |
| Se abre el circuito | Fallos hasta abrirlo | 503 del circuito abierto, **sin** llamada nueva al modelo |
| Se cierra | Lo anterior, esperar el `delay` de `%test`, texto | 200 |
| `skipOn` | Varios `ModelNotFoundException` | El circuito sigue cerrado (siguen llegando al modelo) |
| Bulkhead | Una pregunta bloqueada en el modelo y otra a la vez | La segunda, 503 `assistant-busy` con `Retry-After` |
| Ocupado no es caído | Una bloqueada y más rechazadas que la ventana del circuito | Todas `assistant-busy`, y la siguiente llega al modelo |
| `resetAll()` | Abrir el circuito y llamar a `resetAll()` | La siguiente llega al modelo: el `@BeforeEach` sirve aunque el circuito no tenga nombre |
| La configuración aplica | — | Algo que solo es cierto con el valor de `%test` (p. ej., el circuito se cierra en ~1 s) |

**El test del bulkhead** necesita dos peticiones a la vez:
- Un paso del guion que espere en un `CountDownLatch` hasta que el test lo suelte.
- La primera petición, en otro hilo (`CompletableFuture.supplyAsync`).
- Espera a que el modelo la haya recibido (otro *latch*, o `requests().size() == 1`), lanza la
  segunda y comprueba el 503.
- Suelta el *latch* y comprueba que la primera acaba en 200.

**El último caso de la tabla es el más importante.** Si quarkus-langchain4j cambia el nombre de la
clase generada, la clave del paso 6 deja de aplicar sin avisar. Este test sería lo único que lo
notaría.

📖 <https://smallrye.io/docs/smallrye-fault-tolerance/6.11.5/reference/circuit-breaker.html> (la sección de mantenimiento)

---

## Paso 9. Probarlo a mano

Con `tools/fake_ollama.py` (paso 0), cambiando el modo:

| Modo | Qué hacer | Qué tiene que pasar |
|---|---|---|
| `failfirst:2:500` | `ask` | 200; en el falso, 3 peticiones (2 + 1) |
| `err:429:saturado` | `ask` | 503 tras los reintentos; cuenta las peticiones |
| `err:404:model "qwen3:8b" not found` | `ask` varias veces | 503 con `ollama pull` cada vez; el circuito no se abre (`skipOn`) |
| (sin el falso) | `ask` varias veces | Las primeras tardan ~0,5 s; luego, 503 del circuito en milisegundos |
| `ok`, tras el `delay` del circuito | `ask` | 200: se ha cerrado |
| `sleep:5` | `ask & ask & ask` | Uno 200 a los 5 s; dos 503 `assistant-busy` al momento |

Con el Ollama de verdad: párale a mitad de una conversación, y vuelve a arrancarlo.

En Grafana (paso 7), el panel del circuito se pone en rojo y vuelve a verde. En Tempo
(`{ name = "langchain4j.aiservices.MasterAssistant.chat" }`), una pregunta reintentada tiene varios
`completion` dentro.

---

## Límites y siguientes pasos

- **`@Fallback`, no.** Para un asistente que no debe inventar, la respuesta de reserva honrada es el
  503 que dice qué pasa. Un `@Fallback` que contestara «no lo sé» sería peor: parece una respuesta.
  Tiene sentido donde hay un plan B de verdad. Ejemplo de la guía de quarkus-langchain4j: si la
  integración del modelo está desactivada (`ModelDisabledException`), un texto fijo.
- **`@RateLimit` para Claude.** Con Claude cada pregunta cuesta. `@RateLimit` (de SmallRye, no del
  estándar) limita cuántas por ventana de tiempo, por ejemplo 30 por hora.
  ⚠️ Su excepción es `io.smallrye.faulttolerance.api.RateLimitException`, que se llama igual que la
  de LangChain4j (`dev.langchain4j.exception.RateLimitException`) y significa otra cosa: la tuya
  frente a la del proveedor. Cuidado con los `import`.
- **La memoria se queda con la pregunta fallida.** Si todos los intentos fallan, la conversación
  puede guardar la pregunta sin respuesta. No se ha medido; si te pasa, `DELETE
  /api/assistant/{conversation}` la limpia.
- **Un circuito por proceso.** Con dos instancias de la aplicación, cada una tiene el suyo. Para este
  proyecto da igual.

---

## Fase 7 terminada cuando
- `./mvnw verify` pasa: los 144 tests de antes, con `resetAll()` donde haga falta, y los nuevos
  (155 en la solución de referencia).
- Tres preguntas a la vez con Ollama ocupado: una se contesta y las otras dos reciben 503
  `assistant-busy` con `Retry-After`, al momento.
- Un 429 o un 500 pasajero no llega al usuario.
- Un modelo sin descargar da el 503 con `ollama pull` cada vez, sin reintentos y sin abrir el
  circuito.
- Con Ollama apagado, tras unos fallos las preguntas fallan en milisegundos (circuito abierto), y al
  arrancarlo vuelven a funcionar solas.
- El javadoc de `chat` explica por qué no lleva `@Timeout`.
- El panel de Grafana enseña el estado del circuito.
- README («Plan», una sección «Tolerancia a fallos», la tabla de tests), CLAUDE.md (una regla) y
  `docs/probar.md` (una sección «Fase 7») al día, como en las fases anteriores.

Siguiente: [fase 8](fase-8.md), que no cualquiera pueda hacer cualquier cosa.
