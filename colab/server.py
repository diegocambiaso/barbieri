"""Barbieri free Google Colab inference server using FLUX.2 [klein] 4B (Apache 2.0).

Implements the exact HTTP API expected by the Barbieri Android app:
  - GET  /
  - GET  /health
  - GET  /api/v1/catalog
  - POST /api/v1/try-on
  - POST /api/v1/refine

Environment variables:
  - BARBIERI_COLAB_MODE: "flux" (default) or "mock" (unit tests / CPU smoke tests)
  - BARBIERI_MODEL_ID:   default "black-forest-labs/FLUX.2-klein-4B"
  - BARBIERI_APP_TOKEN:  optional shared token verified against X-Barbieri-App-Key
"""

from __future__ import annotations

import base64
import hmac
import io
import json
import os
import re
import threading
import uuid
from collections import OrderedDict
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Optional, Protocol

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse, JSONResponse
from PIL import Image, ImageOps
from pydantic import BaseModel, Field

MAX_IMAGE_BYTES = 6 * 1024 * 1024  # 6 MB decoded limit
MAX_HISTORY_IN_MEMORY = 10
OUTPUT_WIDTH = 576   # exact 3:4, divisible by 16
OUTPUT_HEIGHT = 768  # exact 3:4, divisible by 16
REF_MAX_SIDE = 512   # keep T4 VRAM & latency snappy


class TryOnModifiersModel(BaseModel):
    fadeType: Optional[str] = Field(default="ninguno", max_length=32)
    topLength: Optional[str] = Field(default="default", max_length=32)
    hairColor: Optional[str] = Field(default="natural", max_length=32)
    freeNote: Optional[str] = Field(default="", max_length=240)


class TryOnRequestModel(BaseModel):
    photoBase64: str = Field(..., min_length=32)
    haircutId: str = Field(..., min_length=1, max_length=64)
    beardId: str = Field(..., min_length=1, max_length=64)
    modifiers: TryOnModifiersModel = Field(default_factory=TryOnModifiersModel)


class RefineRequestModel(BaseModel):
    previousInteractionId: Optional[str] = Field(default=None, max_length=256)
    instruction: str = Field(..., min_length=2, max_length=240)
    fallbackImageBase64: Optional[str] = None


class CatalogStore:
    """Loads catalog.json and caches reference portraits from backend/catalog-refs."""

    def __init__(self, repo_root: Optional[Path] = None) -> None:
        self.repo_root = repo_root or Path(__file__).resolve().parent.parent
        catalog_candidates = [
            self.repo_root / "catalog" / "catalog.json",
            self.repo_root / "backend" / "catalog.json",
        ]
        catalog_path = next((p for p in catalog_candidates if p.exists()), None)
        if catalog_path is None:
            raise FileNotFoundError("No se encontró catalog/catalog.json.")

        self.refs_dir = self.repo_root / "backend" / "catalog-refs"
        self.data: dict[str, Any] = json.loads(catalog_path.read_text(encoding="utf-8"))
        self._haircuts = {h["id"]: h for h in self.data["haircuts"]}
        self._beards = {b["id"]: b for b in self.data["beards"]}
        self._fades = {f["id"]: f for f in self.data["fadeTypes"]}
        self._top_lengths = {t["id"]: t for t in self.data["topLengths"]}
        self._colors = {c["id"]: c for c in self.data["hairColors"]}
        self._ref_cache: dict[str, Image.Image] = {}

    def get_haircut(self, style_id: str) -> Optional[dict[str, Any]]:
        return self._haircuts.get(style_id)

    def get_beard(self, style_id: str) -> Optional[dict[str, Any]]:
        return self._beards.get(style_id)

    def get_fade(self, fade_id: Optional[str]) -> Optional[dict[str, Any]]:
        return self._fades.get(fade_id) if fade_id else None

    def get_top_length(self, length_id: Optional[str]) -> Optional[dict[str, Any]]:
        return self._top_lengths.get(length_id) if length_id else None

    def get_color(self, color_id: Optional[str]) -> Optional[dict[str, Any]]:
        return self._colors.get(color_id) if color_id else None

    def load_reference_pil(self, style_id: str) -> Optional[Image.Image]:
        if not re.fullmatch(r"[a-z0-9_]+", style_id):
            return None
        if style_id in self._ref_cache:
            return self._ref_cache[style_id].copy()

        for ext in (".jpg", ".jpeg", ".png", ".webp"):
            candidate = self.refs_dir / f"{style_id}{ext}"
            if candidate.exists():
                with Image.open(candidate) as im:
                    img = im.convert("RGB")
                self._ref_cache[style_id] = img
                return img.copy()
        return None


def has_active_modifier(modifiers: TryOnModifiersModel) -> bool:
    return (
        bool(modifiers.fadeType and modifiers.fadeType != "ninguno")
        or bool(modifiers.topLength and modifiers.topLength != "default")
        or bool(modifiers.hairColor and modifiers.hairColor != "natural")
        or bool(modifiers.freeNote and modifiers.freeNote.strip())
    )


def build_barber_spec(
    catalog: CatalogStore,
    haircut: dict[str, Any],
    beard: dict[str, Any],
    modifiers: TryOnModifiersModel,
) -> dict[str, Any]:
    fade = catalog.get_fade(modifiers.fadeType)
    top_length = catalog.get_top_length(modifiers.topLength)
    color = catalog.get_color(modifiers.hairColor)

    fade_label = fade["label"] if fade and fade["id"] != "ninguno" else "Según el corte"
    top_length_label = (
        top_length["label"] if top_length and top_length["id"] != "default" else "Según el corte"
    )
    hair_color_label = color["label"] if color and color["id"] != "natural" else "Natural"

    guard_parts = [
        "Cabello: mantener largo actual"
        if haircut.get("isKeepCurrent")
        else f"Cabello: {haircut['barberSpec']['guardSuggestion']}",
        "Barba: mantener estilo actual"
        if beard.get("isKeepCurrent")
        else f"Barba: {beard['barberSpec']['guardSuggestion']}",
    ]

    tips = []
    if not haircut.get("isKeepCurrent"):
        tips.append(haircut["barberSpec"]["stylingTip"])
    if not beard.get("isKeepCurrent"):
        tips.append(beard["barberSpec"]["stylingTip"])

    notes = []
    if fade and fade["id"] != "ninguno":
        notes.append(f"Fade solicitado: {fade['label']}")
    if top_length and top_length["id"] != "default":
        notes.append(f"Largo superior: {top_length['label']}")
    if color and color["id"] != "natural":
        notes.append(f"Tono deseado: {color['label']}")
    if modifiers.freeNote and modifiers.freeNote.strip():
        notes.append(f"Indicaciones: {modifiers.freeNote.strip()}")

    if haircut.get("isKeepCurrent") and not beard.get("isKeepCurrent"):
        title = f"Barba: {beard['name']}"
        maintenance = beard["barberSpec"]["maintenance"]
    elif not haircut.get("isKeepCurrent") and beard.get("isKeepCurrent"):
        title = f"Corte: {haircut['name']}"
        maintenance = haircut["barberSpec"]["maintenance"]
    else:
        title = f"{haircut['name']} + {beard['name']}"
        maintenance = (
            f"{haircut['barberSpec']['maintenance']} (cabello) · "
            f"{beard['barberSpec']['maintenance']} (barba)"
        )

    return {
        "title": title,
        "haircutName": haircut["name"],
        "beardName": beard["name"],
        "fadeLabel": fade_label,
        "topLengthLabel": top_length_label,
        "hairColorLabel": hair_color_label,
        "guardSuggestion": " | ".join(guard_parts),
        "stylingTip": " ".join(tips),
        "maintenance": maintenance,
        "notes": notes,
    }


def build_try_on_prompt(
    catalog: CatalogStore,
    haircut: dict[str, Any],
    beard: dict[str, Any],
    modifiers: TryOnModifiersModel,
    has_hair_ref: bool,
    has_beard_ref: bool,
) -> str:
    fade = catalog.get_fade(modifiers.fadeType)
    top_length = catalog.get_top_length(modifiers.topLength)
    color = catalog.get_color(modifiers.hairColor)

    lines = [
        "Photorealistic barbershop portrait editing.",
        "Image 1 is the client's real photo. Preserve the EXACT same person from Image 1:",
        "keep identical face shape, eyes, eyebrows, nose, ears, lips, skin tone, age, expression, glasses, pose, clothing, lighting direction, and background.",
    ]

    next_idx = 2
    hair_ref_idx = None
    beard_ref_idx = None
    if has_hair_ref:
        hair_ref_idx = next_idx
        next_idx += 1
    if has_beard_ref:
        beard_ref_idx = next_idx

    if haircut.get("isKeepCurrent"):
        extras = [p for p in [fade.get("prompt") if fade else "", top_length.get("prompt") if top_length else ""] if p]
        if color and color.get("prompt"):
            extras.append(f"change hair color to {color['prompt']}")
        if extras:
            lines.append(
                f"HAIR: Keep the person's existing hairstyle from Image 1, applying only: {', '.join(extras)}."
            )
        else:
            lines.append(f"HAIR: {haircut['promptDescription']}")
    else:
        mods = [p for p in [fade.get("prompt") if fade else "", top_length.get("prompt") if top_length else ""] if p]
        if color and color.get("prompt"):
            mods.append(f"colored in {color['prompt']}")
        ref_note = (
            f" Use Image {hair_ref_idx} strictly as hairstyle silhouette, fade height, and texture reference (do NOT copy the face from Image {hair_ref_idx})."
            if hair_ref_idx
            else ""
        )
        mod_suffix = f", {', '.join(mods)}" if mods else ""
        lines.append(
            f"HAIR: Change the haircut of the person in Image 1 to {haircut['promptDescription']}{mod_suffix}.{ref_note} Match hair color naturally unless requested otherwise."
        )

    if beard.get("isKeepCurrent"):
        lines.append(f"BEARD: {beard['promptDescription']}")
    elif beard.get("isCleanShaven"):
        lines.append(
            f"BEARD: {beard['promptDescription']} Reconstruct natural skin tone, pores, and matching shadows seamlessly across the lower face and jawline."
        )
    else:
        ref_note = (
            f" Use Image {beard_ref_idx} strictly as facial hair shape, length, and density reference (do NOT copy the face from Image {beard_ref_idx})."
            if beard_ref_idx
            else ""
        )
        lines.append(
            f"BEARD: Change the facial hair of the person in Image 1 to {beard['promptDescription']}.{ref_note} Match facial hair color naturally to the person's hair."
        )

    if modifiers.freeNote and modifiers.freeNote.strip():
        lines.append(f'EXTRA NOTE: "{modifiers.freeNote.strip()}".')

    lines.append("Single realistic photograph, natural hair strands and scalp blending, no text, no watermarks, no borders.")
    return " ".join(lines)


def decode_and_validate_image(raw_base64: str) -> Image.Image:
    stripped = re.sub(r"^data:image/(jpeg|jpg|png);base64,", "", raw_base64, flags=re.IGNORECASE)
    stripped = re.sub(r"\s+", "", stripped)
    if not stripped or len(stripped) < 32:
        raise HTTPException(status_code=400, detail={"error": "invalid_image", "message": "La imagen enviada está vacía o incompleta."})

    approx_bytes = (len(stripped) * 3) // 4
    if approx_bytes > MAX_IMAGE_BYTES:
        raise HTTPException(status_code=400, detail={"error": "invalid_image", "message": "La imagen supera el máximo permitido (6 MB)."})

    if not re.fullmatch(r"[A-Za-z0-9+/]+={0,2}", stripped):
        raise HTTPException(status_code=400, detail={"error": "invalid_image", "message": "Formato base64 de imagen inválido."})

    try:
        raw_bytes = base64.b64decode(stripped, validate=True)
    except Exception:
        raise HTTPException(status_code=400, detail={"error": "invalid_image", "message": "No se pudo decodificar la imagen."})

    if len(raw_bytes) > MAX_IMAGE_BYTES:
        raise HTTPException(status_code=400, detail={"error": "invalid_image", "message": "La imagen supera el máximo permitido (6 MB)."})

    is_jpeg = raw_bytes[:3] == b"\xff\xd8\xff"
    is_png = raw_bytes[:8] == b"\x89PNG\r\n\x1a\n"
    if not is_jpeg and not is_png:
        raise HTTPException(
            status_code=400,
            detail={"error": "invalid_image", "message": "Solo se admiten fotografías en formato JPEG o PNG válidas."},
        )

    try:
        with Image.open(io.BytesIO(raw_bytes)) as im:
            return ImageOps.exif_transpose(im).convert("RGB")
    except Exception:
        raise HTTPException(status_code=400, detail={"error": "invalid_image", "message": "El archivo de imagen está dañado."})


def resize_cover_multiple_of_16(img: Image.Image, target_w: int, target_h: int) -> Image.Image:
    target_ratio = target_w / target_h
    src_w, src_h = img.size
    src_ratio = src_w / src_h
    if src_ratio > target_ratio:
        new_w = int(src_h * target_ratio)
        left = (src_w - new_w) // 2
        img = img.crop((left, 0, left + new_w, src_h))
    elif src_ratio < target_ratio:
        new_h = int(src_w / target_ratio)
        top = max(0, int((src_h - new_h) * 0.3))
        top = min(top, src_h - new_h)
        img = img.crop((0, top, src_w, top + new_h))
    return img.resize((target_w, target_h), Image.Resampling.LANCZOS)


def resize_fit_multiple_of_16(img: Image.Image, max_side: int) -> Image.Image:
    w, h = img.size
    scale = min(max_side / max(w, h), 1.0)
    new_w = max(64, (int(w * scale) // 16) * 16)
    new_h = max(64, (int(h * scale) // 16) * 16)
    return img.resize((new_w, new_h), Image.Resampling.LANCZOS)


def pil_to_jpeg_base64(img: Image.Image, quality: int = 90) -> str:
    buf = io.BytesIO()
    img.convert("RGB").save(buf, format="JPEG", quality=quality, optimize=True)
    return base64.b64encode(buf.getvalue()).decode("ascii")


@dataclass
class EditOutput:
    image: Image.Image


class ImageEditEngine(Protocol):
    model_id: str

    def edit(self, images: list[Image.Image], prompt: str) -> EditOutput:
        ...


class MockEditEngine:
    """Lightweight engine for automated tests and non-GPU smoke testing."""

    def __init__(self, model_id: str = "mock-flux2-klein-4b") -> None:
        self.model_id = model_id

    def edit(self, images: list[Image.Image], prompt: str) -> EditOutput:
        base = resize_cover_multiple_of_16(images[0], OUTPUT_WIDTH, OUTPUT_HEIGHT)
        return EditOutput(image=base)


class Flux2KleinEngine:
    """GPU inference engine using black-forest-labs/FLUX.2-klein-4B via Diffusers."""

    def __init__(self, model_id: str = "black-forest-labs/FLUX.2-klein-4B") -> None:
        import torch
        from diffusers import Flux2KleinPipeline

        self.model_id = model_id
        self._lock = threading.Lock()
        self._torch = torch

        use_bf16 = torch.cuda.is_available() and torch.cuda.is_bf16_supported()
        dtype = torch.bfloat16 if use_bf16 else torch.float16
        print(f"Cargando {model_id} (dtype={dtype}, cuda={torch.cuda.is_available()})...")

        pipe = Flux2KleinPipeline.from_pretrained(model_id, torch_dtype=dtype)
        if torch.cuda.is_available():
            pipe.enable_model_cpu_offload()
        self.pipe = pipe
        print(f"Modelo {model_id} listo.")

    def edit(self, images: list[Image.Image], prompt: str) -> EditOutput:
        with self._lock:
            result = self.pipe(
                image=images,
                prompt=prompt,
                height=OUTPUT_HEIGHT,
                width=OUTPUT_WIDTH,
                num_inference_steps=4,
                guidance_scale=1.0,
            ).images[0]
            if self._torch.cuda.is_available():
                self._torch.cuda.empty_cache()
            return EditOutput(image=result.convert("RGB"))


class InMemoryHistory:
    """Ephemeral RAM-only cache of the last N edited images for multi-turn /refine."""

    def __init__(self, max_items: int = MAX_HISTORY_IN_MEMORY) -> None:
        self._max_items = max_items
        self._items: OrderedDict[str, Image.Image] = OrderedDict()
        self._lock = threading.Lock()

    def put(self, interaction_id: str, image: Image.Image) -> None:
        with self._lock:
            self._items[interaction_id] = image.copy()
            self._items.move_to_end(interaction_id)
            while len(self._items) > self._max_items:
                self._items.popitem(last=False)

    def get(self, interaction_id: Optional[str]) -> Optional[Image.Image]:
        if not interaction_id:
            return None
        with self._lock:
            img = self._items.get(interaction_id)
            if img is None:
                return None
            self._items.move_to_end(interaction_id)
            return img.copy()


def create_app(
    catalog: Optional[CatalogStore] = None,
    engine: Optional[ImageEditEngine] = None,
    app_token: Optional[str] = None,
) -> FastAPI:
    catalog_store = catalog or CatalogStore()
    if engine is None:
        mode = os.getenv("BARBIERI_COLAB_MODE", "flux").strip().lower()
        model_id = os.getenv("BARBIERI_MODEL_ID", "black-forest-labs/FLUX.2-klein-4B").strip()
        engine = MockEditEngine() if mode == "mock" else Flux2KleinEngine(model_id)

    expected_token = (app_token if app_token is not None else os.getenv("BARBIERI_APP_TOKEN", "")).strip()
    history = InMemoryHistory(MAX_HISTORY_IN_MEMORY)

    app = FastAPI(title="Barbieri Colab API", version=catalog_store.data.get("version", "1.0.0"))
    app.add_middleware(
        CORSMiddleware,
        allow_origins=["*"],
        allow_credentials=False,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    def verify_token(x_barbieri_app_key: str = Header(default="")) -> None:
        if not expected_token:
            return
        if not hmac.compare_digest(x_barbieri_app_key.encode("utf-8"), expected_token.encode("utf-8")):
            raise HTTPException(
                status_code=401,
                detail={"error": "unauthorized", "message": "Token de aplicación inválido o ausente."},
            )

    @app.exception_handler(HTTPException)
    async def custom_http_exc_handler(_request: Request, exc: HTTPException) -> JSONResponse:
        if isinstance(exc.detail, dict):
            return JSONResponse(status_code=exc.status_code, content=exc.detail)
        return JSONResponse(
            status_code=exc.status_code,
            content={"error": "http_error", "message": str(exc.detail)},
        )

    @app.get("/", response_class=HTMLResponse)
    def root() -> str:
        return (
            "<!DOCTYPE html><html lang='es'><head><meta charset='UTF-8'>"
            "<title>Barbieri Colab Server</title>"
            "<style>body{background:#11100F;color:#EFECE6;font-family:system-ui,sans-serif;"
            "display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:20px}"
            "main{max-width:480px;border:1px solid #312D29;background:#1B1917;padding:28px}"
            "h1{font-family:Georgia,serif;margin:0 0 8px}p{color:#A69F95;line-height:1.5}"
            "code{color:#C9A25B}</style></head><body><main>"
            "<h1>Barbieri Colab Server</h1>"
            f"<p>Servidor activo con el modelo <code>{engine.model_id}</code>.</p>"
            "<p>Copia esta URL HTTPS y pégala en <strong>Ajustes → Servidor de pruebas</strong> dentro de la app Android Barbieri.</p>"
            "</main></body></html>"
        )

    @app.get("/health")
    def health() -> dict[str, str]:
        return {
            "status": "ok",
            "service": "barbieri-colab-api",
            "model": engine.model_id,
            "catalogVersion": str(catalog_store.data.get("version", "1.0.0")),
        }

    @app.get("/api/v1/catalog")
    def get_catalog() -> dict[str, Any]:
        return catalog_store.data

    @app.post("/api/v1/try-on", dependencies=[Depends(verify_token)])
    def try_on(payload: TryOnRequestModel) -> dict[str, Any]:
        haircut = catalog_store.get_haircut(payload.haircutId)
        beard = catalog_store.get_beard(payload.beardId)
        if not haircut or not beard:
            raise HTTPException(
                status_code=400,
                detail={"error": "invalid_style", "message": "El corte de cabello o estilo de barba seleccionado no existe."},
            )

        if haircut.get("isKeepCurrent") and beard.get("isKeepCurrent") and not has_active_modifier(payload.modifiers):
            raise HTTPException(
                status_code=400,
                detail={
                    "error": "no_change_selected",
                    "message": "Selecciona un corte de cabello, un estilo de barba o algún ajuste antes de probar.",
                },
            )

        user_img = decode_and_validate_image(payload.photoBase64)
        user_prepared = resize_cover_multiple_of_16(user_img, OUTPUT_WIDTH, OUTPUT_HEIGHT)

        hair_ref = (
            catalog_store.load_reference_pil(haircut["id"])
            if (not haircut.get("isKeepCurrent") and haircut.get("hasGeneratedPortrait"))
            else None
        )
        beard_ref = (
            catalog_store.load_reference_pil(beard["id"])
            if (not beard.get("isKeepCurrent") and not beard.get("isCleanShaven") and beard.get("hasGeneratedPortrait"))
            else None
        )

        ref_images = [user_prepared]
        if hair_ref is not None:
            ref_images.append(resize_fit_multiple_of_16(hair_ref, REF_MAX_SIDE))
        if beard_ref is not None:
            ref_images.append(resize_fit_multiple_of_16(beard_ref, REF_MAX_SIDE))

        prompt = build_try_on_prompt(
            catalog_store,
            haircut,
            beard,
            payload.modifiers,
            has_hair_ref=hair_ref is not None,
            has_beard_ref=beard_ref is not None,
        )

        try:
            output = engine.edit(ref_images, prompt)
        except Exception as exc:
            raise HTTPException(
                status_code=500,
                detail={"error": "generation_failed", "message": f"Error al generar la imagen: {type(exc).__name__}"},
            )

        interaction_id = f"colab_{uuid.uuid4().hex[:16]}"
        history.put(interaction_id, output.image)

        return {
            "interactionId": interaction_id,
            "imageBase64": pil_to_jpeg_base64(output.image),
            "mimeType": "image/jpeg",
            "barberSpec": build_barber_spec(catalog_store, haircut, beard, payload.modifiers),
        }

    @app.post("/api/v1/refine", dependencies=[Depends(verify_token)])
    def refine(payload: RefineRequestModel) -> dict[str, Any]:
        instruction = payload.instruction.strip()
        if len(instruction) < 2:
            raise HTTPException(
                status_code=400,
                detail={"error": "invalid_request", "message": "Describe el retoque que deseas aplicar."},
            )

        base_img = history.get(payload.previousInteractionId)
        if base_img is None and payload.fallbackImageBase64:
            base_img = decode_and_validate_image(payload.fallbackImageBase64)

        if base_img is None:
            raise HTTPException(
                status_code=400,
                detail={"error": "missing_context", "message": "No hay imagen previa ni sesión activa para aplicar el retoque."},
            )

        prepared = resize_cover_multiple_of_16(base_img, OUTPUT_WIDTH, OUTPUT_HEIGHT)
        refine_prompt = (
            "Apply this targeted barbering refinement to the portrait in Image 1: "
            f'"{instruction}". '
            "Preserve the exact same person's identity, face, pose, clothing, lighting, background, and every other detail not mentioned. "
            "Keep hair and beard strands photorealistic with seamless skin blending. No text or watermarks."
        )

        try:
            output = engine.edit([prepared], refine_prompt)
        except Exception as exc:
            raise HTTPException(
                status_code=500,
                detail={"error": "refine_failed", "message": f"No se pudo aplicar el retoque: {type(exc).__name__}"},
            )

        interaction_id = f"colab_{uuid.uuid4().hex[:16]}"
        history.put(interaction_id, output.image)

        return {
            "interactionId": interaction_id,
            "imageBase64": pil_to_jpeg_base64(output.image),
            "mimeType": "image/jpeg",
        }

    return app


if __name__ == "__main__":
    import uvicorn

    port = int(os.getenv("PORT", "8000"))
    app_instance = create_app()
    uvicorn.run(app_instance, host="127.0.0.1", port=port)
