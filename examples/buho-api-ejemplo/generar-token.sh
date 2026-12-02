#!/usr/bin/env bash
# Genera un JWT HS256 de prueba para el perfil "seguridad" del ejemplo.
# Uso: ./generar-token.sh [usuario] [minutos]   (requiere openssl)
# La clave por defecto es la de demo de application.yml; si arrancaste con BUHO_JWT_CLAVE, exporta la misma.
set -euo pipefail

usuario="${1:-demo}"
minutos="${2:-30}"
clave="${BUHO_JWT_CLAVE:-cambia-esta-clave-de-demo-de-32-bytes-min}"

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

exp=$(( $(date +%s) + minutos * 60 ))
cabecera=$(printf '{"alg":"HS256","typ":"JWT"}' | b64url)
cuerpo=$(printf '{"sub":"%s","exp":%d}' "$usuario" "$exp" | b64url)
firma=$(printf '%s.%s' "$cabecera" "$cuerpo" | openssl dgst -sha256 -hmac "$clave" -binary | b64url)

printf '%s.%s.%s\n' "$cabecera" "$cuerpo" "$firma"
