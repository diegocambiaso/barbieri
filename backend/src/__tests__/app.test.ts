import assert from "node:assert/strict";
import http from "node:http";
import { after, before, describe, it } from "node:test";
import { createApp } from "../app";
import { CatalogRepository } from "../catalog";
import type { AppConfig } from "../config";
import {
  buildBarberSpec,
  buildTryOnPrompt,
  type RefineRequest,
  type RefineResult,
  type TryOnRequest,
  type TryOnResult,
  type TryOnService,
} from "../gemini";

// Valid minimal 1x1 JPEG bytes (magic header + EOI)
const TINY_VALID_JPEG_B64 = Buffer.from([
  0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01,
  0x01, 0x01, 0x00, 0x48, 0x00, 0x48, 0x00, 0x00, 0xff, 0xdb, 0x00, 0x43,
  0x00, 0x08, 0x06, 0x06, 0x07, 0x06, 0x05, 0x08, 0x07, 0x07, 0x07, 0x09,
  0x09, 0x08, 0x0a, 0x0c, 0x14, 0x0d, 0x0c, 0x0b, 0x0b, 0x0c, 0x19, 0x12,
  0x13, 0x0f, 0xff, 0xd9,
]).toString("base64");

class MockTryOnService implements TryOnService {
  public lastTryOnReq: TryOnRequest | null = null;
  public lastRefineReq: RefineRequest | null = null;

  async generateTryOn(req: TryOnRequest): Promise<TryOnResult> {
    this.lastTryOnReq = req;
    const catalog = new CatalogRepository();
    return {
      interactionId: "int_mock_001",
      imageBase64: TINY_VALID_JPEG_B64,
      mimeType: "image/jpeg",
      barberSpec: buildBarberSpec(catalog, req.haircut, req.beard, req.modifiers),
    };
  }

  async refineTryOn(req: RefineRequest): Promise<RefineResult> {
    this.lastRefineReq = req;
    return {
      interactionId: "int_mock_002",
      imageBase64: TINY_VALID_JPEG_B64,
      mimeType: "image/jpeg",
    };
  }
}

describe("Barbieri Backend API", () => {
  const token = "test-app-token-123";
  let server: http.Server;
  let baseUrl = "";
  const mockService = new MockTryOnService();
  const catalog = new CatalogRepository();

  before(async () => {
    const config: AppConfig = {
      port: 0,
      geminiApiKey: "unused-in-test",
      appToken: token,
      modelId: "gemini-nano-banana-2.1",
      rateLimitWindowMs: 60_000,
      rateLimitMax: 50,
      apkDownloadUrl: "https://example.com/barbieri-android.apk",
      maxImageBytes: 6 * 1024 * 1024,
    };

    const app = createApp(config, catalog, mockService);
    server = http.createServer(app);
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const addr = server.address();
    if (addr && typeof addr === "object") {
      baseUrl = `http://127.0.0.1:${addr.port}`;
    }
  });

  after(async () => {
    await new Promise<void>((resolve) => server.close(() => resolve()));
  });

  it("GET /health returns ok with model and catalog version", async () => {
    const res = await fetch(`${baseUrl}/health`);
    assert.equal(res.status, 200);
    const body = (await res.json()) as { status: string; model: string; catalogVersion: string };
    assert.equal(body.status, "ok");
    assert.equal(body.model, "gemini-nano-banana-2.1");
    assert.equal(body.catalogVersion, "1.0.0");
  });

  it("GET /download returns Spanish HTML containing configured APK URL", async () => {
    const res = await fetch(`${baseUrl}/download`);
    assert.equal(res.status, 200);
    const html = await res.text();
    assert.match(html, /Barbieri/);
    assert.match(html, /https:\/\/example\.com\/barbieri-android\.apk/);
  });

  it("GET /api/v1/catalog returns 14 haircuts and 10 beards", async () => {
    const res = await fetch(`${baseUrl}/api/v1/catalog`);
    assert.equal(res.status, 200);
    const body = (await res.json()) as { haircuts: unknown[]; beards: unknown[] };
    assert.equal(body.haircuts.length, 14);
    assert.equal(body.beards.length, 10);
  });

  it("POST /api/v1/try-on rejects missing app token with 401", async () => {
    const res = await fetch(`${baseUrl}/api/v1/try-on`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        photoBase64: TINY_VALID_JPEG_B64,
        haircutId: "mid_fade_crop",
        beardId: "stubble_3day",
      }),
    });
    assert.equal(res.status, 401);
  });

  it("POST /api/v1/try-on rejects keep_hair + keep_beard with no modifiers", async () => {
    const res = await fetch(`${baseUrl}/api/v1/try-on`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Barbieri-App-Key": token,
      },
      body: JSON.stringify({
        photoBase64: TINY_VALID_JPEG_B64,
        haircutId: "keep_hair",
        beardId: "keep_beard",
      }),
    });
    assert.equal(res.status, 400);
    const body = (await res.json()) as { error: string };
    assert.equal(body.error, "no_change_selected");
  });

  it("POST /api/v1/try-on rejects invalid image magic bytes", async () => {
    const fakeBytes = Buffer.from("not-a-real-image-payload-padding-1234567890").toString("base64");
    const res = await fetch(`${baseUrl}/api/v1/try-on`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Barbieri-App-Key": token,
      },
      body: JSON.stringify({
        photoBase64: fakeBytes,
        haircutId: "mid_fade_crop",
        beardId: "short_boxed",
      }),
    });
    assert.equal(res.status, 400);
    const body = (await res.json()) as { error: string };
    assert.equal(body.error, "invalid_image");
  });

  it("POST /api/v1/try-on succeeds and returns barberSpec", async () => {
    const res = await fetch(`${baseUrl}/api/v1/try-on`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Barbieri-App-Key": token,
      },
      body: JSON.stringify({
        photoBase64: TINY_VALID_JPEG_B64,
        haircutId: "mid_fade_crop",
        beardId: "short_boxed",
        modifiers: {
          fadeType: "alto",
          freeNote: "línea natural",
        },
      }),
    });
    assert.equal(res.status, 200);
    const body = (await res.json()) as TryOnResult;
    assert.equal(body.interactionId, "int_mock_001");
    assert.equal(body.barberSpec.haircutName, "French Crop");
    assert.equal(body.barberSpec.beardName, "Barba Corta Perfilada");
    assert.equal(body.barberSpec.fadeLabel, "Alto");
    assert.ok(body.barberSpec.notes.some((n) => n.includes("línea natural")));
  });

  it("POST /api/v1/refine succeeds with previousInteractionId and fallback image", async () => {
    const res = await fetch(`${baseUrl}/api/v1/refine`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Barbieri-App-Key": token,
      },
      body: JSON.stringify({
        previousInteractionId: "int_mock_001",
        instruction: "Fade más alto",
        fallbackImageBase64: TINY_VALID_JPEG_B64,
      }),
    });
    assert.equal(res.status, 200);
    const body = (await res.json()) as RefineResult;
    assert.equal(body.interactionId, "int_mock_002");
    assert.equal(mockService.lastRefineReq?.instruction, "Fade más alto");
  });

  it("buildTryOnPrompt preserves identity and includes reference indices cleanly", () => {
    const hair = catalog.getHaircutById("low_fade_textured")!;
    const beard = catalog.getBeardById("clean_shaven")!;
    const prompt = buildTryOnPrompt(
      catalog,
      hair,
      beard,
      { fadeType: "skin", hairColor: "castano" },
      true,
      false
    );
    assert.match(prompt, /Image 1/);
    assert.match(prompt, /Image 2/);
    assert.match(prompt, /clean-shaven/i);
    assert.match(prompt, /skin fade/i);
  });
});
