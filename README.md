# CajitaRD

POS local-first para negocios dominicanos: app Android nativa (Kotlin/Compose, paquete `com.listo.pos`) con soporte de comprobantes fiscales electrónicos (e-CF) de la DGII.

## Estructura
- `app/` – proyecto Android
- `docs/` – documentación
- `scripts/`, `tools/` – utilidades de build y publicación
- `screens/` – capturas de pantalla

## Compilar
```bash
cd app
./gradlew assembleRelease
```
La firma de release requiere `.secrets/cajitard-release.properties` (y el keystore), que **no** están en el repositorio.

## Publicar
`scripts/publish-app.sh` sube el APK y la información de actualización al relay (repo `cajitard-relay`).
