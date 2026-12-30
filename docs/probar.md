# Probar el módulo, fase a fase

Una pasada completa por todo lo que hace `mto-explorer`, con los maestros reales. Los números de
ejemplo son los de los maestros actuales: si los Excel cambian, cambian ellos.

---

## 0. Preparación

### Requisitos
- Java 21 o superior: `java -version`.
- Docker arrancado: `docker info` no debe dar error. Dev Services levanta PostgreSQL, Redis y Keycloak
  (~750 MB la primera vez).
- `curl` y `jq`. Para la fase 3, `grpcurl` (`brew install grpcurl`, o
  `go install github.com/fullstorydev/grpcurl/cmd/grpcurl@latest`).
- Los dos maestros en una carpeta: `lov-master.xlsx` y `profile-master.xlsx` (en
  `mto-configuration/data`).
- Para la fase 6, nada más: la imagen de Grafana LGTM (~2,9 GB) se descarga sola la primera vez.
- Para la fase 7, Python 3 (para el Ollama falso de `tools/fake_ollama.py`).
- Para las fases 5 y 9, [Ollama](https://ollama.com/download) con un modelo descargado (`ollama pull
  qwen3:8b`), o una clave de API de Anthropic para usar Claude (5.7). Los tests no necesitan ninguno.

### Los tests primero
```bash
./mvnw verify
```
Arranca PostgreSQL y Redis en Docker, pasa todos los tests con los maestros inventados
(`MasterFixtures`) y acaba en `BUILD SUCCESS`. Si esto falla, lo demás no merece la pena.

Un test suelto, o los de una clase: `./mvnw test -Dtest=QualitySnapshotJobTest`.

### Arrancar en Dev Mode
```bash
MTO_DATA_DIR=/ruta/a/mto-configuration/data ./mvnw quarkus:dev
```
En el log, en este orden:
```
Importado lov-master.xlsx: 765 filas en … ms
Importado profile-master.xlsx: 30215 filas en … ms
mto-explorer … started in …s. Listening on: http://localhost:8090
```
- Tarda más la primera vez: descarga las imágenes de PostgreSQL y Redis.
- Sin `MTO_DATA_DIR` arranca igual, pero vacío (y lo dice en el log).
- En la consola de Dev Mode: `r` vuelve a pasar los tests, `s` reinicia y `q` sale. Si cambias una
  clase, se recompila en la siguiente petición, sin reiniciar.

En otra terminal, de aquí en adelante:
```bash
B=localhost:8090
curl -s $B/q/health | jq .status          # "UP"
```

Desde la fase 8, `/api` y el servicio gRPC piden un token. Define también estas dos funciones, desde la
carpeta del proyecto: son `curl -s` y `grpcurl` con el token puesto, y las usan todas las secciones.
```bash
api()  { curl -s -H "Authorization: Bearer $(tools/token.sh ${AS:-alice})" "$@"; }
grpc() { grpcurl -plaintext -H "authorization: Bearer $(tools/token.sh ${AS:-alice})" "$@"; }

api $B/api/eps | jq length                 # 12, como alice (administradora)
AS=bob api $B/api/eps | jq length          # 12, como bob (solo lee y pregunta)
```
Piden un token en cada llamada, así que no caduca a mitad (dura 10 minutos). Quién puede qué, en la
[fase 8](#fase-8-seguridad-oidc-con-keycloak).

Para curiosear en las bases de datos de Dev Services (los nombres cambian en cada arranque):
```bash
docker ps --format '{{.Names}}  {{.Image}}'
docker exec -it <contenedor-postgres> psql -U quarkus -d quarkus      # \dt, select …
docker exec -it <contenedor-redis> redis-cli --scan --pattern 'mto-explorer:*'
```

Interfaces web:
- Swagger UI: <http://localhost:8090/q/swagger-ui>: todos los endpoints REST, con un botón para
  probarlos. Antes, *Authorize* y pega ahí la salida de `tools/token.sh alice`.
- Dev UI: <http://localhost:8090/q/dev-ui>: configuración, Flyway, cachés, gRPC, Scheduler,
  LangChain4j y Grafana.
- Grafana (fase 6): el puerto cambia en cada arranque; ver 6.1.

---

## Fase 1. Importación y API REST

### 1.1 Qué se ha cargado
```bash
api $B/api/loads | jq
```
Un objeto por fichero, con `lastModified`, `sizeBytes`, `loadedAt`, `rows` y `durationMs`.

### 1.2 Recargar
```bash
api -X POST "$B/api/loads?force=false" | jq -c '.[] | {file,status}'   # UNCHANGED los dos
api -X POST  $B/api/loads              | jq -c '.[] | {file,status,rows}'  # LOADED los dos
```
Sin `force=false`, se recarga aunque el Excel no haya cambiado.

### 1.3 Paquetes, estaciones y vías
```bash
api $B/api/eps | jq '.[0]'                     # EP11A, con fechas y longitud
api $B/api/eps/EP11A | jq
api $B/api/eps/EP11A/stations | jq -c '.[]'    # MOM, PMO
api $B/api/eps/EP11A/tracks | jq -c '.[0]'     # TRACK 1, con sus estaciones en orden
api $B/api/eps/overview | jq -c '.[0]'         # {"code":"EP11A",…,"tracks":6,"profiles":617}
```

### 1.4 Perfiles: búsqueda, paginación y filtros
```bash
api "$B/api/profiles?ep=EP11A&track=TRACK%201&size=2" | jq           # total 201, page 0, 2 items
api "$B/api/profiles?ep=EP11A&track=TRACK%201&page=1&size=2" | jq -c '.items[].order'   # 3, 4
api "$B/api/profiles?ep=EP11A&track=TRACK%201&kpFrom=17%2B900&kpTo=18%2B100" | jq .total  # 2
api "$B/api/profiles?ep=EP11A&track=TRACK%201&kpFrom=17900&kpTo=18100" | jq .total         # 2, en metros
api "$B/api/profiles?ep=RUBI&toReview=true&size=1" | jq .total        # 19
```
⚠️ En una URL el `+` del PK se escribe `%2B`: un `+` a secas es un espacio.

### 1.5 La ficha de un perfil
```bash
api "$B/api/profiles/EP11A/TRACK%201/3" | jq
```
`17-1.22`, PK `17+967`, con sus 2 ménsulas (`cantilevers`) y sus seccionadores (`disconnectors`).

### 1.6 Catálogos (LOV)
```bash
api $B/api/lovs/entities | jq -c '.[0:3]'               # familias, con códigos y por revisar
api "$B/api/lovs?entity=Anchorage&size=2" | jq          # total 31
api "$B/api/lovs?q=steel" | jq .total                   # busca en código y descripciones, sin mayúsculas
```

### 1.7 Seccionamiento
```bash
api "$B/api/sectioning/disconnectors?ep=EP11A" | jq 'length'                 # 26
api "$B/api/sectioning/disconnectors?ep=EP11A&station=MOM" | jq -c '.[0] | {name,poleTrack,poleOrder,poleKpText}'
api "$B/api/sectioning/section-insulators?ep=EP11A" | jq '.[0]'             # SI W1-W2, con sus dos agujas y la tangente "1:12"
```

### 1.8 Calidad
```bash
api $B/api/quality | jq -c '.[]'              # una línea por paquete
api $B/api/quality/EP11A | jq -c              # 617 perfiles, 0 por revisar, 774 ménsulas, 6 por revisar
api $B/api/quality/unrecognized | jq length   # valores que el generador no supo convertir (hoy 0)
```

### 1.9 Errores (problem+json)
```bash
api "$B/api/profiles/EP11A/TRACK%201/9999" | jq    # 404, /problems/not-found
api "$B/api/profiles?ep=EP11A&kpFrom=xx" | jq      # 400, PK no válido
api "$B/api/profiles?size=1" | jq                  # 400, violations: ep must not be blank
api "$B/api/profiles?ep=EP11A&size=9999" | jq      # 400, size fuera de rango
```
Todos llevan `type`, `title`, `status`, `detail`, `instance` y `timestamp`.

**Tests de la fase:** `KpTest`, `MasterWorkbookTest`, `*MasterReaderTest`, `ProfileRepositoryTest`,
`MasterImportServiceTest`, `MissingDataDirTest`, `ExplorerApiTest`, `SectioningApiTest`,
`ProblemDetailsTest`.

---

## Fase 2. Caché en Redis y avisos en directo (SSE)

### 2.1 La caché se llena
```bash
api $B/api/quality > /dev/null
api $B/api/quality/EP11A > /dev/null
api $B/api/eps/overview > /dev/null
api $B/api/lovs/entities > /dev/null
docker exec <contenedor-redis> redis-cli --scan --pattern 'mto-explorer:*'
```
```
mto-explorer:quality:default-cache-key
mto-explorer:quality-by-ep:EP11A
mto-explorer:ep-overview:default-cache-key
mto-explorer:lov-families:default-cache-key
```
`docker exec <contenedor-redis> redis-cli get mto-explorer:quality-by-ep:EP11A` enseña el JSON
guardado.

### 2.2 La segunda vez sale de Redis
```bash
T=$(tools/token.sh alice)
time curl -s -H "Authorization: Bearer $T" $B/api/eps/overview > /dev/null     # repítelo: la segunda es mucho más rápida
```

### 2.3 Al importar se vacía
```bash
api -X POST $B/api/loads > /dev/null
docker exec <contenedor-redis> redis-cli --scan --pattern 'mto-explorer:*' | wc -l    # 0
```
Con `force=false` (nada cambia) no se vacía nada.

### 2.4 Importaciones en directo
Terminal A:
```bash
api -N $B/api/loads/events
```
Recibe `event:connected` al momento y un `: ping` cada 25 s.

Terminal B:
```bash
api -X POST $B/api/loads > /dev/null
```
Terminal A recibe dos `event:import`: `LOV` y `PROFILE`, los dos en `LOADED`, con filas y duración.
Prueba también `api -X POST "$B/api/loads?force=false"`: no llega nada, porque no se ha cargado
nada.

### 2.5 Streaming de perfiles (NDJSON)
```bash
api -N "$B/api/profiles/stream?ep=EP11A" | head -3
api -N "$B/api/profiles/stream?ep=EP11A" | wc -l      # 617, uno por línea
```

**Tests de la fase:** `CacheBehaviourTest`, `CacheNamesTest`, `ImportFeedTest`,
`ImportEventsSseTest`, `ProfileStreamTest`.

---

## Fase 3. gRPC

```bash
S=mto.explorer.v1.Infrastructure
grpcurl -plaintext localhost:8090 list                 # grpc.health.v1.Health y mto.explorer.v1.Infrastructure
grpcurl -plaintext localhost:8090 describe $S          # los cinco rpc
grpcurl -plaintext localhost:8090 describe mto.explorer.v1.ProfileInfo
```

### 3.1 Unarias
```bash
grpc -d '{"code":"EP11A"}' localhost:8090 $S/GetExecutionPackage
# {"code":"EP11A","name":"EP11A","enabled":true,"tracks":"6","profiles":"617"}
grpc -d '{"ep":"EP11A","track":"TRACK 1","order":3}' localhost:8090 $S/GetProfile
```
`"6"` entre comillas: los `int64` salen como texto en JSON. Es lo normal.

### 3.2 Errores como `Status`
```bash
grpc -d '{"code":"NOPE"}' localhost:8090 $S/GetExecutionPackage   # NotFound: No existe el paquete NOPE
grpc -d '{"ep":"EP11A","order":3}' localhost:8090 $S/GetProfile    # InvalidArgument: track es obligatorio
```

### 3.3 Streaming del servidor
```bash
grpc -d '{"ep":"EP11A","track":"TRACK 1","kpFrom":"17+900","kpTo":"18+100"}' \
  localhost:8090 $S/StreamProfiles                     # 2 perfiles
```

### 3.4 Bidireccional
```bash
grpc -d '{"ep":"EP11A","track":"TRACK 1","order":1} {"ep":"EP11A","track":"TRACK 1","order":9999}' \
  localhost:8090 $S/LookupProfiles
```
Dos respuestas en el orden de las claves: la primera con `profile` y la segunda con `error`. El stream
no se corta.

### 3.5 Importaciones en directo por gRPC
Terminal A: `grpc -d '{}' localhost:8090 $S/WatchImports`. Terminal B:
`api -X POST $B/api/loads`. A recibe dos `ImportNotice`. Corta A con Ctrl+C.

### 3.6 El interceptor
En el log de Dev Mode, una línea por llamada:
```
gRPC mto.explorer.v1.Infrastructure/StreamProfiles: OK, 2 mensajes en 11 ms
gRPC mto.explorer.v1.Infrastructure/GetProfile: INVALID_ARGUMENT, 0 mensajes en 1 ms
gRPC mto.explorer.v1.Infrastructure/WatchImports: cancelada por el cliente tras 15008 ms
```

La tarjeta gRPC de la Dev UI tiene un formulario por método, pero no dónde poner el token: desde la fase 8,
usa `grpc`.

**Tests de la fase:** `InfrastructureGrpcServiceTest`, `GrpcExceptionMapperTest`, `ProtoMapperTest`.

---

## Fase 4. Tareas programadas

### 4.1 Las tareas
```bash
api $B/api/jobs | jq
```
- `master-watch`: `nextRun` dentro de 30 s como mucho. `lastRun` es null hasta su primera
  ejecución, un minuto después de arrancar.
- `quality-snapshot`: `nextRun` es mañana a las `05:00:00Z` (las 6:00 de Madrid en invierno;
  `04:00:00Z` en verano).

```bash
api $B/api/jobs/master-watch | jq
api $B/api/jobs/nope | jq                   # 404 problem+json: No existe la tarea nope
```

### 4.2 El vigilante
Terminal A: `api -N $B/api/loads/events`. Terminal B:
```bash
touch /ruta/a/mto-configuration/data/lov-master.xlsx      # o guárdalo desde Excel
```
En menos de 30 s:
- En el log aparece `Vigilante: recargados [lov-master.xlsx]` (hilo `vert.x-worker-thread-…`).
- Terminal A recibe dos `import`: `LOV` en `LOADED` y `PROFILE` en `UNCHANGED`.
- `api $B/api/jobs/master-watch | jq .lastRun` da `SUCCEEDED` con la hora.

Si no tocas nada, el vigilante sigue pasando cada 30 s, pero no sale nada en el SSE ni en el log.

### 4.3 Pausar y reanudar
```bash
api -X POST $B/api/jobs/master-watch/pause | jq -c '{paused,nextRun}'    # {"paused":true,"nextRun":null}
touch /ruta/a/mto-configuration/data/lov-master.xlsx
# espera un minuto: no se recarga nada
api -X POST $B/api/jobs/master-watch/resume | jq -c '{paused,nextRun}'
# en menos de 30 s: "Vigilante: recargados [lov-master.xlsx]"
```
Justo después de `resume`, `nextRun` puede enseñar una hora ya pasada; se corrige en la siguiente
ejecución. Una pausa no sobrevive a un reinicio.

### 4.4 La foto de calidad
```bash
api -X POST $B/api/quality/snapshots | jq length          # 12, una por paquete
api $B/api/quality/EP11A/history | jq                     # una foto, la de hoy
api -X POST $B/api/quality/snapshots > /dev/null
api $B/api/quality/EP11A/history | jq length              # sigue en 1: sustituye la de hoy
api "$B/api/quality/EP11A/history?days=0" | jq .status    # 400 (1 a 366)
api $B/api/quality/EP99/history                           # []
```
En la base de datos:
```bash
docker exec <contenedor-postgres> psql -U quarkus -d quarkus \
  -c 'select snapshot_date, ep, profiles, cantilevers_to_review from quality_snapshot order by ep'
```
Para ver la tarea programada de verdad sin esperar a las 6:00, arranca con otro cron:
```bash
MTO_DATA_DIR=… ./mvnw quarkus:dev -Dmto.jobs.quality-cron="0 */2 * * * ?"     # cada 2 minutos
```
En el log: `Foto de calidad: 12 paquetes`, en un hilo `vert.x-eventloop-thread-…`: la tarea
reactiva corre en el event loop.
Si la primera cae mientras el arranque todavía importa, verás `WARN Foto de calidad: no hay datos
importados, no se guarda nada`: no toca la foto que ya hubiera.

### 4.5 Otras configuraciones
```bash
./mvnw quarkus:dev -Dmto.jobs.watch-every=off      # sin vigilante: no sale en /api/jobs
./mvnw quarkus:dev                                 # sin MTO_DATA_DIR: el vigilante se salta (SKIPPED en lastRun)
```

### 4.6 Dev UI
<http://localhost:8090/q/dev-ui> → *Scheduler*: las dos tareas, con botones para ejecutarlas ya y
para pausarlas.

**Tests de la fase:** `MasterWatchJobTest`, `QualitySnapshotJobTest`, `QualityHistoryServiceTest`,
`DataDirMissingTest`,
`JobMonitorTest`, `QualityHistoryApiTest`, `JobApiTest`.

---

## Fase 5. Asistente (LangChain4j + Ollama o Claude)

La guía, con el porqué de cada pieza: [fase-5.md](fase-5.md). Por defecto contesta Ollama, en tu
máquina (5.1). Si no puedes instalarlo, salta a 5.7 para usar Claude: el resto de la sección vale
igual.

### 5.1 Ollama
```bash
ollama pull qwen3:8b                                   # una vez; o qwen3:4b si la máquina va justa
curl -s localhost:11434/api/tags | jq '.models[].name'  # "qwen3:8b"
```
En Windows, Ollama se queda en la bandeja del sistema. Con otro modelo, arranca con
`MTO_AI_MODEL=qwen3:4b` (en IntelliJ, en las variables de entorno, junto a `MTO_DATA_DIR`).

### 5.2 Preguntar
```bash
ask() { api -X POST $B/api/assistant -H 'Content-Type: application/json' -d "$1" | jq; }

ask '{"question":"¿Qué paquetes hay y cuántos perfiles tiene cada uno?"}'
```
```json
{ "conversation": "3f2c…", "answer": "Hay 12 paquetes: …" }
```
- La primera pregunta tarda más: Ollama carga el modelo en memoria. En CPU, una respuesta con
  herramientas puede tardar de 10 a 60 s.
- `conversation` es el id de la conversación: con él, el asistente recuerda lo hablado.

Más preguntas, y con qué comprobarlas:

| Pregunta | El asistente usa | Compruébalo con |
|---|---|---|
| ¿Qué vías tiene EP6? | `tracks` | `api $B/api/eps/EP6/tracks \| jq '.[].name'` |
| ¿Cuántos perfiles tiene la TRACK 1 de EP11A? | `profiles` | `api "$B/api/profiles?ep=EP11A&track=TRACK%201&size=1" \| jq .total` (201) |
| Dame la ficha del perfil 3 de la TRACK 1 de EP11A | `profile` | `api "$B/api/profiles/EP11A/TRACK%201/3" \| jq` |
| ¿Qué queda por revisar en EP11A? | `quality` | `api $B/api/quality/EP11A \| jq` |
| ¿Qué perfiles de EP11A entre el PK 1+000 y el 2+000 están por revisar? | `profiles` con `kpFrom`, `kpTo` y `toReview` | `api "$B/api/profiles?ep=EP11A&kpFrom=1%2B000&kpTo=2%2B000&toReview=true" \| jq .total` |
| ¿Cuántos seccionadores tiene EP11A? | `disconnectors` | `api "$B/api/sectioning/disconnectors?ep=EP11A" \| jq length` (26) |
| ¿Qué aisladores de sección hay en EP11A y de qué tipo son? | `sectionInsulators` | `api "$B/api/sectioning/section-insulators?ep=EP11A" \| jq length` (11, todos `TRACK_CONNECTION`) |
| ¿Y la TRACK 1 de EP6? | `tracks` y luego `profiles` | En EP6 no hay «TRACK 1» a secas: tiene que buscar el nombre (`TRACK 1 RISHPON-HERZLIYA`) o decir que no existe |
| ¿Qué tal está EP99? | `quality` | Tiene que decir que no existe, no inventárselo |

### 5.3 Una conversación
```bash
C=$(api -X POST $B/api/assistant -H 'Content-Type: application/json' \
      -d '{"question":"¿Cuántos seccionadores tiene EP11A?"}' | jq -r .conversation)
ask "{\"conversation\":\"$C\",\"question\":\"¿Cuáles de ellos unen dos vías?\"}"     # 4
api -i -X DELETE $B/api/assistant/$C                                                 # 204
ask "{\"conversation\":\"$C\",\"question\":\"¿Y de esos cuántos están abiertos?\"}"   # ya no sabe de qué hablas
```
Para comprobar los 4: `api "$B/api/sectioning/disconnectors?ep=EP11A" | jq '[.[] | select(.connectedTrack)] | length'`.

### 5.4 Ver qué hace el modelo
En `application.yml`, `log-requests: true` y `log-responses: true` (en Dev Mode se aplica en la
siguiente petición). En el log sale cada llamada a Ollama:
- La petición lleva el mensaje de sistema, la memoria y las 7 herramientas en JSON Schema.
- Una respuesta con `tool_calls` es el modelo pidiendo una herramienta, con sus argumentos.
- La siguiente petición lleva el resultado (`"role" : "tool"`).

Una pregunta con dos herramientas son tres llamadas.

### 5.5 Errores
```bash
ask '{"question":" "}'                       # 400 /problems/validation
# Cierra Ollama (bandeja del sistema → Quit) y:
ask '{"question":"hola"}'                    # 503 /problems/assistant-unavailable: "… Connection refused …"
# Con un modelo que no tienes:
#   MTO_AI_MODEL=noexiste:1b ./mvnw quarkus:dev
ask '{"question":"hola"}'                    # 503: "… model "noexiste:1b" not found … ollama pull noexiste:1b"
```
Si preguntas por un perfil que no existe, la respuesta es 200: el «No existe el perfil …» vuelve al
modelo, que te lo cuenta. En el log no sale ningún ERROR (`MasterAssistant.toolFailed`).

### 5.6 Dev UI
<http://localhost:8090/q/dev-ui>, tarjeta *LangChain4j*:
- *AI Services*: `MasterAssistant` con sus herramientas.
- *Tools*: las 7 herramientas con su descripción, que es lo que ve el modelo.
- *Chat*: hablar con el modelo desde el navegador. Marca *Show tool-related messages* para ver las
  llamadas a herramientas.

### 5.7 Con Claude en vez de Ollama
⚠️ Lo que devuelven las herramientas (vías, estaciones, PK, seccionadores…) sale de tu máquina hacia
Anthropic. Antes, comprueba que puedes mandar esos datos fuera ([fase-5.md](fase-5.md), paso 8).

1. Saca una clave de API en <https://console.anthropic.com>. La suscripción de claude.ai no sirve:
   la API se factura aparte, por uso.
2. Comprueba que tu red deja salir a Anthropic. Con una clave mala basta para ver que hay red:
   ```bash
   curl -s https://api.anthropic.com/v1/messages -H 'x-api-key: mala' \
     -H 'anthropic-version: 2023-06-01' -H 'content-type: application/json' -d '{}' | jq .error.type
   # "authentication_error": hay red. Un error de conexión o de proxy: no la hay.
   ```
3. En IntelliJ, en las variables de entorno de la configuración de arranque (o en `.env`):
   ```
   MTO_AI_PROVIDER=anthropic
   ANTHROPIC_API_KEY=sk-ant-...
   ```
4. Arranca (o reinicia: el proveedor solo se lee al arrancar). En el log:
   `WARN … Asistente: anthropic, modelo claude-haiku-5-5. Lo que devuelven las herramientas sale de esta máquina`.
5. Repite 5.2–5.4. Las respuestas tienen que dar los mismos números, en 2–5 s en lugar de decenas.
   Para ver lo que se manda: `quarkus.langchain4j.anthropic.chat-model.log-requests: true`.
6. Errores:
   ```bash
   # Con ANTHROPIC_API_KEY=mala, o sin ella:
   ask '{"question":"hola"}'      # 503: "(anthropic, modelo claude-haiku-5-5): … invalid x-api-key … Comprueba la clave (ANTHROPIC_API_KEY)…"
   ```
7. Otro modelo: `MTO_CLAUDE_MODEL=claude-sonnet-5-5`. Volver a Ollama: quita `MTO_AI_PROVIDER` y
   reinicia.

**Tests de la fase:** `MasterToolsTest`, `QueryToolsTest`, `AssistantApiTest`, `MasterAssistantTest`,
`AssistantServiceTest`, `AssistantWithClaudeTest`. Ninguno necesita Ollama ni una clave de Anthropic:
`ScriptedChatModel` hace de modelo.

---

## Fase 6. Observabilidad (OpenTelemetry y Grafana)

La guía, con el porqué de cada pieza: [fase-6.md](fase-6.md). Todo esto es en Dev Mode: el contenedor
de Grafana solo existe en `quarkus:dev`.

### 6.1 Grafana
Al arrancar, Quarkus levanta un contenedor más, `grafana/otel-lgtm`. La URL:
```bash
grep -o 'http://localhost:[0-9]*/ (where port [0-9]* maps to container port 3000)' <log>  # o la Dev UI
docker ps --format '{{.Names}}  {{.Image}}  {{.Ports}}' | grep lgtm                      # el puerto que va al 3000
```
Entra con `admin` / `admin`. Guárdala para lo que sigue: `G=http://localhost:<puerto>`.

### 6.2 El traceId en el log
Las líneas de la importación del arranque llevan el id de su traza, y las dos el mismo:
```
… INFO  traceId=df03…092e4c [com.ale.mto.imp.MasterImportService] (vert.x-worker-thread-1) Importado lov-master.xlsx: 765 filas en … ms
… INFO  traceId=df03…092e4c [com.ale.mto.imp.MasterImportService] (vert.x-worker-thread-1) Importado profile-master.xlsx: 30215 filas en … ms
```
Las que no salen de una petición, una tarea o la importación van con `traceId=` vacío.

### 6.3 La traza de una importación
1. Grafana → *Explore* → origen **Tempo** → *TraceQL*. Pega el `traceId` de 6.2 y ejecuta.
2. Tiene que salir:
   ```
   MasterImportService.importIfChanged
   ├─ import LOV       (mto.file, mto.import.status=LOADED, mto.import.rows=765)
   ├─ import PROFILE   (… mto.import.rows=30215, con el evento «Excel leído»)
   └─ unas pocas llamadas a Redis (vaciar la caché)
   ```
   Sin ningún `INSERT` debajo de los `import …`: los descarta `ImportSampler`.
3. Fuerza otra y compara la duración del span con la de la tabla:
   ```bash
   api -X POST $B/api/loads | jq '.[] | {master, durationMs}'
   ```
   Busca `{ name = "import PROFILE" }` en Tempo: la duración del span y `durationMs` tienen que ser
   casi iguales (se diferencian en el registro de la carga, unos ms). La de esta traza cuelga de
   `POST /api/loads`.

Más búsquedas (TraceQL):
```
{ span.mto.master = "PROFILE" }                     # todas las importaciones de perfiles
{ kind = server && duration > 1s }                  # peticiones lentas
{ resource.service.name = "mto-explorer" && status = error }
```

### 6.4 La caché, vista en una traza
```bash
api $B/api/quality/EP11A > /dev/null; api $B/api/quality/EP11A > /dev/null
```
En Tempo, `{ name = "GET /api/quality/{ep}" }`. La primera tiene un `get` de Redis, varios `SELECT` y
un `set`. La segunda, solo el `get`.

### 6.5 El panel
Grafana → *Dashboards* → **mto-explorer**. Para que tenga algo que enseñar:
```bash
for i in $(seq 1 30); do api "$B/api/profiles?ep=EP11A&size=5" > /dev/null; api $B/api/eps > /dev/null; done
api "$B/api/profiles/EP11A/TRACK%201/9999" > /dev/null   # un 404, para «Respuestas de error»
api -X POST $B/api/loads > /dev/null              # una carga más
```
Espera unos 20 s (las métricas salen cada 10 s) y pon el rango en *Last 15 minutes*:
- *Peticiones*: las rutas con su plantilla (`/api/profiles`, `/api/eps`), no cada URL.
- *Importación*: filas (765 y 30215), cargas y duración media por maestro.
- *Asistente*: vacío hasta que preguntes algo (6.6).

### 6.6 La traza de una pregunta
Con Ollama (o Claude) funcionando, pregunta algo que use una herramienta (5.2):
```bash
ask '{"question":"¿Qué queda por revisar en EP11A?"}'
```
En Tempo, `{ span.gen_ai.tool.name = "quality" }`:
```
POST /api/assistant
└─ langchain4j.aiservices.MasterAssistant.chat
   ├─ completion qwen3:8b        (gen_ai.usage.input_tokens, …; termina en TOOL_EXECUTION)
   ├─ langchain4j.tools.quality  (Redis y SELECT debajo)
   └─ completion qwen3:8b        (termina en STOP)
```
Ningún span lleva la pregunta, la respuesta ni lo que devuelve la herramienta
(`quarkus.langchain4j.tracing.*`). En el panel, la fila *Asistente* ya tiene preguntas, tokens y la
herramienta `quality`.

### 6.7 Del log a la traza (Loki)
*Explore* → origen **Loki** → `{service_name="mto-explorer"} |= "Importado"`. Despliega una línea: tiene
`trace_id`, y un botón que abre esa traza en Tempo.

### 6.8 Recargas en caliente
Cambia cualquier clase (un texto de log) y haz una petición: la aplicación se recarga. Repite dos
veces más. Tienen que seguir llegando trazas a Grafana (por `shared: false`) y la aplicación no debe
fallar con `ReactiveConnectionPool` (por Quarkus 3.40.2).

**Tests de la fase:** `ImportSamplerTest`, `ImportMetricsTest`, `TelemetryTest`. Ninguno necesita
Grafana: `InMemoryTelemetry` guarda en memoria lo que en dev va al colector.

---

## Fase 7. Tolerancia a fallos (SmallRye Fault Tolerance)

La guía, con lo que se midió y las trampas: [fase-7.md](fase-7.md). Para provocar fallos sin romper
nada se usa un Ollama falso que hace lo que diga un fichero, y que se cambia sin reiniciar.

### 7.1 Preparación
Con el Ollama de verdad parado (ocupa el mismo puerto):
```bash
echo ok > /tmp/modo.txt
python3 tools/fake_ollama.py 11434 /tmp/modo.txt          # en una terminal aparte
MTO_DATA_DIR=… ./mvnw quarkus:dev                           # en otra
```
Cada petición que le llega sale en su consola (`#3 modo=… mensajes=2 …`): así se cuentan las llamadas
al modelo de cada pregunta. Para preguntar viendo el código, el tiempo, `Retry-After` y el `type`
(sustituye a la `ask` de 5.2; el segundo argumento es una etiqueta para las que van a la vez):
```bash
ask() { local f=/tmp/ask${2:-0} r
        r=$(api -D $f.h -o $f.b -w "${2:-} HTTP %{http_code} %{time_total}s" -X POST $B/api/assistant \
              -H 'Content-Type: application/json' -d "{\"question\":\"${1:-hola}\"}")
        echo "$r $(grep -i retry-after $f.h | tr -d '\r') $(jq -r '.type // .answer' $f.b)"; }
```

### 7.2 Un fallo pasajero no llega al usuario
```bash
echo failfirst:2:500 > /tmp/modo.txt; ask
```
`HTTP 200` en ~2 s, y en el falso **3** peticiones: el primer intento son dos (la llamada y el reintento
de LangChain4j) y el segundo, el de `@Retry`, sale bien.

### 7.3 Lo que no se arregla repitiendo, no se repite
```bash
echo 'err:404:model "qwen3:8b" not found, try pulling it first' > /tmp/modo.txt
for i in 1 2 3 4 5; do ask; done
```
Las cinco: `HTTP 503` en milisegundos, `/problems/assistant-unavailable`, con `ollama pull` en el
`detail`. En el falso, **una** petición por pregunta, y el circuito no se abre (`skipOn`): las cinco
llegan al modelo.

### 7.4 El circuito
```bash
# Para el Ollama falso (Ctrl+C) y pregunta varias veces:
for i in 1 2 3 4 5 6; do ask; done
```
Las primeras, `/problems/assistant-unavailable` en ~0,6 s (`Connection refused`). Tras unos fallos, el
circuito se abre y las siguientes son `/problems/assistant-paused` en milisegundos, con
`Retry-After: 30`: ya no llegan al modelo. El número exacto de fallos depende de lo que haya en la
ventana (las 4 últimas llamadas, contando los reintentos).

Arranca otra vez el falso (`echo ok > /tmp/modo.txt` y el comando de 7.1), espera los 30 s y
`ask`: `HTTP 200`. La primera pregunta tras la pausa es la de prueba; ha ido bien y el circuito se ha
cerrado.

Un 429 que no cede también lo abre: `echo 'err:429:saturado' > /tmp/modo.txt; ask` reintenta (cuenta
las peticiones en el falso) y, si con los reintentos la ventana se llena de fallos, acaba en
`assistant-paused` en lugar de `assistant-unavailable`.

### 7.5 Una pregunta a la vez
```bash
echo sleep:5 > /tmp/modo.txt
ask q1 1 & sleep 0.3; ask q2 2 & ask q3 3 & wait
```
```
2 HTTP 503 0.009s Retry-After: 10 /problems/assistant-busy
3 HTTP 503 0.009s Retry-After: 10 /problems/assistant-busy
1 HTTP 200 5.013s Tarde, pero contesto.
```
Las rechazadas no abren el circuito: repite con más preguntas a la vez y después `echo ok >
/tmp/modo.txt; ask`, que da `HTTP 200`. Con más sitio: `MTO_AI_MAX_CONCURRENT=3` al arrancar.

### 7.6 En Grafana
Panel **mto-explorer**, fila **Tolerancia a fallos del asistente (fase 7)**, con el rango en *Last 15
minutes*:
- *Circuito del asistente*: verde (Cerrado), rojo (Abierto) tras 7.4, naranja (Medio abierto) pasados
  los 30 s hasta la pregunta de prueba.
- *Reintentos y circuito*: los reintentos de 7.2, las veces que se abre y las preguntas cortadas.
- *Preguntas a la vez (bulkhead)*: aceptadas, rechazadas (7.5) y en curso.

Las métricas, en *Explore* → Prometheus: `ft_circuitbreaker_state_current`, `ft_retry_retries_total`,
`ft_bulkhead_calls_total`… todas con
`method="com.alejandro.mtoexplorer.ai.MasterAssistant$$QuarkusImpl.chat"`.

En Tempo, `{ name = "langchain4j.aiservices.MasterAssistant.chat" }`: una pregunta reintentada tiene
varios `completion` dentro.

Al acabar: para el Ollama falso y vuelve a arrancar el de verdad.

**Tests de la fase:** `AssistantFaultToleranceTest` (y `AssistantServiceTest`, unitario). Ninguno usa
el Ollama falso: el modelo de los tests es `ScriptedChatModel`, que falla o espera cuando el guion lo
dice.

---

## Fase 8. Seguridad (OIDC con Keycloak)

La guía, con lo que se midió y las trampas: [fase-8.md](fase-8.md). Con la aplicación en Dev Mode y las
funciones `api` y `grpc` de la [preparación](#arrancar-en-dev-mode). Para ver solo el código:
```bash
code() { "$@" -o /dev/null -w '%{http_code}\n'; }          # code curl -s …, code api …
```

### 8.1 Los usuarios
```bash
tools/token.sh alice | cut -d. -f2 | tr '_-' '/+' | base64 -d 2>/dev/null | jq -c '{upn,groups}'
# {"upn":"alice","groups":["admin","user"]}; con bob, solo "user"
```
En la Dev UI, *OpenID Connect* → *Keycloak provider* abre la consola de Keycloak (`admin` / `admin`).

### 8.2 Sin token, o con uno malo
```bash
curl -si $B/api/eps                                          # 401, WWW-Authenticate: Bearer, /problems/unauthenticated
curl -s -H 'Authorization: Bearer a.b.c' $B/api/eps | jq     # 401: "El token no es válido o ha caducado"
code curl -s $B/q/health                                     # 200: /q/* sigue abierto
code curl -s -H 'Authorization: Bearer a.b.c' $B/q/health    # 401: un token malo falla en todas partes
```
Pasados 10 minutos, un token guardado en una variable da el mismo 401: ha caducado.

### 8.3 Quién puede qué
```bash
AS=bob code api $B/api/eps                                   # 200: bob lee
AS=bob api -X POST $B/api/loads | jq                         # 403 /problems/forbidden
AS=bob code api -X POST $B/api/jobs/master-watch/pause       # 403
AS=bob code api -X POST $B/api/quality/snapshots             # 403
code api -X POST "$B/api/loads?force=false"                  # 200: alice sí
```
El vigilante sigue recargando solo (4.2): la seguridad está en la puerta, no en los servicios.

### 8.4 gRPC
```bash
S=mto.explorer.v1.Infrastructure
grpcurl -plaintext -d '{"code":"EP11A"}' localhost:8090 $S/GetExecutionPackage   # Unauthenticated: Hace falta un token…
AS=bob grpc -d '{"code":"EP11A"}' localhost:8090 $S/GetExecutionPackage          # el paquete
```
En el log, la primera es una línea `UNAUTHENTICATED` del interceptor, sin ningún `ERROR`.

### 8.5 La conversación es de quien la empieza
Con el Ollama falso de 7.1 en `ok`, que dice cuántos mensajes le llegan:
```bash
preg() { api -X POST $B/api/assistant -H 'Content-Type: application/json' -d "$1"; }
C=$(preg '{"question":"secreto de alice"}' | jq -r .conversation)                   # mensajes=2
AS=bob preg "{\"conversation\":\"$C\",\"question\":\"¿qué dijo alice?\"}" | jq     # mensajes=2: empieza de cero
AS=bob code api -X DELETE $B/api/assistant/$C                                       # 204, y borra la de bob
preg "{\"conversation\":\"$C\",\"question\":\"¿te acuerdas?\"}" | jq                # mensajes=4: la de alice sigue
```

### 8.6 Swagger UI
<http://localhost:8090/q/swagger-ui> → *Authorize*, pega la salida de `tools/token.sh bob` (sin
`Bearer`) → *Try it out* en `GET /api/eps`: 200. En `POST /api/loads`: 403.

### 8.7 Como en producción
```bash
./mvnw package -DskipTests
java -jar target/quarkus-app/quarkus-run.jar
# no arranca: 'quarkus.oidc.auth-server-url' property must be configured
```
Con `MTO_OIDC_URL=http://localhost:<puerto de Keycloak>/realms/quarkus` (y las `DB_*` y `REDIS_URL` de
los contenedores de Dev Services) arranca y acepta los mismos tokens.

**Tests de la fase:** `SecurityApiTest` y `RealTokensTest` (y `AssistantServiceTest` y
`GrpcExceptionMapperTest`, unitarios). Ninguno arranca Keycloak.

---

## Fase 9. Un equipo de agentes

La guía, con lo que se midió y las trampas: [fase-9.md](fase-9.md). Con Ollama arrancado (5.1) y las funciones
de la [preparación](#arrancar-en-dev-mode). Es más lento que el asistente: sin tarjeta gráfica, de unos 20
segundos a varios minutos por pregunta.
```bash
team() { AS=${AS:-bob} api -X POST $B/api/team -H 'Content-Type: application/json' \
           -d "$(jq -nc --arg q "$1" --arg c "${2:-}" '{question:$q, conversation:$c}')"; }
```

### 9.1 Una pregunta
```bash
team "¿Cuántos seccionadores hay en EP6?" | jq
```
```json
{
  "conversation": "0ae2fa07-…",
  "question": "¿Cuántos seccionadores hay en EP6?",
  "answer": "Hay 131 seccionadores en el paquete EP6.",
  "warning": null,
  "consulted": [{"specialist": "SECTIONING", "task": "¿Cuántos seccionadores hay en EP6?"}]
}
```
El texto cambia de una vez a otra; la cifra, no. Se puede comprobar sin modelo:
`api "$B/api/sectioning/disconnectors?ep=EP6" | jq length`.

### 9.2 Varios especialistas
```bash
team "¿Cuántos postes HEB-260 hay en EP6, y cuántos aisladores?" | jq '{answer,consulted}'
team "¿Cuántos seccionadores tiene el paquete con más perfiles?" | jq '{answer,consulted}'
```
- La primera son dos encargos sueltos, a `PROFILES` y a `SECTIONING`: 196 postes y 59 aisladores.
- La segunda, dos encadenados: primero, qué paquete (EP6); después, sus seccionadores (131).

### 9.3 Preguntas de seguimiento
```bash
C=$(team "¿Cuántos perfiles tiene la TRACK 1 de EP11A?" | jq -r .conversation | tr -d '\r')
team "¿y en la 2?" "$C" | jq '{question,answer}'            # la pregunta, completa: TRACK 2 de EP11A. 201
AS=alice team "¿y en la 2?" "$C" | jq '{question,answer}'   # para alice no hay nada antes: no sabe de qué va
api -X DELETE $B/api/team/$C -o /dev/null -w '%{http_code}\n'                # 204
```
Mira siempre `question`: si no es lo que querías preguntar, la respuesta tampoco lo es.

### 9.4 Lo mismo a los dos
```bash
Q="¿Qué función tiene el seccionador MOM-03 de EP11A y qué significa?"
AS=bob api -X POST $B/api/assistant -H 'Content-Type: application/json' -d "{\"question\":\"$Q\"}" | jq -r .answer
team "$Q" | jq -r .answer
```
La función es `LoadB/PP`. El asistente no puede consultar el catálogo; el equipo, sí.

### 9.5 Los fallos
Con el Ollama falso de 7.1 en lugar del de verdad:
```bash
echo ok > /tmp/modo.txt; team "hola" | jq -c '{status,type,detail}'
# 422 /problems/question-not-understood: contesta un saludo, y eso no es un plan. En el falso, 2 peticiones

echo sleep:5 > /tmp/modo.txt
team "una" > /dev/null & sleep 1; team "otra" | jq -c '{status,type}'; wait
# 503 /problems/assistant-busy, al momento
```
Y parándolo (Ctrl+C):
```bash
for i in 1 2 3 4 5; do team "hola" | jq -c '{status,type}'; done
# primero assistant-unavailable; cuando 3 de las 4 últimas han fallado, assistant-paused
```

### 9.6 Quién puede
```bash
curl -s -X POST $B/api/team -H 'Content-Type: application/json' -d '{"question":"hola"}' | jq .status   # 401
```
Hace falta el rol `user`: alice y bob lo tienen.

### 9.7 En Grafana
En Tempo, `{ name = "POST /api/team" }`: la traza tiene un span por agente con modelo (`Coordinator.plan`,
`SectioningSpecialist.investigate`…) y, dentro, sus herramientas. Se ve quién ha trabajado y cuánto ha tardado
cada uno. La pregunta y la respuesta no están: `quarkus.langchain4j.tracing.include-*` sigue en `false`.

**Tests de la fase:** `TeamServiceTest`, `TeamApiTest`, `SpecialistsTest`, `QueryToolsTest`, `FactCheckTest`,
`ReviewTest`, `ConversationsTest` y `RealTokensTest`. Ninguno llama a un modelo.
