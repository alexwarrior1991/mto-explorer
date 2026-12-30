# Fase 8: seguridad (OIDC con Keycloak)

**Objetivo:** que no cualquiera pueda hacer cualquier cosa. Hoy todo está abierto:
- Cualquiera que llegue al 8090 lee los maestros, que son datos de ingeniería.
- Cualquiera puede **recargarlos** (`POST /api/loads`), **pausar las tareas** (`POST /api/jobs/{id}/pause`)
  o **preguntar al asistente**, que con Claude cuesta dinero en cada pregunta.
- Las conversaciones del asistente no son de nadie: quien conozca el id de una puede seguirla y leer lo
  que se habló (se comprobó, paso 6).

**Qué aprendes:**
- OpenID Connect con `quarkus-oidc` en modo *bearer token*: la aplicación no tiene login. Recibe un token
  y lo valida.
- Dev Services para Keycloak: un servidor de identidad de verdad en Docker, con usuarios y roles, sin
  instalar nada.
- `@Authenticated`, `@RolesAllowed` y `@PermitAll`, y dónde ponerlas (y dónde no).
- Cerrado por defecto: que un endpoint sin anotar no quede abierto por descuido.
- 401 frente a 403, en problem+json, en REST y en gRPC.
- `SecurityIdentity`: saber quién pregunta, y usarlo para que una conversación sea de quien la empieza.
- Tests sin Keycloak: `@TestSecurity`, y tokens de verdad con `OidcWiremockTestResource`.

**Esta fase la escribes tú.** Como en la fase 7, la guía no trae la solución, sino lo que hace falta
saber para escribirla:
- qué hace cada pieza y por qué;
- lo que se midió al prepararla (paso 0);
- las trampas que salieron;
- en cada paso, una tarea (**Tu tarea**) y cómo comprobar que está bien.

Todo lo que aquí se dice que pasa se comprobó con un prototipo sobre este proyecto (Quarkus 3.40.2,
Keycloak 26.8.1). Lo que no se probó lo dice.

La solución de referencia ya está en el código: las anotaciones de `api/` y `grpc/` con los roles de
`Roles`, `ProblemMappers`, `GrpcExceptionMapper`, `AssistantResource` y `AssistantService.memoryId`,
`application.yml`, `SecurityApiTest` y `RealTokensTest`. Si quieres hacer la fase tú, no los mires hasta
terminar cada paso.

📖 <https://quarkus.io/guides/security-oidc-bearer-token-authentication> ·
<https://quarkus.io/guides/security-openid-connect-dev-services> ·
<https://quarkus.io/guides/security-authorize-web-endpoints-reference> ·
<https://quarkus.io/guides/security-testing>

> **¿Y la regla de que el proyecto no depende de Keycloak?** Se refiere al Keycloak de MTO. Este es otro:
> uno propio que Dev Services levanta en Docker al arrancar `quarkus:dev`, como PostgreSQL y Redis, y
> que en los tests ni siquiera arranca (paso 8). `mto-explorer` sigue sin hablar con nada de MTO.

---

## Paso 0. Qué trae OIDC y qué pasa al añadirlo

### Cómo funciona, en corto

```
 curl / Swagger / cliente gRPC                       Keycloak (Dev Services)
        │  1. usuario y contraseña ─────────────────────►  │
        │  ◄──────────────────────────── 2. token (JWT)  │
        │                                                  │
        │  3. Authorization: Bearer <token>                │
        ▼                                                  │
   mto-explorer ── 4. ¿firma válida? ¿caducado? ── (claves públicas del realm, una vez)
        │  5. SecurityIdentity: quién es (upn) y sus roles (groups)
        ▼
   @RolesAllowed decide: 200, 401 o 403
```

- **401 Unauthorized**: no sé quién eres. No hay token, o es falso o está caducado.
- **403 Forbidden**: sé quién eres, y no puedes hacer esto.

La aplicación es un *service* (`quarkus.oidc.application-type`, por defecto): no redirige a ninguna
página de login. El token lo consigue el cliente, y aquí, en desarrollo, lo pide `tools/token.sh`.

### Lo que crea Dev Services

Con la extensión `quarkus-oidc` y sin `quarkus.oidc.auth-server-url`, `quarkus:dev` arranca un Keycloak
en Docker y configura la aplicación para usarlo:

| Qué | Valor |
|---|---|
| Imagen | `quay.io/keycloak/keycloak:26.8.1`, unos 750 MB. Se descarga la primera vez, y arrancarla tarda ~23 s |
| Realm | `quarkus` |
| Cliente | `quarkus-app`, con secreto `secret` |
| Usuarios | `alice` (contraseña `alice`), roles `admin` y `user`; `bob` (contraseña `bob`), rol `user` |
| Token | Dura **10 minutos** |

Un token de alice, decodificado (es un JWT: tres trozos en base64 separados por puntos; `sub`, el puerto
y las fechas cambian en cada arranque):

```json
{
  "iss": "http://localhost:32769/realms/quarkus",
  "sub": "d1c7cc53-cfa1-433f-bc63-609146e44a31",
  "azp": "quarkus-app",
  "scope": "microprofile-jwt",
  "upn": "alice",
  "groups": ["admin", "user"],
  "exp": 1797403590, "iat": 1797402990
}
```

- **El nombre sale de `upn`** y **los roles de `groups`**: es el formato de MicroProfile JWT, que Quarkus
  lee sin configurar nada. Si no hay `groups`, los busca en `realm_access.roles`, donde los suele poner
  Keycloak, y el nombre en `preferred_username`: también se probó, sin configurar nada.
- `iss` lleva el puerto del contenedor, que cambia en cada arranque. Un token de una sesión de
  `quarkus:dev` no vale en la siguiente.

### Lo que se midió con la extensión puesta y nada más

| Petición | Respuesta |
|---|---|
| `GET /api/lovs`, sin token | **200**: la extensión sola no protege nada |
| Con `@Authenticated` en `ExecutionPackageResource`, `GET /api/eps` sin token | 401, **sin cuerpo**, con `WWW-Authenticate: Bearer` |
| Lo mismo, con token de bob | 200 |
| Con `@RolesAllowed("admin")` en `POST /api/loads`: bob | 403, **sin cuerpo** |
| Lo mismo, alice | 200 |
| `GET /api/eps` con un token inventado | 401, cuerpo **texto**: `Token issued to client quarkus-app is not active` |
| `GET /q/health` sin token | 200 |
| `GET /q/health` con un token inventado | **401**: Quarkus mira el token antes que la ruta |

Lo que sale de aquí:
1. **Añadir la extensión no cierra nada.** Lo que no esté anotado sigue abierto (paso 3).
2. **Los 401 y 403 no siguen el contrato de errores del proyecto** (problem+json, fase 1). No pasan por
   `ProblemMappers`, ni siquiera por el mapper de `Exception` (paso 4).

---

## Paso 1. La extensión, Keycloak y un token

```xml
<dependency>
    <groupId>io.quarkus</groupId>
    <artifactId>quarkus-oidc</artifactId>
</dependency>
```

Con eso, `quarkus:dev` levanta Keycloak. En el log:

```
INFO  [io.qua.dev.key.KeycloakDevServicesProcessor] Using Quarkus powered Keycloak distribution
INFO  [io.qua.dev.key.KeycloakDevServicesProcessor] Dev Services for Keycloak started.
```

**Un token desde la terminal:** `tools/token.sh`. Busca el puerto del contenedor con `docker ps` y pide
el token con el usuario y la contraseña (*password grant*, solo para desarrollo):

```bash
T=$(tools/token.sh alice)      # o bob
curl -s -H "Authorization: Bearer $T" localhost:8090/api/eps | jq length
```

**Desde la Dev UI:** *Extensions* → **OpenID Connect** → *Keycloak provider*. Tiene un botón *Log into
Single Page Application* y, arriba, *Keycloak Admin* (la consola de Keycloak, `admin`/`admin`): ahí se
ven el realm, los usuarios y sus roles.

**Tu tarea**
1. Añade la extensión y arranca `quarkus:dev`.
2. Saca un token de alice y otro de bob, y decodifícalos (en <https://jwt.io>, o
   `cut -d. -f2 <<< "$T" | base64 -d`). Busca `upn`, `groups` y `exp`.
3. Comprueba que todo sigue abierto: `curl localhost:8090/api/eps` sin token da 200.

---

## Paso 2. Quién puede qué — `@Authenticated` y `@RolesAllowed`

Tres anotaciones, en una clase (todos sus métodos) o en un método (gana a la de la clase):

| Anotación | Paquete | Deja pasar |
|---|---|---|
| `@PermitAll` | `jakarta.annotation.security` | A cualquiera, también sin token |
| `@Authenticated` | `io.quarkus.security` | A cualquiera con token válido |
| `@RolesAllowed("admin")` | `jakarta.annotation.security` | A quien tenga alguno de esos roles |

**Una propuesta**, con los roles que ya trae Dev Services. Decide tú si te encaja:

| Qué | Endpoints | Quién |
|---|---|---|
| Consultar | Todos los `GET` de `/api/eps`, `/api/profiles`, `/api/lovs`, `/api/quality`, `/api/sectioning`, `/api/jobs`, `/api/loads` y el SSE | Cualquiera con sesión: datos de ingeniería, no públicos |
| Preguntar al asistente | `POST /api/assistant`, `DELETE /api/assistant/{conversation}` | `user` |
| Cambiar cosas | `POST /api/loads`, `POST /api/jobs/{id}/pause` y `/resume`, `POST /api/quality/snapshots` | `admin` |
| gRPC | `InfrastructureGrpcService` (solo lee) | Cualquiera con sesión (paso 5) |
| Lo de Quarkus | `/q/health`, `/q/openapi`, `/q/swagger-ui`, `/q/dev-ui` | Abierto. Las anotaciones no les afectan |

### Dónde: en `api/` y `grpc/`, nunca en los servicios

Las anotaciones van en la **puerta de entrada**: los recursos REST y el servicio gRPC. No en
`service/` ni en `imports/`, y se comprobó por qué. Con `@RolesAllowed("admin")` en
`MasterImportService.importIfChanged`, **la aplicación no arranca**: `StartupImport` falla con
`io.quarkus.security.UnauthorizedException`.

La importación del arranque (`StartupImport`) y el vigilante de la fase 4 (`MasterWatchJob`) llaman al
servicio **sin petición y sin usuario**. Para ellos no hay token: son la propia aplicación.
La seguridad decide quién puede *pedir* algo desde fuera; lo que la aplicación hace por su cuenta no
pasa por ella.

Encaja con las capas (CLAUDE.md): `api/` y `grpc/` son la frontera. Allí se valida lo que entra, y
ahora también quién entra.

**Tu tarea**
1. Decide la tabla (la de arriba u otra) y anota todos los recursos de `api/`.
2. Comprueba con `curl` cada fila: sin token (401), con bob (200 o 403) y con alice (200).

---

## Paso 3. Cerrado por defecto

Con lo del paso 2, un recurso que se te olvide anotar (o uno nuevo, dentro de un año) queda
**abierto**, y no avisa nadie. Mejor al revés: que lo no anotado quede cerrado.

```yaml
quarkus:
  security:
    jaxrs:
      deny-unannotated-endpoints: true
```

Lo que se vio con esto puesto y `LovResource` sin anotar:

| Petición | Antes | Ahora |
|---|---|---|
| `GET /api/lovs` sin token | 200 | 401 |
| `GET /api/lovs` con alice (`admin`) | 200 | **403**: ni el administrador entra en lo que nadie ha decidido |
| `GET /api/loads/events` (SSE, sin anotar) con alice | 200 | 403 |
| `GET /q/health` | 200 | 200: solo afecta a los recursos JAX-RS de la aplicación |

Un efecto más: en `/q/openapi`, los endpoints anotados reciben solos su `security` y sus respuestas
`401` y `403` (paso 7). Los no anotados no reciben nada, aunque estén cerrados. Es otra razón para
anotarlo todo explícitamente.

> **La otra forma**: permisos por ruta en la configuración (`quarkus.http.auth.permission.<nombre>.paths`,
> `.policy`). Sirve para rutas que no son JAX-RS. Aquí todo es JAX-RS, y la anotación al lado del método
> se lee mejor. No se ha probado en este proyecto.

**Lo que no cubre.** Dos descuidos que siguen abiertos:
- Un `POST` nuevo en una clase `@Authenticated`, sin su `@RolesAllowed`: está anotado (por la clase), así
  que cualquiera con sesión puede llamarlo.
- Un `@GrpcService` nuevo sin anotar: el ajuste es solo de JAX-RS.

El primero lo puede vigilar un test que lea `/q/openapi`: el `security` de una operación lleva sus roles
(`[{"token":["admin"]}]`), y vacío si solo pide sesión (`[{"token":[]}]`).

**Tu tarea.** Activa `deny-unannotated-endpoints` y comprueba que no queda ningún `GET` en 403 con
alice: si alguno lo está, te faltaba anotarlo.

---

## Paso 4. 401 y 403 en problem+json

Hoy (paso 0) un 401 o un 403 sale **sin cuerpo**, y el del token inventado, como texto. El resto de
errores del proyecto son problem+json (RFC 9457, `ProblemMappers`).

Las excepciones que lanza Quarkus, todas de `io.quarkus.security`:

| Excepción | Cuándo | Código |
|---|---|---|
| `UnauthorizedException` | No hay token, y el endpoint lo pide | 401 |
| `AuthenticationFailedException` | Hay token, pero no vale: firma, caducidad, emisor | 401 |
| `ForbiddenException` | Hay identidad, pero no el rol | 403 |

Con un `@ServerExceptionMapper` para cada una en `ProblemMappers`, se comprobó que:
- las tres pasan por su mapper y salen como `application/problem+json`;
- la de `AuthenticationFailedException` también, aunque la autenticación ocurre antes de llegar a
  JAX-RS (con la autenticación *proactiva*, que es la de por defecto);
- ⚠️ **el 401 sin token pierde la cabecera `WWW-Authenticate: Bearer`**. La pone el mapper de Quarkus,
  que es justo el que sustituyes, y un 401 tiene que llevarla (RFC 9110, §15.5.2): dice al cliente qué
  esquema se espera. Hay que ponerla a mano. En el del token que no vale ya viene puesta.

**Tu tarea**
1. Los tres mappers, con su `WWW-Authenticate`. ¿Tipos nuevos en `ProblemType` (`unauthenticated`,
   `forbidden`) o el `http` genérico? Decide, como en la fase 7 con `assistant-busy`.
2. **El `detail` no explica por qué falló un token.** «Token issued to client quarkus-app is not
   active» le dice a quien prueba tokens qué ha fallado. Al cliente, algo genérico. El motivo, al log,
   y no como error: un token caducado es lo normal.
3. **Comprueba que no van al mapper de `Exception`.** Ese devolvería un 500. Hoy no pasa: el mapper más
   específico gana.

---

## Paso 5. gRPC

Las mismas anotaciones valen en el `@GrpcService`, porque el servidor gRPC comparte el puerto con HTTP
(`use-separate-server: false`, fase 3) y con él la seguridad. El token va en los **metadatos**, que son
las cabeceras de gRPC:

```bash
grpcurl -plaintext -H "authorization: Bearer $(tools/token.sh bob)" \
  -d '{"code":"EP11A"}' localhost:8090 mto.explorer.v1.Infrastructure/GetExecutionPackage
```

Lo que se vio con `@Authenticated` en `InfrastructureGrpcService`:

| Llamada | Resultado |
|---|---|
| Con token de bob en los metadatos | Contesta |
| Sin token | **`INTERNAL: Ha ocurrido un error inesperado`**, y en el log un `ERROR … Error no controlado en una llamada gRPC: io.quarkus.security.UnauthorizedException` |
| Con un token inventado | `UNAUTHENTICATED`, pero no del servicio: Quarkus responde un 401 de HTTP antes de llegar a gRPC, y el cliente lo traduce |

**La trampa:** `GrpcExceptionMapper` (fase 3) convierte en `INTERNAL` todo lo que no conoce, y no
conoce las excepciones de seguridad. El cliente ve «error del servidor» en lugar de «falta el token», y
el log se llena de errores que no lo son. Es lo mismo que el paso 4, en gRPC.

**Tu tarea**
1. Anota el servicio gRPC.
2. En `GrpcExceptionMapper.toStatus`, los casos que faltan:
   - `UnauthorizedException` y `AuthenticationFailedException` → `UNAUTHENTICATED`;
   - `ForbiddenException` → `PERMISSION_DENIED`.

   Sin pasar por el `LOG.error`.
3. Desde Java (tests), el token se pone con
   `GrpcClientUtils.attachHeaders(client, metadata)`. La clave es `authorization` y el valor
   `Bearer <token>`.

---

## Paso 6. Quién pregunta: la conversación es de quien la empieza

Con el asistente protegido, alice y bob pueden preguntar. Lo que se comprobó con el Ollama falso de la
fase 7:

```bash
# alice empieza una conversación
curl … -H "Authorization: Bearer $ALICE" -d '{"question":"secreto de alice"}'
# → {"conversation":"<id>","answer":"…"}
# bob la sigue con ese id
curl … -H "Authorization: Bearer $BOB" -d '{"conversation":"<id>","question":"¿qué dijo alice?"}'
```

En el Ollama falso:

```
#1 modo=ok mensajes=2 06:37:10   ← alice: sistema + su pregunta
#2 modo=ok mensajes=4 06:37:11   ← bob: sistema + la pregunta de alice + su respuesta + la de bob
```

**Bob ha recibido la conversación de alice.** El id es un UUID aleatorio, difícil de adivinar, pero se
puede filtrar: en un log, en una captura de pantalla o en el historial del navegador. Y bob también
podría borrarla (`DELETE /api/assistant/{id}`).

**Tu tarea**
1. Que la memoria sea de cada usuario. La pista: el `@MemoryId` no tiene por qué ser el id que ve el
   cliente. Puede ser `usuario + id`, y así la de bob y la de alice nunca coinciden, aunque el id sí.
2. ¿Dónde se sabe quién es el usuario? `SecurityIdentity` (`io.quarkus.security.identity`) se inyecta
   como cualquier bean, y `getPrincipal().getName()` da el `upn`. ¿En el recurso o en
   `AssistantService`? `SecurityIdentity` no es HTTP (vale para gRPC y para los tests con
   `@TestSecurity`), así que no rompe la regla de que los servicios no saben de HTTP. Decide y razónalo
   en el javadoc.
3. Bob con el id de alice no debería notar que esa conversación existe: para él es una conversación
   nueva y vacía, no un 403. Un 403 le confirmaría que el id es bueno.

**Extra.** Lo mismo vale para el log: hoy `Importado lov-master.xlsx…` no dice quién pidió la carga.
Un `LOG.infof("Recarga pedida por %s", …)` en el recurso, o el atributo del paso 9, lo cuentan.

---

## Paso 7. Swagger UI y el SSE

### Swagger UI

Para probar desde Swagger con token, el documento OpenAPI tiene que declarar cómo se autentica:

```yaml
quarkus:
  smallrye-openapi:
    security-scheme: jwt          # Authorization: Bearer <token>
    security-scheme-name: token
```

Con eso, `/q/openapi` lleva un `securitySchemes` de tipo `http` / `bearer`. Los endpoints anotados
reciben su `security` y sus respuestas `401` y `403` sin escribir nada más. En Swagger UI aparece el
botón **Authorize**, donde se pega la salida de `tools/token.sh`.

**Lo que no funcionó: `security-scheme: oidc`.** Con
`oidc-open-id-connect-url: ${quarkus.oidc.auth-server-url}/.well-known/openid-configuration`, el
esquema sale **sin URL**. El documento OpenAPI se genera al compilar, y la URL de Dev Services no existe
hasta que arranca el contenedor. Con `jwt` no hace falta ninguna URL.

### El SSE (`/api/loads/events`)

El `EventSource` del navegador **no puede mandar cabeceras**, así que no puede mandar
`Authorization: Bearer`. Desde `curl` sí:

```bash
curl -N -H "Authorization: Bearer $(tools/token.sh bob)" localhost:8090/api/loads/events
```

Para un navegador hay tres salidas, y ninguna es para esta fase:
- una cookie de sesión (la aplicación pasa a ser `web-app`, con login);
- el token en la URL (queda en los logs de todos los proxies: mala idea);
- un `fetch` con `ReadableStream` en lugar de `EventSource`.

Hoy no hay navegador que lo use: con `@Authenticated` y `curl` basta. Apúntalo en el javadoc del
método.

---

## Paso 8. Tests

### El problema: los tests no tienen Keycloak

Con `quarkus-oidc`, Dev Services también levantaría Keycloak en `./mvnw verify`: 750 MB más y ~23 s
por arranque de Quarkus. Y si se apaga sin más (`quarkus.keycloak.devservices.enabled: false`), no
arranca ningún test:

```
io.quarkus.runtime.configuration.ConfigurationException: 'quarkus.oidc.auth-server-url' property must be configured
```

Lo que funcionó, en `%test`:

```yaml
"%test":
  quarkus:
    keycloak:
      devservices:
        enabled: false      # sin Keycloak en los tests
    oidc:
      tenant-enabled: false # y sin validar tokens: la identidad la pone @TestSecurity
```

### `@TestSecurity`: la identidad sin token

Dependencia `io.quarkus:quarkus-test-security` (scope `test`). En la clase o en un método:

```java
@TestSecurity(user = "bob", roles = "user")
```

Quarkus hace como si la petición llegara con ese usuario y esos roles. Se comprobó que:
- sin `@TestSecurity`, `GET /api/eps` da 401 en problem+json;
- con bob, `POST /api/loads` da 403, y `GET /api/eps` 200;
- **también vale para las llamadas gRPC** del test, con el `@GrpcClient` de siempre.

⚠️ **Los 155 tests de ahora.** Cuando cierres los recursos, todos los que llaman a la API darán 401 o
403. Al probarlo, `ExplorerApiTest` tuvo 10 tests en rojo solo por eso, con 403 por endpoints sin anotar. Cada clase de test de API
necesita su `@TestSecurity`; en la clase vale para todos sus métodos.

### Tokens de verdad: `OidcWiremockTestResource`

`@TestSecurity` se salta la validación del token: no prueba la firma, la caducidad ni el 401 de un
token falso. Para eso, `io.quarkus:quarkus-test-oidc-server` (scope `test`) trae un servidor OIDC falso
(WireMock) que firma tokens de verdad. Lo que funcionó:

```java
@QuarkusTest
@TestProfile(RealTokensTest.RealOidc.class)
@WithTestResource(MasterFixturesResource.class)
@WithTestResource(OidcWiremockTestResource.class)
class RealTokensTest {

    public static class RealOidc implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.oidc.tenant-enabled", "true",
                    "quarkus.oidc.auth-server-url", "${keycloak.url}/realms/quarkus/");
        }
    }

    @Test
    void …() {
        String bob = OidcWiremockTestResource.getAccessToken("bob", Set.of("user"));
        given().auth().oauth2(bob).post("/api/loads").then().statusCode(403);
    }
}
```

- `OidcWiremockTestResource` arranca el servidor y publica su dirección en `keycloak.url`.
- `getAccessToken(usuario, roles)` firma un token para él.
- El `@TestProfile` vuelve a encender lo que `%test` apaga. Reinicia Quarkus (como
  `AssistantWithClaudeTest`): una sola clase así basta.

Con esto se comprobaron el 401 en problem+json de un token inventado (con `WWW-Authenticate: Bearer`) y
el token en los metadatos de gRPC (`GrpcClientUtils.attachHeaders`).

### Qué probar

| Caso | Cómo | Esperado |
|---|---|---|
| Sin identidad | Sin `@TestSecurity` | 401 problem+json en un `GET` |
| Rol que no basta | `@TestSecurity(user = "bob", roles = "user")` | 403 problem+json en `POST /api/loads` |
| Rol que basta | `alice`, `admin` | 200 |
| Cerrado por defecto | Un endpoint que dependa de `deny-unannotated-endpoints` | 403 con cualquier rol si no está anotado (o un test que recorra los recursos y compruebe que todos los métodos están anotados) |
| gRPC sin identidad | Sin `@TestSecurity`, el `@GrpcClient` | `UNAUTHENTICATED`, no `INTERNAL` |
| La conversación es de quien la empieza | Pregunta alice; bob sigue con su id | `ScriptedChatModel.requests()`: bob no recibe la pregunta de alice |
| Token de verdad | `OidcWiremockTestResource` | 200 con token bueno; 401 con uno inventado |
| `GrpcExceptionMapper` | Unitario, como `GrpcExceptionMapperTest` | Cada excepción de seguridad, su `Status` |

Para el de la conversación, ojo: `@TestSecurity` fija **un** usuario por método, no se cambia a mitad
de test. Pistas: llama a `AssistantService` directamente pasándole el usuario, si tu diseño lo recibe
como parámetro; o usa `OidcWiremockTestResource`, donde cada petición lleva su propio token.

---

## Paso 9. Producción y un extra de observabilidad

### Fuera de `quarkus:dev`

Dev Services no existe en producción: hace falta un Keycloak (u otro servidor OIDC) de verdad, y decirle
dónde está.

```yaml
"%prod":
  quarkus:
    oidc:
      auth-server-url: ${MTO_OIDC_URL}     # p. ej. https://sso.example.com/realms/mto
```

Sin `MTO_OIDC_URL`, `%prod` no arranca, y está bien que no arranque: es mejor que arrancar abierto.

**Tu tarea.** La línea de `%prod` y su variable en el README. Pruébalo, si quieres, con el Keycloak de
Dev Services: `MTO_OIDC_URL=http://localhost:<puerto>/realms/quarkus java -jar target/quarkus-app/quarkus-run.jar`.

Se probó así, y salieron dos cosas:
- Sin la variable, no arranca: `'quarkus.oidc.auth-server-url' property must be configured`.
- ⚠️ **Vale el token de cualquier cliente del realm.** Uno pedido para otra aplicación (`azp: otro`) entró
  sin problema. En un realm compartido hay que exigir que el token sea para esta, con
  `quarkus.oidc.token.audience` (y que Keycloak ponga ese `aud`). Con el ajuste, ese mismo token da 401.

### Extra: quién en las trazas

```yaml
quarkus:
  otel:
    traces:
      eusp:
        enabled: true
```

El *End User Span Processor* añade a los spans de cada petición quién la hizo. Se comprobó con
`@TestSecurity` e `InMemoryTelemetry`: el span de servidor de `GET /api/eps` llevaba
`enduser.id=bob` y `enduser.role=[user]`.

Útil para responder «¿quién recargó los maestros a las 10:14?» desde Tempo. ⚠️ Pero es un dato
personal en las trazas, y en la fase 6 se decidió que las trazas no llevan datos de más
(`include-*: false`). Si lo activas, que sea a propósito y con una línea en el README.

---

## Paso 10. Probarlo a mano

```bash
ALICE=$(tools/token.sh alice); BOB=$(tools/token.sh bob)
c() { curl -s -o /dev/null -w "%{http_code}\n" "$@"; }
```

| Qué | Comando | Esperado |
|---|---|---|
| Sin token | `c $B/api/eps` | 401 (problem+json, mira el cuerpo con `curl -s`) |
| Token inventado | `c -H 'Authorization: Bearer abc.def.ghi' $B/api/eps` | 401, sin decir por qué |
| bob lee | `c -H "Authorization: Bearer $BOB" $B/api/eps` | 200 |
| bob recarga | `c -X POST -H "Authorization: Bearer $BOB" $B/api/loads` | 403 |
| alice recarga | `c -X POST -H "Authorization: Bearer $ALICE" "$B/api/loads?force=false"` | 200 |
| bob pausa una tarea | `c -X POST -H "Authorization: Bearer $BOB" $B/api/jobs/master-watch/pause` | 403 |
| Lo de Quarkus | `c $B/q/health` | 200 |
| gRPC sin token | `grpcurl -plaintext -d '{"code":"EP11A"}' localhost:8090 mto.explorer.v1.Infrastructure/GetExecutionPackage` | `Unauthenticated` |
| gRPC con token | lo mismo con `-H "authorization: Bearer $BOB"` | El paquete |
| La conversación | alice pregunta; bob sigue con su `conversation` | bob no ve lo de alice (el Ollama falso cuenta `mensajes=2`) |
| Pasados 10 minutos | cualquiera con `$BOB` | 401: el token ha caducado; pide otro |
| Swagger UI | *Authorize*, pegar `$ALICE`, *Try it out* en `POST /api/loads` | 200 |

---

## Límites y siguientes pasos

- **Roles en otro sitio.** `groups` y `realm_access.roles` se leen solos. Para cualquier otro claim está
  `quarkus.oidc.roles.role-claim-path`. No se ha probado aquí.
- **El token solo se mira al conectar.** Un SSE abierto con un token de 8 s seguía recibiendo a los 25 s,
  cuando ese mismo token ya daba 401 en una petición nueva. Quitarle el acceso a alguien no corta lo que
  ya tiene abierto.
- **Un realm propio.** Con `quarkus.keycloak.devservices.realm-path` se importa un realm de un fichero
  JSON (roles con nombre de negocio, más usuarios). Útil cuando `admin` y `user` se queden cortos. No se
  ha probado aquí.
- **Sin login en el navegador.** La aplicación solo acepta tokens. Una interfaz web necesitaría
  `application-type: web-app` (login con redirección y cookie de sesión), o un frontend que pida el
  token, y entonces CORS (`quarkus.http.cors`).
- **El token no se renueva.** Dura 10 minutos, y `tools/token.sh` pide otro. Un cliente de verdad usaría
  el *refresh token* o el flujo *client credentials* (para servicios, sin usuario).
- **Límite por usuario.** El `@RateLimit` de la fase 7 (Límites) cuenta para todos juntos. Por usuario
  habría que llevar la cuenta a mano, con la `SecurityIdentity`.

---

## Fase 8 terminada cuando
- Sin token, todo `/api/**` da 401 en problem+json, y `/q/health` sigue abierto.
- bob lee y pregunta al asistente, pero no recarga, no pausa tareas ni saca fotos de calidad (403).
  alice puede todo.
- Un recurso sin anotar queda cerrado (`deny-unannotated-endpoints`).
- gRPC sin token da `UNAUTHENTICATED`, no `INTERNAL`, y no escribe un `ERROR` en el log.
- Una conversación del asistente es de quien la empezó: otro usuario con el mismo id empieza una nueva.
- La seguridad está en `api/` y `grpc/`; la importación del arranque y las tareas siguen funcionando.
- `./mvnw verify` pasa sin Keycloak, con `@TestSecurity` en los tests de API y al menos un test con
  tokens de verdad (`OidcWiremockTestResource`).
- El 401 lleva `WWW-Authenticate: Bearer`, con y sin token.
- Swagger UI tiene el botón *Authorize*.
- README («Plan», una sección «Seguridad», la tabla de tests y `MTO_OIDC_URL`), CLAUDE.md (una regla) y
  `docs/probar.md` (una sección «Fase 8») al día, como en las fases anteriores.

Siguiente: [fase 9](fase-9.md), un equipo de agentes.
