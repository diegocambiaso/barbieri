"""Unit and integration tests for Barbieri Colab FastAPI server."""

from __future__ import annotations

import base64
import io
import unittest
from pathlib import Path
from typing import Any

from fastapi.testclient import TestClient
from PIL import Image

from server import CatalogStore, EditOutput, create_app


def make_test_jpeg_b64(width: int = 300, height: int = 400) -> str:
    img = Image.new("RGB", (width, height), color=(36, 30, 26))
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=85)
    return base64.b64encode(buf.getvalue()).decode("ascii")


class SpyEngine:
    model_id = "spy-flux2-klein-4b"

    def __init__(self) -> None:
        self.calls: list[dict[str, Any]] = []

    def edit(self, images: list[Image.Image], prompt: str) -> EditOutput:
        self.calls.append({"num_images": len(images), "prompt": prompt})
        return EditOutput(image=Image.new("RGB", (576, 768), color=(60, 50, 42)))


class ColabServerTests(unittest.TestCase):
    def setUp(self) -> None:
        self.repo_root = Path(__file__).resolve().parent.parent
        self.catalog = CatalogStore(self.repo_root)
        self.engine = SpyEngine()
        self.app = create_app(catalog=self.catalog, engine=self.engine, app_token="")
        self.client = TestClient(self.app)
        self.sample_jpeg = make_test_jpeg_b64()

    def test_health_and_root(self) -> None:
        res = self.client.get("/health")
        self.assertEqual(res.status_code, 200)
        body = res.json()
        self.assertEqual(body["status"], "ok")
        self.assertEqual(body["service"], "barbieri-colab-api")
        self.assertEqual(body["model"], "spy-flux2-klein-4b")
        self.assertEqual(body["catalogVersion"], "1.0.0")

        root_res = self.client.get("/")
        self.assertEqual(root_res.status_code, 200)
        self.assertIn("Barbieri Colab Server", root_res.text)

    def test_catalog_has_14_haircuts_and_10_beards(self) -> None:
        res = self.client.get("/api/v1/catalog")
        self.assertEqual(res.status_code, 200)
        data = res.json()
        self.assertEqual(len(data["haircuts"]), 14)
        self.assertEqual(len(data["beards"]), 10)

    def test_try_on_rejects_keep_both_without_modifiers(self) -> None:
        res = self.client.post(
            "/api/v1/try-on",
            json={
                "photoBase64": self.sample_jpeg,
                "haircutId": "keep_hair",
                "beardId": "keep_beard",
                "modifiers": {},
            },
        )
        self.assertEqual(res.status_code, 400)
        self.assertEqual(res.json()["error"], "no_change_selected")

    def test_try_on_rejects_invalid_image_bytes(self) -> None:
        fake = base64.b64encode(b"this-is-not-a-valid-image-payload-1234567890").decode("ascii")
        res = self.client.post(
            "/api/v1/try-on",
            json={
                "photoBase64": fake,
                "haircutId": "low_fade_textured",
                "beardId": "short_boxed",
            },
        )
        self.assertEqual(res.status_code, 400)
        self.assertEqual(res.json()["error"], "invalid_image")

    def test_try_on_and_in_memory_refine_succeed(self) -> None:
        res = self.client.post(
            "/api/v1/try-on",
            json={
                "photoBase64": self.sample_jpeg,
                "haircutId": "low_fade_textured",
                "beardId": "short_boxed",
                "modifiers": {"fadeType": "alto", "freeNote": "contorno limpio"},
            },
        )
        self.assertEqual(res.status_code, 200)
        body = res.json()
        self.assertTrue(body["interactionId"].startswith("colab_"))
        self.assertEqual(body["mimeType"], "image/jpeg")
        decoded = base64.b64decode(body["imageBase64"])
        self.assertEqual(decoded[:3], b"\xff\xd8\xff")
        self.assertEqual(body["barberSpec"]["haircutName"], "Low Fade Texturizado")
        self.assertEqual(body["barberSpec"]["beardName"], "Barba Corta Perfilada")
        self.assertEqual(body["barberSpec"]["fadeLabel"], "Alto")
        self.assertTrue(any("contorno limpio" in n for n in body["barberSpec"]["notes"]))
        # Expect user photo + hair ref + beard ref = 3 images
        self.assertEqual(self.engine.calls[-1]["num_images"], 3)

        # Refine using previousInteractionId only (in-memory history)
        refine_res = self.client.post(
            "/api/v1/refine",
            json={
                "previousInteractionId": body["interactionId"],
                "instruction": "Barba más corta",
            },
        )
        self.assertEqual(refine_res.status_code, 200)
        refine_body = refine_res.json()
        self.assertTrue(refine_body["interactionId"].startswith("colab_"))
        self.assertIn("Barba más corta", self.engine.calls[-1]["prompt"])

    def test_refine_falls_back_to_fallback_image(self) -> None:
        res = self.client.post(
            "/api/v1/refine",
            json={
                "previousInteractionId": "expired_id",
                "instruction": "Fade más alto",
                "fallbackImageBase64": self.sample_jpeg,
            },
        )
        self.assertEqual(res.status_code, 200)
        self.assertEqual(res.json()["mimeType"], "image/jpeg")
        self.assertEqual(self.engine.calls[-1]["num_images"], 1)


if __name__ == "__main__":
    unittest.main()
