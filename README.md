# Barbieri

[![Abrir en Google Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/diegocambiaso/barbieri/blob/main/colab/barbieri_colab_server.ipynb)

Aplicación **Android nativa** (Kotlin + Jetpack Compose + CameraX) para explorar cortes de cabello y estilos de barba, probarlos virtualmente sobre tu foto y generar una **ficha técnica** lista para mostrar o compartir con tu barbero.

---

## Probar gratis (\$0) con Google Colab (GPU T4)

Para aprendizaje y pruebas sin gastos extras ni tarjetas de crédito, incluye un servidor FastAPI gratuito basado en **`black-forest-labs/FLUX.2-klein-4B`** (Apache 2.0, sin token de Hugging Face):

1. **Instala el APK en tu Android:** descárgalo desde [GitHub Releases](https://github.com/diegocambiaso/barbieri/releases/latest) (`barbieri-android.apk`).
2. **Abre el servidor en Google Colab:** pulsa [Abrir en Google Colab](https://colab.research.google.com/github/diegocambiaso/barbieri/blob/main/colab/barbieri_colab_server.ipynb).
3. En Colab selecciona **Entorno de ejecución → Cambiar tipo de entorno de ejecución → T4 GPU**, y ejecuta las celdas **1, 2 y 3**.
4. Copia la URL HTTPS temporal (`https://....trycloudflare.com`) que imprime la Celda 3, abre **Barbieri → Ajustes (engranaje)**, pégala, pulsa **Probar conexión** y luego **Guardar**.

> *Nota:* El servidor gratuito solo permanece encendido mientras la pestaña de Colab está activa. Tus fotos se procesan únicamente en memoria RAM temporal y nunca se guardan en Drive ni en disco.

---

## Arquitectura del repositorio

- **`catalog/catalog.json`**: fuente única de verdad con **14 cortes de cabello**, **10 estilos de barba**, categorías, modificadores (`fade`, largo superior, tono) y retoques rápidos.
- **`android/`**: app Android (`com.barbieri.app`, minSdk 26 / targetSdk 35) con estética editorial oscura (carbón `#11100F` y bronce `#C9A25B`):
  - **Catálogo completo offline (22/22 retratos editoriales WebP empaquetados, ~0.30 MB)**.
  - Cámara frontal/trasera con **CameraX** y guía ovalada + selector de galería + reutilización de última foto con 1 toque.
  - Comparador interactivo **Antes / Después**.
  - Retoques rápidos conversacionales multi-turno con opción de deshacer.
  - Ficha técnica visual para el barbero (guardar en `Pictures/Barbieri` o compartir por WhatsApp).
  - Historial y favoritos guardados únicamente en el teléfono (**Room**); sin cuentas ni registro.
- **`colab/`**: servidor FastAPI gratuito (`server.py`, `test_server.py`, `barbieri_colab_server.ipynb`) para ejecutar `FLUX.2-klein-4B` en Google Colab con túnel `trycloudflare.com` sin cuenta.
- **`backend/`**: API Node.js + Express + TypeScript pensada para producción en **Cloud Run** con **Nano Banana 2.1 (`gemini-nano-banana-2.1`)** cuando se quiera escalar.
- **`scripts/`**: utilidades para regenerar y convertir los retratos de estudio del catálogo (`generate-catalog.mjs` y `convert_catalog.py`).

## Desarrollo y pruebas

### Servidor Colab (local / tests)

```bash
pip install fastapi uvicorn httpx pillow pydantic
PYTHONPATH=colab python3 -m unittest -v colab/test_server.py
```

### Android APK

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

El APK compilado queda en `android/app/build/outputs/apk/debug/app-debug.apk`.

### Backend Cloud Run (Nano Banana 2.1 — opcional para producción)

Requiere una `GEMINI_API_KEY` con plan de pago activo (y Secret Manager en Google Cloud).

```bash
cd backend
npm install
npm run build
npm test
GEMINI_API_KEY=tu_clave npm start
```