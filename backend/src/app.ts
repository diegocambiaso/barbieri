import fs from "node:fs";
import path from "node:path";
import cors from "cors";
import express, { type Request, type Response, type NextFunction } from "express";
import helmet from "helmet";
import { z } from "zod";
import { CatalogRepository } from "./catalog";
import type { AppConfig } from "./config";
import {
  ApiServiceError,
  hasActiveModifier,
  type TryOnService,
} from "./gemini";
import {
  createAppTokenMiddleware,
  createTryOnRateLimiter,
  decodeAndValidateImageBase64,
} from "./middleware";

const TryOnSchema = z.object({
  photoBase64: z.string().min(32),
  haircutId: z.string().min(1).max(64),
  beardId: z.string().min(1).max(64),
  modifiers: z
    .object({
      fadeType: z.string().max(32).optional(),
      topLength: z.string().max(32).optional(),
      hairColor: z.string().max(32).optional(),
      freeNote: z.string().max(240).optional(),
    })
    .optional()
    .default({}),
});

const RefineSchema = z.object({
  previousInteractionId: z.string().max(256).optional(),
  instruction: z.string().trim().min(2).max(240),
  fallbackImageBase64: z.string().optional(),
});

function escapeHtmlAttr(url: string): string {
  return url
    .replace(/&/g, "&amp;")
    .replace(/"/g, "&quot;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;");
}

export function createApp(
  config: AppConfig,
  catalog: CatalogRepository,
  tryOnService: TryOnService
) {
  const app = express();
  app.set("trust proxy", 1);

  app.use(
    helmet({
      contentSecurityPolicy: {
        directives: {
          defaultSrc: ["'self'"],
          styleSrc: ["'self'", "'unsafe-inline'"],
          imgSrc: ["'self'", "data:"],
        },
      },
    })
  );
  app.use(cors());
  app.use(express.json({ limit: "10mb" }));

  const downloadTemplatePath = path.resolve(__dirname, "..", "public", "download.html");
  const sendDownloadPage = (_req: Request, res: Response): void => {
    try {
      const html = fs
        .readFileSync(downloadTemplatePath, "utf-8")
        .replace(/__APK_DOWNLOAD_URL__/g, escapeHtmlAttr(config.apkDownloadUrl));
      res.setHeader("Content-Type", "text/html; charset=utf-8");
      res.status(200).send(html);
    } catch {
      res.status(500).send("Página de descarga no disponible.");
    }
  };

  app.get("/", sendDownloadPage);
  app.get("/download", sendDownloadPage);

  app.get("/health", (_req: Request, res: Response) => {
    res.status(200).json({
      status: "ok",
      service: "barbieri-api",
      model: config.modelId,
      catalogVersion: catalog.data.version,
    });
  });

  const apiRouter = express.Router();
  apiRouter.use(createTryOnRateLimiter(config.rateLimitWindowMs, config.rateLimitMax));

  apiRouter.get("/catalog", (_req: Request, res: Response) => {
    res.status(200).json(catalog.data);
  });

  apiRouter.use(createAppTokenMiddleware(config.appToken));

  apiRouter.post("/try-on", async (req: Request, res: Response) => {
    const parsed = TryOnSchema.safeParse(req.body);
    if (!parsed.success) {
      res.status(400).json({
        error: "invalid_request",
        message: "Datos incompletos o inválidos para la prueba virtual.",
      });
      return;
    }

    const { photoBase64, haircutId, beardId, modifiers } = parsed.data;
    const haircut = catalog.getHaircutById(haircutId);
    const beard = catalog.getBeardById(beardId);
    if (!haircut || !beard) {
      res.status(400).json({
        error: "invalid_style",
        message: "El corte de cabello o estilo de barba seleccionado no existe.",
      });
      return;
    }

    if (haircut.isKeepCurrent && beard.isKeepCurrent && !hasActiveModifier(modifiers)) {
      res.status(400).json({
        error: "no_change_selected",
        message: "Selecciona un corte de cabello, un estilo de barba o algún ajuste antes de probar.",
      });
      return;
    }

    const validatedImage = decodeAndValidateImageBase64(photoBase64, config.maxImageBytes);
    if (!validatedImage.ok) {
      res.status(400).json({
        error: "invalid_image",
        message: validatedImage.message,
      });
      return;
    }

    try {
      const result = await tryOnService.generateTryOn({
        photoBase64: validatedImage.value.cleanBase64,
        photoMimeType: validatedImage.value.mimeType,
        haircut,
        beard,
        modifiers,
      });

      res.status(200).json(result);
    } catch (err) {
      if (err instanceof ApiServiceError) {
        res.status(err.statusCode).json({ error: err.code, message: err.message });
        return;
      }
      console.error("try-on unexpected error");
      res.status(500).json({
        error: "internal_error",
        message: "Ocurrió un error inesperado al procesar la imagen.",
      });
    }
  });

  apiRouter.post("/refine", async (req: Request, res: Response) => {
    const parsed = RefineSchema.safeParse(req.body);
    if (!parsed.success) {
      res.status(400).json({
        error: "invalid_request",
        message: "Describe el retoque que deseas aplicar.",
      });
      return;
    }

    const { previousInteractionId, instruction, fallbackImageBase64 } = parsed.data;
    let fallbackClean: string | undefined;
    let fallbackMime: "image/jpeg" | "image/png" | undefined;

    if (fallbackImageBase64) {
      const check = decodeAndValidateImageBase64(fallbackImageBase64, config.maxImageBytes);
      if (!check.ok) {
        res.status(400).json({
          error: "invalid_fallback_image",
          message: check.message,
        });
        return;
      }
      fallbackClean = check.value.cleanBase64;
      fallbackMime = check.value.mimeType;
    }

    if (!previousInteractionId && !fallbackClean) {
      res.status(400).json({
        error: "missing_context",
        message: "Se requiere una vista previa previa para aplicar el retoque.",
      });
      return;
    }

    try {
      const result = await tryOnService.refineTryOn({
        previousInteractionId,
        instruction,
        fallbackImageBase64: fallbackClean,
        fallbackMimeType: fallbackMime,
      });
      res.status(200).json(result);
    } catch (err) {
      if (err instanceof ApiServiceError) {
        res.status(err.statusCode).json({ error: err.code, message: err.message });
        return;
      }
      console.error("refine unexpected error");
      res.status(500).json({
        error: "internal_error",
        message: "Ocurrió un error inesperado al aplicar el retoque.",
      });
    }
  });

  app.use("/api/v1", apiRouter);

  app.use((err: Error, _req: Request, res: Response, _next: NextFunction) => {
    if ("type" in err && (err as { type?: string }).type === "entity.too.large") {
      res.status(413).json({
        error: "payload_too_large",
        message: "La fotografía es demasiado pesada. Intenta con una imagen más ligera.",
      });
      return;
    }
    res.status(500).json({
      error: "internal_error",
      message: "Error interno del servidor.",
    });
  });

  return app;
}
