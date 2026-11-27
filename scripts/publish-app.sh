#!/usr/bin/env bash
# One command: build (release key) -> verify signer -> sha256 -> copy to Worker static assets -> latest.json -> wrangler deploy -> live check.
# Usage: scripts/publish-app.sh ["nota 1" "nota 2" ...]   env: MIN_SUPPORTED (default 1), SKIP_DEPLOY=1
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; APP="$ROOT/app"; WORKER=/workspace/cajitard-relay/worker
BT=/home/box/android/build-tools/35.0.0; BASE=https://cajitard-relay.cajitard.workers.dev
EXPECTED_CERT="a7e11279b46549a9e79c4c1210ee0628bf9470fbaa0fcb719506ee6a7890bd05"
[ -f "$ROOT/.secrets/cajitard-release.properties" ] || { echo "Falta la llave de firma en .secrets/"; exit 1; }
[ -f /tmp/jenv ] && . /tmp/jenv && export PATH=$JAVA_HOME/bin:$PATH
(cd "$APP" && ./gradlew -q :app:assembleRelease)
APK="$APP/app/build/outputs/apk/release/app-release.apk"
CERT=$("$BT/apksigner" verify --print-certs "$APK" | awk -F': ' '/certificate SHA-256 digest/{print $2; exit}')
[ "$CERT" = "$EXPECTED_CERT" ] || { echo "Firma inesperada: $CERT"; exit 1; }
BADGING=$("$BT/aapt2" dump badging "$APK" | grep "^package:" || true)
CODE=$(sed -E "s/.*versionCode='([0-9]+)'.*/\1/" <<<"$BADGING"); NAME=$(sed -E "s/.*versionName='([^']+)'.*/\1/" <<<"$BADGING")
FILE="CajitaRD-$NAME.apk"; SHA=$(sha256sum "$APK" | cut -d' ' -f1); SIZE=$(stat -c%s "$APK")
[ "$SIZE" -lt 26214400 ] || { echo "APK > 25 MiB (límite gratis de Cloudflare)"; exit 1; }
mkdir -p "$WORKER/public/app"; find "$WORKER/public/app" -name 'CajitaRD-*.apk' ! -name "$FILE" -delete
cp "$APK" "$WORKER/public/app/$FILE"; cp "$APK" "$ROOT/$FILE"
# Enlace fijo que nunca se vence (respaldo de la web): /app/CajitaRD-latest.apk -> APK actual
printf '/app/CajitaRD-latest.apk /app/%s 302\n' "$FILE" > "$WORKER/public/_redirects"
python3 - "$WORKER/public/app/latest.json" "$CODE" "$NAME" "$BASE/app/$FILE" "$SHA" "${MIN_SUPPORTED:-1}" "$SIZE" "$@" <<'P'
import json,sys
o,c,n,u,s,m,z,*notes=sys.argv[1:]
json.dump({"versionCode":int(c),"versionName":n,"apkUrl":u,"sha256":s,"minSupported":int(m),"sizeBytes":int(z),
 "notes":notes or ["Mejoras y arreglos"]},open(o,"w"),ensure_ascii=False,indent=2)
P
echo "Construido $FILE v$CODE sha256=$SHA"
[ "${SKIP_DEPLOY:-}" = 1 ] && exit 0
[ -x "$WORKER/node_modules/.bin/wrangler" ] || (cd "$WORKER" && npm ci --no-audit --no-fund >/dev/null)
(cd "$WORKER" && npx wrangler deploy >/dev/null)
sleep 3
LIVE=$(curl -fsS "$BASE/app/latest.json?t=$(date +%s)"); echo "$LIVE" | grep -q "\"$SHA\"" || { echo "Manifiesto en vivo no coincide"; exit 1; }
GOT=$(curl -fsS "$BASE/app/$FILE" | sha256sum | cut -d' ' -f1)
[ "$GOT" = "$SHA" ] && echo "OK en vivo: $BASE/app/latest.json" || { echo "Hash del APK en vivo no coincide"; exit 1; }
