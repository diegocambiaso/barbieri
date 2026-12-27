# Barbieri

Aplicación **Android nativa** (Kotlin + Jetpack Compose + CameraX) con backend en **Cloud Run** (Node.js + TypeScript + `@google/genai`) para explorar cortes de cabello y estilos de barba, probarlos virtualmente sobre tu foto con **Nano Banana 2.1 (`gemini-nano-banana-2.1`)** y generar una **ficha técnica** lista para mostrar o compartir con tu barbero.

## Arquitectura

- **`catalog/catalog.json`**: fuente única de verdad con 14 cortes de cabello, 10 estilos de barba, categorías, modificadores (`fade`, largo superior, tono) y retoques rápidos.
- **`android/`**: app Android (`com.barbieri.app`, minSdk 26 / targetSdk 35) con estética editorial oscura (carbón `#11100F` y bronce `#C9A25B`):
  - Catálogo offline empaquetado en WebP (`assets/catalog/`).
  - Cámara frontal/trasera con **CameraX** y guía ovalada + selector de galería + reutilización de última foto con 1 toque.
  - Comparador interactivo **Antes / Después**.
  - Retoques rápidos conversacionales multi-turno (`previous_interaction_id`) con opción de deshacer.
  - Ficha técnica visual para el barbero (guardar en `Pictures/Barbieri` o compartir por WhatsApp).
  - Historial y favoritos guardados únicamente en el teléfono (**Room**); sin cuentas ni almacenamiento de fotos en servidor.
- **`backend/`**: API Express + TypeScript pensada para Cloud Run:
  - `GET /health`
  - `GET /` y `GET /download` (página de descarga del APK)
  - `GET /api/v1/catalog`
  - `POST /api/v1/try-on` (protegido con `X-Barbieri-App-Key`, rate limit y validación de magic bytes JPEG/PNG)
  - `POST /api/v1/refine` (edición multi-turno con fallback automático a imagen previa)
- **`scripts/`**: utilidades para generar y convertir los retratos de estudio del catálogo (`generate-catalog.mjs` y `convert_catalog.py`).

## Variables de entorno del backend

| Variable | Requerida | Descripción |
| --- | --- | --- |
| `GEMINI_API_KEY` | Sí | Clave de Google AI Studio con cuota activa para `gemini-nano-banana-2.1` (Tier de pago). En Cloud Run debe montarse vía **Secret Manager**. |
| `BARBIERI_APP_TOKEN` | Recomendada | Token enviado por la app en `X-Barbieri-App-Key`. |
| `PORT` | No | Puerto HTTP (por defecto `8080`). |
| `MODEL_ID` | No | Modelo de imagen (por defecto `gemini-nano-banana-2.1`). |
| `RATE_LIMIT_WINDOW_MS` | No | Ventana de rate limit (por defecto 15 min). |
| `RATE_LIMIT_MAX` | No | Solicitudes por ventana/IP (por defecto `25`). |
| `APK_DOWNLOAD_URL` | No | URL pública del APK mostrada en `/download`. |

## Desarrollo local

### Backend

```bash
cd backend
npm install
npm run build
npm test
GEMINI_API_KEY=tu_clave npm start
```

### Regenerar retratos del catálogo con Nano Banana 2.1

```bash
cd scripts
npm install
GEMINI_API_KEY=tu_clave node generate-catalog.mjs
python3 convert_catalog.py
```

*(Usa `--allow-missing` en `convert_catalog.py` para convertir parcialmente o `--force` / `--only=id1,id2` en `generate-catalog.mjs` para regenerar estilos puntuales.)*

### Android APK

```bash
cd android
./gradlew testDebugUnitTest assembleDebug -PBARBIERI_API_URL=https://tu-servicio.run.app
```

El APK compilado queda en `android/app/build/outputs/apk/debug/app-debug.apk`.