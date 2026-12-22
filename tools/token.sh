#!/usr/bin/env bash
# Pide un token al Keycloak de Dev Services (fase 8) y lo escribe en la salida, para usarlo así:
#
#   T=$(tools/token.sh alice)          # alice: roles admin y user; bob: solo user
#   curl -H "Authorization: Bearer $T" localhost:8090/api/eps
#
# Busca el puerto del contenedor de Keycloak con docker ps (cambia en cada arranque de quarkus:dev).
# Con KEYCLOAK_URL=http://localhost:<puerto> no lo busca. El token dura 10 minutos.
# Solo para desarrollo: el realm "quarkus", el cliente "quarkus-app" con secreto "secret" y las
# contraseñas iguales al usuario son los que crea Dev Services.
set -euo pipefail

user="${1:-alice}"
url="${KEYCLOAK_URL:-}"
if [ -z "$url" ]; then
  port=$(docker ps --format '{{.Image}} {{.Ports}}' | grep -i keycloak \
           | grep -oE ':[0-9]+->8080' | head -1 | tr -dc '0-9-' | cut -d- -f1)
  if [ -z "$port" ]; then
    echo "No encuentro el contenedor de Keycloak: ¿está arrancado quarkus:dev?" >&2
    exit 1
  fi
  url="http://localhost:$port"
fi

if ! response=$(curl -sS -f -d client_id=quarkus-app -d client_secret=secret -d grant_type=password \
                     -d username="$user" -d password="$user" \
                     "$url/realms/quarkus/protocol/openid-connect/token"); then
  echo "Keycloak ($url) no ha dado token a \"$user\": los usuarios son alice y bob." >&2
  exit 1
fi
# tr: el jq de Windows acaba la línea en \r\n, y un \r dentro de la cabecera la estropea.
jq -r .access_token <<< "$response" | tr -d '\r'
