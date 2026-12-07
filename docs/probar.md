# Probar el módulo, fase a fase

Una pasada completa por todo lo que hace `mto-explorer`, con los maestros reales. Los números de
ejemplo son los de los maestros actuales: si los Excel cambian, cambian ellos.

---

## 0. Preparación

### Requisitos
- Java 21 o superior: `java -version`.
- Docker arrancado: `docker info` no debe dar error. Dev Services levanta PostgreSQL y Redis.
- `curl` y `jq`. Para la fase 3, `grpcurl` (`brew install grpcurl`, o
  `go install github.com/fullstorydev/grpcurl/cmd/grpcurl@latest`).
- Los dos maestros en una carpeta: `lov-master.xlsx` y `profile-master.xlsx` (en
  `mto-configuration/data`).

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

Para curiosear en las bases de datos de Dev Services (los nombres cambian en cada arranque):
```bash
docker ps --format '{{.Names}}  {{.Image}}'
docker exec -it <contenedor-postgres> psql -U quarkus -d quarkus      # \dt, select …
docker exec -it <contenedor-redis> redis-cli --scan --pattern 'mto-explorer:*'
```

Interfaces web:
- Swagger UI: <http://localhost:8090/q/swagger-ui>: todos los endpoints REST, con un botón para
  probarlos.
- Dev UI: <http://localhost:8090/q/dev-ui>: configuración, Flyway, cachés, gRPC y Scheduler.

---

## Fase 1. Importación y API REST

### 1.1 Qué se ha cargado
```bash
curl -s $B/api/loads | jq
```
Un objeto por fichero, con `lastModified`, `sizeBytes`, `loadedAt`, `rows` y `durationMs`.

### 1.2 Recargar
```bash
curl -s -X POST "$B/api/loads?force=false" | jq -c '.[] | {file,status}'   # UNCHANGED los dos
curl -s -X POST  $B/api/loads              | jq -c '.[] | {file,status,rows}'  # LOADED los dos
```
Sin `force=false`, se recarga aunque el Excel no haya cambiado.

### 1.3 Paquetes, estaciones y vías
```bash
curl -s $B/api/eps | jq '.[0]'                     # EP11A, con fechas y longitud
curl -s $B/api/eps/EP11A | jq
curl -s $B/api/eps/EP11A/stations | jq -c '.[]'    # MOM, PMO
curl -s $B/api/eps/EP11A/tracks | jq -c '.[0]'     # TRACK 1, con sus estaciones en orden
curl -s $B/api/eps/overview | jq -c '.[0]'         # {"code":"EP11A",…,"tracks":6,"profiles":617}
```

### 1.4 Perfiles: búsqueda, paginación y filtros
```bash
curl -s "$B/api/profiles?ep=EP11A&track=TRACK%201&size=2" | jq           # total 201, page 0, 2 items
curl -s "$B/api/profiles?ep=EP11A&track=TRACK%201&page=1&size=2" | jq -c '.items[].order'   # 3, 4
curl -s "$B/api/profiles?ep=EP11A&track=TRACK%201&kpFrom=17%2B900&kpTo=18%2B100" | jq .total  # 2
curl -s "$B/api/profiles?ep=EP11A&track=TRACK%201&kpFrom=17900&kpTo=18100" | jq .total         # 2, en metros
curl -s "$B/api/profiles?ep=RUBI&toReview=true&size=1" | jq .total        # 19
```
⚠️ En una URL el `+` del PK se escribe `%2B`: un `+` a secas es un espacio.

### 1.5 La ficha de un perfil
```bash
curl -s "$B/api/profiles/EP11A/TRACK%201/3" | jq
```
`17-1.22`, PK `17+967`, con sus 2 ménsulas (`cantilevers`) y sus seccionadores (`disconnectors`).

### 1.6 Catálogos (LOV)
```bash
curl -s $B/api/lovs/entities | jq -c '.[0:3]'               # familias, con códigos y por revisar
curl -s "$B/api/lovs?entity=Anchorage&size=2" | jq          # total 31
curl -s "$B/api/lovs?q=steel" | jq .total                   # busca en código y descripciones, sin mayúsculas
```

### 1.7 Seccionamiento
```bash
curl -s "$B/api/sectioning/disconnectors?ep=EP11A" | jq 'length'                 # 26
curl -s "$B/api/sectioning/disconnectors?ep=EP11A&station=MOM" | jq -c '.[0] | {name,poleTrack,poleOrder,poleKpText}'
curl -s "$B/api/sectioning/section-insulators?ep=EP11A" | jq '.[0]'             # SI W1-W2, con sus dos agujas y la tangente "1:12"
```

### 1.8 Calidad
```bash
curl -s $B/api/quality | jq -c '.[]'              # una línea por paquete
curl -s $B/api/quality/EP11A | jq -c              # 617 perfiles, 0 por revisar, 774 ménsulas, 6 por revisar
curl -s $B/api/quality/unrecognized | jq length   # valores que el generador no supo convertir (hoy 0)
```

### 1.9 Errores (problem+json)
```bash
curl -s "$B/api/profiles/EP11A/TRACK%201/9999" | jq    # 404, /problems/not-found
curl -s "$B/api/profiles?ep=EP11A&kpFrom=xx" | jq      # 400, PK no válido
curl -s "$B/api/profiles?size=1" | jq                  # 400, violations: ep must not be blank
curl -s "$B/api/profiles?ep=EP11A&size=9999" | jq      # 400, size fuera de rango
```
Todos llevan `type`, `title`, `status`, `detail`, `instance` y `timestamp`.

**Tests de la fase:** `KpTest`, `MasterWorkbookTest`, `*MasterReaderTest`, `ProfileRepositoryTest`,
`MasterImportServiceTest`, `MissingDataDirTest`, `ExplorerApiTest`, `SectioningApiTest`,
`ProblemDetailsTest`.

---

## Fase 2. Caché en Redis y avisos en directo (SSE)

### 2.1 La caché se llena
```bash
curl -s $B/api/quality > /dev/null
curl -s $B/api/quality/EP11A > /dev/null
curl -s $B/api/eps/overview > /dev/null
curl -s $B/api/lovs/entities > /dev/null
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
time curl -s $B/api/eps/overview > /dev/null     # repítelo: la segunda es mucho más rápida
```

### 2.3 Al importar se vacía
```bash
curl -s -X POST $B/api/loads > /dev/null
docker exec <contenedor-redis> redis-cli --scan --pattern 'mto-explorer:*' | wc -l    # 0
```
Con `force=false` (nada cambia) no se vacía nada.

### 2.4 Importaciones en directo
Terminal A:
```bash
curl -N $B/api/loads/events
```
Recibe `event:connected` al momento y un `: ping` cada 25 s.

Terminal B:
```bash
curl -s -X POST $B/api/loads > /dev/null
```
Terminal A recibe dos `event:import`: `LOV` y `PROFILE`, los dos en `LOADED`, con filas y duración.
Prueba también `curl -s -X POST "$B/api/loads?force=false"`: no llega nada, porque no se ha cargado
nada.

### 2.5 Streaming de perfiles (NDJSON)
```bash
curl -sN "$B/api/profiles/stream?ep=EP11A" | head -3
curl -sN "$B/api/profiles/stream?ep=EP11A" | wc -l      # 617, uno por línea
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
grpcurl -plaintext -d '{"code":"EP11A"}' localhost:8090 $S/GetExecutionPackage
# {"code":"EP11A","name":"EP11A","enabled":true,"tracks":"6","profiles":"617"}
grpcurl -plaintext -d '{"ep":"EP11A","track":"TRACK 1","order":3}' localhost:8090 $S/GetProfile
```
`"6"` entre comillas: los `int64` salen como texto en JSON. Es lo normal.

### 3.2 Errores como `Status`
```bash
grpcurl -plaintext -d '{"code":"NOPE"}' localhost:8090 $S/GetExecutionPackage   # NotFound: No existe el paquete NOPE
grpcurl -plaintext -d '{"ep":"EP11A","order":3}' localhost:8090 $S/GetProfile    # InvalidArgument: track es obligatorio
```

### 3.3 Streaming del servidor
```bash
grpcurl -plaintext -d '{"ep":"EP11A","track":"TRACK 1","kpFrom":"17+900","kpTo":"18+100"}' \
  localhost:8090 $S/StreamProfiles                     # 2 perfiles
```

### 3.4 Bidireccional
```bash
grpcurl -plaintext -d '{"ep":"EP11A","track":"TRACK 1","order":1} {"ep":"EP11A","track":"TRACK 1","order":9999}' \
  localhost:8090 $S/LookupProfiles
```
Dos respuestas en el orden de las claves: la primera con `profile` y la segunda con `error`. El stream
no se corta.

### 3.5 Importaciones en directo por gRPC
Terminal A: `grpcurl -plaintext -d '{}' localhost:8090 $S/WatchImports`. Terminal B:
`curl -s -X POST $B/api/loads`. A recibe dos `ImportNotice`. Corta A con Ctrl+C.

### 3.6 El interceptor
En el log de Dev Mode, una línea por llamada:
```
gRPC mto.explorer.v1.Infrastructure/StreamProfiles: OK, 2 mensajes en 11 ms
gRPC mto.explorer.v1.Infrastructure/GetProfile: INVALID_ARGUMENT, 0 mensajes en 1 ms
gRPC mto.explorer.v1.Infrastructure/WatchImports: cancelada por el cliente tras 15008 ms
```

También desde la Dev UI: la tarjeta gRPC tiene un formulario por método.

**Tests de la fase:** `InfrastructureGrpcServiceTest`, `GrpcExceptionMapperTest`, `ProtoMapperTest`.

---

## Fase 4. Tareas programadas

### 4.1 Las tareas
```bash
curl -s $B/api/jobs | jq
```
- `master-watch`: `nextRun` dentro de 30 s como mucho. `lastRun` es null hasta su primera
  ejecución, un minuto después de arrancar.
- `quality-snapshot`: `nextRun` es mañana a las `05:00:00Z` (las 6:00 de Madrid en invierno;
  `04:00:00Z` en verano).

```bash
curl -s $B/api/jobs/master-watch | jq
curl -s $B/api/jobs/nope | jq                   # 404 problem+json: No existe la tarea nope
```

### 4.2 El vigilante
Terminal A: `curl -N $B/api/loads/events`. Terminal B:
```bash
touch /ruta/a/mto-configuration/data/lov-master.xlsx      # o guárdalo desde Excel
```
En menos de 30 s:
- En el log aparece `Vigilante: recargados [lov-master.xlsx]` (hilo `vert.x-worker-thread-…`).
- Terminal A recibe dos `import`: `LOV` en `LOADED` y `PROFILE` en `UNCHANGED`.
- `curl -s $B/api/jobs/master-watch | jq .lastRun` da `SUCCEEDED` con la hora.

Si no tocas nada, el vigilante sigue pasando cada 30 s, pero no sale nada en el SSE ni en el log.

### 4.3 Pausar y reanudar
```bash
curl -s -X POST $B/api/jobs/master-watch/pause | jq -c '{paused,nextRun}'    # {"paused":true,"nextRun":null}
touch /ruta/a/mto-configuration/data/lov-master.xlsx
# espera un minuto: no se recarga nada
curl -s -X POST $B/api/jobs/master-watch/resume | jq -c '{paused,nextRun}'
# en menos de 30 s: "Vigilante: recargados [lov-master.xlsx]"
```
Justo después de `resume`, `nextRun` puede enseñar una hora ya pasada; se corrige en la siguiente
ejecución. Una pausa no sobrevive a un reinicio.

### 4.4 La foto de calidad
```bash
curl -s -X POST $B/api/quality/snapshots | jq length          # 12, una por paquete
curl -s $B/api/quality/EP11A/history | jq                     # una foto, la de hoy
curl -s -X POST $B/api/quality/snapshots > /dev/null
curl -s $B/api/quality/EP11A/history | jq length              # sigue en 1: sustituye la de hoy
curl -s "$B/api/quality/EP11A/history?days=0" | jq .status    # 400 (1 a 366)
curl -s $B/api/quality/EP99/history                           # []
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

## Fase 5
Pendiente: el asistente con LangChain4j y Ollama.
