# Fase 9: un equipo de agentes

**Objetivo:** poder preguntar cualquier cosa sobre los datos y que la conteste un equipo: uno reparte la
pregunta, varios especialistas consultan lo suyo, otro une lo que encuentran, y un programa comprueba que lo
que dice la respuesta está en los datos.

El asistente de la fase 5 ya contesta preguntas, y se queda como está. El equipo va en otra dirección,
`POST /api/team`, para poder hacer la misma pregunta a los dos (paso 10).

**Qué aprendes:**
- `quarkus-langchain4j-agentic`: `@Agent`, y los flujos que unen agentes (`@SequenceAgent`,
  `@ConditionalAgent`, `@LoopAgent`).
- El `AgenticScope`: cómo le llega a un agente lo que ha hecho otro.
- Agentes que son Java, sin modelo, dentro del mismo flujo.
- Que un modelo devuelva un objeto y no un texto, y qué hacer cuando ese objeto no vale
  (`@OutputGuardrails`).
- Comprobar en Java lo que ha escrito un modelo.
- Preguntas de seguimiento («¿y en la 2?») sin dar la conversación a todos los agentes.
- Qué se salva cuando falla uno (`@ErrorHandler`), y dónde va la tolerancia a fallos de un equipo.

**La idea que más se repite:** pedirle algo a un modelo ayuda, pero no lo garantiza. Casi todos los fallos de
esta fase se intentaron arreglar primero en las instrucciones, y casi ninguno se arregló ahí. Lo que no puede
fallar va en el código: en lo que devuelve una herramienta, en una comprobación o en el flujo.

**Cómo leer esta guía.** El código ya está escrito. Cada paso dice qué hace una pieza, por qué es así, qué pasó
con el modelo real (`qwen3:8b` en Ollama, con los maestros de verdad) y dónde mirarlo. Al final de cada uno,
**Pruébalo** propone un cambio pequeño para ver con tus ojos lo que se cuenta.

📖 <https://docs.quarkiverse.io/quarkus-langchain4j/dev/agentic.html> ·
<https://docs.quarkiverse.io/quarkus-langchain4j/dev/guardrails.html> ·
<https://docs.quarkiverse.io/quarkus-langchain4j/dev/function-calling.html>

---

## Cómo funciona

```
POST /api/team
  │
TeamResource → TeamService → TeamGate ─── @Bulkhead, @CircuitBreaker
                                │
                          TeamWorkflow
                                │
   1. [ Interpreter ]     completa «¿y en la 2?»          solo si la conversación ya ha empezado
   2. Coordinator         pregunta → Plan (encargos)
   3. por cada encargo:   ProfileSpecialist │ SectioningSpecialist │ CatalogSpecialist   ← herramientas
   4. [ Writer ]          une los hallazgos               solo si hay más de uno
   5. Check               ¿está en los datos?             Java, sin modelo
   6. [ Corrector ]       la escribe otra vez             solo si algo no está; dos vueltas como mucho
```

| Quién | Qué hace | ¿Modelo? | Herramientas |
|---|---|---|---|
| `Interpreter` | Completa una pregunta que se apoya en la anterior | Sí | — |
| `Coordinator` | Decide a quién se pregunta y qué | Sí | — |
| `ProfileSpecialist` | Paquetes, vías, perfiles, vanos y ménsulas | Sí | 11 |
| `SectioningSpecialist` | Seccionadores, aisladores y agujas | Sí | 7 |
| `CatalogSpecialist` | Qué significa un código y dónde se usa | Sí | 3 |
| `Writer` | Une lo encontrado en una respuesta | Sí | — |
| `Check` (`FactCheck`) | Busca en los datos cada cifra y cada código de la respuesta | **No** | — |
| `Corrector` | Reescribe la respuesta si algo no está | Sí | — |

Una pregunta sencilla son tres llamadas al modelo: el plan, pedir la herramienta y contestar. El intérprete,
el redactor y el corrector solo trabajan cuando hacen falta: cada llamada son segundos, y cada vez que un
modelo copia una cifra puede copiarla mal.

---

## Paso 0. Lo que se midió antes de empezar

La dependencia, sin versión porque la pone el BOM de Quarkus:

```xml
<dependency>
    <groupId>io.quarkiverse.langchain4j</groupId>
    <artifactId>quarkus-langchain4j-agentic</artifactId>
</dependency>
```

Con un prototipo y un modelo falso se comprobó lo que la documentación no deja claro:

| Duda | Resultado |
|---|---|
| ¿Los agentes comparten memoria? | **Sí, por defecto, todos y entre peticiones.** El de seccionamiento recibía la conversación del de perfiles, y una pregunta la de la anterior. Cada agente lleva `NoChatMemoryProviderSupplier` |
| ¿Valen las anotaciones de Fault Tolerance? | Sí, pero la clase generada es otra: `…ProfileSpecialist$$QuarkusAgentImpl/investigate`. Con `$$QuarkusImpl` (la del asistente, fase 7) no se aplica y no avisa |
| ¿Cada pregunta tiene su `AgenticScope`? | Sí: dos preguntas a la vez no se mezclan |
| ¿En qué hilo corre? | Todo en el que llama al flujo, un worker. **Menos** si un `@ConditionalAgent` lanza varios (paso 4) |
| ¿Cómo llega un error? | Envuelto en `AgentInvocationException`, una vez por nivel del flujo (paso 8) |

---

## Paso 1. Herramientas que cuentan

Antes de los agentes hacían falta herramientas. Con las siete del asistente no se podía contestar «¿cuántos
postes de cada tipo hay en EP11A?»: solo ve 30 perfiles por búsqueda, y sin el tipo de poste. Eso no lo arregla
tener más agentes.

- **Cuenta la base de datos, no el modelo.** Un modelo no es fiable contando 617 filas. `countProfiles` le da
  el recuento hecho.
- **El modelo elige de una lista cerrada.** El campo es un enum (`ProfileField`, `DisconnectorField`…) que
  lleva su HQL escrito. El texto del modelo solo entra como parámetro: no puede escribir una consulta.
- **Un sitio que no existe es un error, no un 0.** «Hay 0 postes en EP99» parece una respuesta buena, y es
  falsa.

**Lo que enseñó el modelo real.** Son los cambios que más mejoraron las respuestas de toda la fase:

| Qué hizo el modelo | Qué se cambió en la herramienta |
|---|---|
| Filtró los seccionadores de una vía por un tipo de poste inventado, recibió un 0 y contestó «no hay seccionadores». Había 11 | Un filtro que no encuentra nada lo explica: «Ahí hay 11 seccionadores, pero con ese tipo de poste no hay. Los valores son…» (`SearchScope.explainNone`) |
| Dijo que una lista completa de 11 estaba incompleta | `notShown` dice cuántas filas faltan, **aunque sean 0** |
| Dio por iguales un seccionador sin poste y uno en un poste sin tipo | «(sin poste)» y «(sin dato)», con palabras, no con un null |
| No podía buscar un seccionador por su nombre, y contestó que no tenía poste | Todo lo que tiene nombre se busca por él (`NAME`, `PROFILE_ID`) |
| Explicaba códigos parecidos al que se preguntaba | `lookupCode` no los manda si ha encontrado el que se buscaba |

La regla que sale de la tabla: **lo que el modelo tendría que deducir, se le dice.** Un hueco lo rellena.

📂 `ai/tools/ProfileQueryTools` → `service/FieldQueryService` → `repository/support/FieldQueries`: el camino
de una pregunta hasta la base de datos.

**Pruébalo.** `QueryToolsTest` llama a las herramientas sin modelo. Pide un valor que no existe y lee lo que
recibiría.

---

## Paso 2. Un agente: `@Agent`

Un agente es lo que ya conoces de la fase 5, una interfaz con `@RegisterAiService`, y una anotación más en el
método:

```java
@RegisterAiService(chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class,
        toolHallucinationStrategy = ToolErrors.UnknownTool.class,
        maxToolCallingRoundTrips = Specialist.MAX_ROUNDS)
public interface SectioningSpecialist {

    @SystemMessage("Eres el especialista en seccionamiento …")
    @UserMessage("{briefing.text}")
    @Agent(name = "SECTIONING", description = "Seccionadores…", outputKey = "found")
    @ToolBox({PackageTools.class, SectioningQueryTools.class})
    @Retry(…)
    Result<String> investigate(Briefing briefing);
}
```

Con `@Agent` se puede llamar como siempre, y además meterlo en un flujo:
- **`outputKey`**: con qué nombre se guarda su resultado.
- **El nombre del parámetro** (`briefing`) dice qué resultado recibe.

**Por qué varios especialistas y no uno con todo.** Cada uno tiene menos herramientas entre las que elegir, y
sus instrucciones hablan solo de lo suyo.

**Un modelo se equivoca al llamar a una herramienta de tres maneras**, y sin decir nada las dos últimas tiran
la pregunta entera (`ToolErrors`):

| Qué hace | Con qué se trata |
|---|---|
| La herramienta se ejecuta y falla («No existe EP99») | `@HandleToolExecutionError` |
| Un argumento no encaja, como un campo que no está en el enum | `@HandleToolArgumentError` |
| Se inventa una herramienta | `toolHallucinationStrategy` |

En los tres recibe un texto con el que puede corregirse, y lo hace: puso un filtro a medias, leyó en el error
cómo repetir la llamada y a la segunda acertó.

⚠️ **Los tests pasaban y la aplicación no compilaba.** Al compilar, Quarkus comprueba que alguien da valor a
cada parámetro de un agente: otro agente con ese `outputKey`, o un bean que lo inyecte **y se use**. Los beans
que nadie usa se quitan antes. Un test que inyecta el agente cuenta como uso, así que lo esconde: hay que pasar
también `./mvnw package`.

📂 `ai/team/SectioningSpecialist`, `ai/tools/ToolErrors`, y `SpecialistsTest`: los tres pasan las mismas
pruebas, y uno nuevo se añade a una lista.

---

## Paso 3. El coordinador: un modelo que devuelve un objeto

`Coordinator` no contesta. Lee la pregunta y devuelve un `Plan`:

```json
{"offTopic": false, "tasks": [
  {"specialist": "PROFILES",   "task": "¿Cuántos perfiles hay en EP6?",    "usesPrevious": false},
  {"specialist": "SECTIONING", "task": "¿Cuántos aisladores hay en EP6?", "usesPrevious": false}]}
```

El método devuelve `Plan`, un record. LangChain4j saca de él el esquema JSON, Ollama obliga al modelo a
cumplirlo, y a Java le llega el objeto. Eso garantiza la **forma**, no que el plan sea bueno:

- **Un modelo busca la salida fácil.** Contestaba `{}` o una lista vacía a preguntas buenas. Ahora todos los
  campos son obligatorios (`@JsonProperty(required = true)`; sin decirlo son opcionales), y no repartir hay que
  declararlo: `offTopic`.
- **Un modelo rellena lo que tiene delante.** Con un campo por especialista escribía «no aplica», que es un
  encargo. Por eso es una lista.
- ⚠️ **Ollama hace escribir los campos por orden alfabético**, no el del record. Importa, porque un modelo
  decide cada campo con lo que ya ha escrito: `usesPrevious` tiene que ir después de `task`. Aquí los nombres
  están elegidos para que el orden salga bien, y un test lo vigila.

### Cuando el plan no vale: `@OutputGuardrails`

`PlanGuardrail` mira el plan antes de convertirlo en objeto. Si no vale, le pide otro al modelo y le dice qué
está mal:
- no es un plan, no tiene encargos o tiene demasiados;
- nombra un paquete que la pregunta no nombra, o se deja uno. A «¿Qué códigos de cimentación hay?» el modelo
  le añadió cuatro paquetes, uno inexistente;
- la pregunta pide qué significa algo y no va nadie al catálogo.

⚠️ `reprompt(mensaje, petición)` tiene dos textos. El primero acaba en la excepción, y con ella en el log y en
la traza; el segundo solo lo ve el modelo. Lo que ha escrito el modelo no va nunca en el primero.

⚠️ `maxRetries = 2` son dos llamadas **en total**, no una y dos reintentos.

**Pruébalo.** En `application.yml`, `quarkus.langchain4j.ollama.chat-model.log-requests: true` y pregunta algo: en el log
se ve el esquema que recibe Ollama.

---

## Paso 4. El flujo: `TeamWorkflow`

Los agentes no se llaman entre ellos. Un flujo es otra interfaz que dice en qué orden van:

| Anotación | Qué hace | Aquí |
|---|---|---|
| `@SequenceAgent` | Uno detrás de otro | El equipo entero |
| `@ConditionalAgent` + `@ActivationCondition` | Solo los que cumplan su condición | Elegir especialista; llamar o no al redactor |
| `@LoopAgent` + `@ExitCondition` | Repetir hasta que se cumpla algo | Una vuelta por encargo; corregir |

LangChain4j trae también un *supervisor*, donde un modelo decide en cada paso a quién llamar. Aquí no se usa:
con un modelo pequeño, cuantas menos decisiones tome, mejor. El orden es Java.

**El `AgenticScope`** es donde cada agente deja su resultado, con el nombre de su `outputKey`. El siguiente lo
recibe en el parámetro que se llame igual.

**Un agente puede ser Java.** `NextTask`, `WriteDown`, `Settle` y `Check` son un método estático con `@Agent`.
En el flujo van igual que los demás, y no cuestan una llamada al modelo.

Las trampas:
- ⚠️ **Un `@ConditionalAgent` con dos condiciones ciertas lanza los dos agentes en paralelo**, en hilos que no
  son de Quarkus. Con un modelo en local compiten por la misma CPU, y las herramientas se quedan sin el
  contexto de la petición y sin su traza. Por eso las tres condiciones de `WhoeverItIsFor` son excluyentes.
- ⚠️ **Un parámetro que nadie ha dejado es una excepción, no un null.** Lo que puede faltar se lee del
  `AgenticScope`: `scope.readState("findings", List.of())`.
- ⚠️ **`maxIterations` corta sin avisar**, y la respuesta parecería completa. El límite se pone antes: un plan
  de más de 6 encargos no pasa el guardrail (`Plan.MAX_TASKS`).

📂 `ai/team/TeamWorkflow`: es todo el flujo, y se lee de arriba abajo.

**Pruébalo.** Pon un punto de parada en `NextTask.next` y mira `scope`: ahí está todo lo que se ha averiguado.

---

## Paso 5. Cada uno ve solo lo suyo

Con la pregunta entera, el especialista en perfiles contestaba también por los seccionadores, que no ve, y
decía que no había. A «¿Cuántos perfiles tiene la TRACK 2 de EP11A y cuántos seccionadores?» contestó 201 y
«no hay»; son 201 y 9. Decirle en las instrucciones que no hablase de lo que no ve no bastó.

Así que un especialista recibe un `Briefing`, y lo que lleva depende del caso:

| Caso | Qué recibe | Por qué |
|---|---|---|
| Toda la pregunta es para uno | La pregunta **tal cual** | Al reescribirla se pierden matices: «qué vanos pasan de 60 m» pasó a «cuántos» |
| Un encargo de varios | Su encargo, y nada más | O contesta por los demás |
| Un encargo que depende de otro (`usesPrevious`) | La pregunta y lo averiguado, **no** la frase del plan | El coordinador la escribió antes de que se averiguara nada, y rellenó el hueco con algo inventado |

El tercero son las **preguntas encadenadas**: «¿Cuántos seccionadores tiene el paquete con más perfiles?».
Primero, perfiles averigua que es EP6; después, seccionamiento cuenta los suyos: 131.

**El redactor** (`Writer`) une lo encontrado, y solo si hay más de un hallazgo. Con uno, lo que haría es
copiarlo: con una lista larga tarda tanto como el especialista, y cada cifra copiada puede salir mal.

---

## Paso 6. El verificador, sin modelo

¿Quién comprueba a un modelo? Otro modelo se equivoca igual. `FactCheck` es Java: saca de la respuesta cada
cifra, PK, vía y código, y lo busca en los datos.

**En qué datos.** En lo que devolvieron las herramientas, no en lo que contaron los especialistas, que también
lo ha escrito un modelo. Por eso devuelven `Result<String>`: trae el texto y, en `toolExecutions()`, los
resultados.

**Lo difícil es no dar avisos falsos.** Un aviso que no es verdad enseña a no mirarlos. Tiene que aceptar
`1.947` por 1947, `62,7` por 62,736, `17+966` por 17966 o `EP 11A` por EP11A. Pero no 63 por 62,7, que
parecería un recuento; ni `EP1` porque aparezca `EP11A`.

Se pasó por 72 respuestas reales de los pasos anteriores, sin llamar al modelo: 65 sin aviso y 7 con él.

| De las 7 | |
|---|---|
| Errores de verdad: un poste inventado y dos JSON sin redactar | 3 |
| Las herramientas habían cambiado desde esa respuesta | 3 |
| Aviso de más («los primeros 10») | 1 |

**Si algo no está,** `Corrector` escribe la respuesta otra vez con los datos delante, y se vuelve a comprobar.
Dos vueltas como mucho. Con errores puestos a propósito, cambió una función falsa por la buena en 6 s y un 9
por el 8 correcto en 17 s. Lo que siga mal sale en `warning`: la respuesta llega, y dice de qué no fiarse.

**Lo que no ve**, y hay que saberlo:
- un dato real en el sitio equivocado, como la función de otro seccionador;
- lo que falta en una lista, o un «no hay ninguno» falso: no hay cifra que buscar;
- una cifra pequeña inventada que coincida con otra de los datos.

Las trampas:
- ⚠️ **En una plantilla Qute, `.raw` y `.safe` existen en cualquier valor** y tapan sin avisar un campo de un
  record que se llame igual. El del record `Review` se llama `unwritten` por eso.
- ⚠️ **Lo que no cabe en el contexto, Ollama lo recorta sin avisar** (`num-ctx: 16384`). Con más de 30.000
  caracteres de datos no se corrige: se avisa (`Review.MAX_DATA`).
- **A veces un especialista repite el JSON de su herramienta** en vez de contestar. El corrector lo copiaba
  otra vez; ahora ese caso va al redactor.

📂 `FactCheckTest` es la mejor explicación: qué se da por bueno y qué no.

**Pruébalo.** Añade a `FactCheckTest` una forma de escribir una cifra que uses tú. ¿Pasa?

---

## Paso 7. Preguntas de seguimiento

«¿Y en la 2?» no se entiende sola. Dar la conversación a todos los agentes traería otra vez el problema del
paso 5, así que solo la ve uno: `Interpreter` escribe la pregunta completa, y los demás no saben que hay
conversación.

| Escribes | Entiende | Contesta |
|---|---|---|
| ¿Cuántos perfiles tiene la TRACK 1 de EP11A? | Lo mismo | 201 |
| ¿y en la 2? | ¿Cuántos perfiles tiene la TRACK 2 de EP11A? | 201 |
| ¿y seccionadores? | ¿Cuántos seccionadores tiene la TRACK 2 de EP11A? | 9 |

- **Si tu pregunta se entendía sola, va la tuya**, no la que ha escrito el modelo (`Settle`).
- **Lo que ha entendido sale en la respuesta** (`question`). Si no es lo que querías preguntar, la respuesta
  tampoco lo es, y sin verlo no lo sabrías.
- **`InterpretationGuardrail`** pide otra si añade un número que nadie ha dicho, si sigue a medias, si se deja
  el paquete o si cambia «cuáles» por «cuántos».
- **Recordar más era peor.** Con las cinco últimas preguntas, a «¿y seccionadores?» contestaba por la TRACK 1,
  la primera que se nombró. `Conversations` guarda solo la última, y basta porque se guarda completa.
- **A un «gracias» repetía la pregunta anterior.** No pasa por el intérprete: lo decide una expresión regular.

En la última medición entendió 24 de 26, entre ellas las 10 que no se habían usado para ajustarlo. Eso importa:
unas instrucciones ajustadas a unas preguntas aciertan esas preguntas.

La clave de cada conversación lleva el usuario, como en la fase 8: con el id de otro, empiezas una nueva.

---

## Paso 8. Que un fallo no lo tire todo

### Dónde va cada anotación

| Anotación | Dónde | Por qué ahí |
|---|---|---|
| `@Bulkhead` | `TeamGate.run`, la puerta | Cuenta preguntas. En cada agente, otra pregunta podría colarse entre dos pasos y dejar a la primera a medias |
| `@CircuitBreaker` | `TeamGate.run` | Lo mismo: cuenta preguntas que fallan |
| `@Retry` | Cada agente | En la puerta, repetiría lo que ya han hecho los demás |

`TeamGate` es una clase aparte porque las anotaciones actúan al entrar en el bean **desde fuera**: una llamada
entre dos métodos de la misma clase no pasa por ellas.

Las trampas:
- ⚠️ **El flujo envuelve las excepciones**, y `skipOn` mira la clase de la que le llega. Sin sacar la original
  (`TeamGate.unwrap`), un modelo sin descargar abriría el circuito.
- ⚠️ **Lo que está en `skipOn` cuenta como un acierto**, no como si no hubiera pasado. Un test que alternaba dos
  fallos no vigilaba nada: uno tapaba al otro.

### Qué se salva: `@ErrorHandler`

`TeamWorkflow.recover` recibe el fallo de cualquier agente y decide:

| Falla | Qué pasa |
|---|---|
| Un especialista | «No he podido averiguarlo», y siguen los demás. La respuesta lleva aviso |
| El corrector | La respuesta que había, con su aviso |
| El modelo, en un especialista | 503: los demás tampoco podrán |
| El coordinador o el intérprete, tras repetirlo | 422: «escríbela de otra forma». No ha fallado nada; es la pregunta |

**Un especialista que no para.** Si se le pregunta algo que los maestros no tienen, como la altura de un poste,
puede consultar vía por vía sin fin. La extensión corta a las 10 rondas. En 60 encargos reales, 57 se
resolvieron en 4 o menos, y los que pasaron de 7 repetían la misma llamada, así que aquí son 6
(`Specialist.MAX_ROUNDS`).

📂 `TeamGate`, `TeamWorkflow.recover`, `ai/ModelFailures` (la traducción de los fallos, la misma para el
asistente y el equipo).

---

## Paso 9. Los tests

Ninguno llama a un modelo. `ScriptedChatModel` (fase 5) hace de modelo con un guion, y sirve para lo que un
modelo de verdad no hace cuando quieres: equivocarse.

```java
model.answer(request -> plan(assignment(Specialist.SECTIONING, "a")));   // el coordinador
for (int i = 0; i <= Specialist.MAX_ROUNDS; i++) {                       // un especialista que no para
    model.callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}");
}
```

| Test | Qué vigila |
|---|---|
| `QueryToolsTest` | Cada herramienta, y cada constante de los enums: su HQL es texto y el compilador no lo mira |
| `SpecialistsTest` | Lo que recibe un modelo que se equivoca. Igual para los tres |
| `TeamServiceTest` | Quién trabaja, en qué orden, qué ve cada uno, y qué pasa si algo falla |
| `FactCheckTest`, `ReviewTest` | Qué se da por comprobado |
| `ConversationsTest` | Que las conversaciones no se mezclan |
| `TeamApiTest` | Los códigos HTTP, el circuito, y que las trazas no llevan ni la pregunta ni la respuesta |

**Lo que estos tests no saben** es si el modelo reparte o redacta bien. Eso se mide aparte, con el modelo real
y preguntas de respuesta conocida, y se repite al tocar unas instrucciones.

---

## Paso 10. ¿Merece la pena el equipo?

Las mismas ocho preguntas a los dos, con `qwen3:8b` en una máquina de 4 CPU sin tarjeta gráfica, y la respuesta
correcta sacada con SQL. Una pasada de cada una, así que el tiempo es orientativo:

| Pregunta | Correcto | Asistente | Equipo |
|---|---|---|---|
| ¿Cuántos seccionadores hay en EP6? | 131 | ❌ 503, se agota el tiempo (501 s) | ✅ 131 s |
| ¿Cuántos seccionadores tiene el paquete con más perfiles? | EP6, 131 | ❌ 503, se agota el tiempo (388 s) | ✅ 153 s |
| ¿Qué función tiene MOM-03 de EP11A y qué significa? | `LoadB/PP` y su descripción | ❌ «No existe» (39 s) | ✅ 107 s |
| ¿Cuántos postes HEB-260 hay en EP6, y cuántos aisladores? | 196 y 59 | ❌ «No hay información» (39 s) | ✅ 72 s |
| ¿Cuál es el vano más largo de EP11A y en qué perfil está? | 64,2 m, en dos perfiles | ❌ Se lo inventa (143 s) | ✅ Los dos (131 s) |
| ¿Qué significa EMT-2T y en qué paquetes se usa? | 7 paquetes | ➖ Dice que no lo sabe (8 s) | ✅ 61 s |
| ¿Cuántas ménsulas hay en EP5? | 1033 | ✅ **9 s** | ✅ 29 s |
| ¿Qué tiempo hace en Barcelona? | No va de esto | ✅ 6 s | ✅ 3 s |

**¿Los dos 503 son solo lentitud?** Se repitieron con un límite de 30 minutos en vez de 3
(`quarkus.langchain4j.timeout`). Contestó, y mal: 68 seccionadores en EP6 (725 s) y 54 (920 s), cuando son 131.
Su herramienta le da la lista entera, 15.467 tokens que casi llenan el contexto, y la cuenta el modelo. Una
máquina más rápida daría antes la misma clase de respuesta. Es la primera regla del paso 1: cuenta la base de
datos.

**La mayor parte de la diferencia son las herramientas del paso 1**, no el número de agentes. El asistente no
puede contar por tipo de poste, ver un vano ni mirar el catálogo. Con las herramientas nuevas contestaría más de
estas preguntas; cuántas, no se ha medido. Lo que añade el equipo:
- **Reparte**: las preguntas de dos partes, y las encadenadas, donde una parte necesita la otra.
- **Comprueba**: el vano inventado del asistente, y el 68, llegaron sin ningún aviso.
- **Dice lo que ha entendido** y a quién ha preguntado.

Y lo que cuesta: más tiempo en lo sencillo (29 s frente a 9), más llamadas al modelo (más dinero, si es de pago)
y mucho más código que mantener. **Para una pregunta que el asistente ya contesta bien, el equipo sobra.** Un
equipo tiene sentido cuando las preguntas cruzan temas y una respuesta falsa sale cara.

---

## Límites y siguientes pasos

- **Es lento sin tarjeta gráfica.** Son varias llamadas al modelo, una detrás de otra. En un portátil con GPU
  o con Claude (`MTO_AI_PROVIDER=anthropic`) será otra cosa; con el equipo no se ha medido ninguna de las dos.
- **Con Claude, el equipo no se ha probado.** Usa el mismo proveedor que el asistente, así que debería
  funcionar. Los fallos que se cuentan aquí son de un modelo pequeño: otro se equivocará en otras cosas.
- **El asistente y el equipo no comparten límite.** Cada uno tiene su bulkhead, así que una pregunta a cada uno
  puede coincidir en el mismo Ollama.
- **Un seccionador entre dos PK** no se puede buscar: ninguna herramienta lo hace. El reparto es correcto; falta
  la herramienta.
- **Solo recuerda la última pregunta**, y en memoria: se pierde al reiniciar. «¿Y en total?» es ambigua, y la
  entiende como el total de lo anterior.
- **Lo que el verificador no ve** (paso 6).
- **Un modelo distinto por agente.** `@ModelName` lo permite: uno rápido para el plan y otro mejor para
  redactar. No se ha probado aquí.

---

## Fase 9 terminada cuando
- `./mvnw verify` pasa (419 tests), sin Ollama ni clave de Anthropic.
- `POST /api/team` contesta y dice qué ha entendido y a quién ha preguntado.
- «¿y en EP7?» se entiende por la pregunta anterior, y con el usuario de otro empieza de cero.
- Una segunda pregunta a la vez es un 503 `assistant-busy`; con Ollama apagado, `assistant-unavailable`, y al
  insistir, `assistant-paused`.
- Una cifra o un código de la respuesta que no está en los datos consultados sale en `warning`.
- `POST /api/assistant` contesta igual que antes, con sus siete herramientas.

A mano, paso a paso: [probar.md](probar.md#fase-9-un-equipo-de-agentes).
