import crypto from "node:crypto";
import type { NextFunction, Request, Response } from "express";
import rateLimit from "express-rate-limit";

export function createAppTokenMiddleware(expectedToken: string) {
  return (req: Request, res: Response, next: NextFunction): void => {
    if (!expectedToken) {
      next();
      return;
    }
    const provided = req.header("X-Barbieri-App-Key") ?? "";
    const expectedBuf = Buffer.from(expectedToken, "utf-8");
    const providedBuf = Buffer.from(provided, "utf-8");

    if (
      expectedBuf.length !== providedBuf.length ||
      !crypto.timingSafeEqual(expectedBuf, providedBuf)
    ) {
      res.status(401).json({
        error: "unauthorized",
        message: "Token de aplicación inválido o ausente.",
      });
      return;
    }
    next();
  };
}

export function createTryOnRateLimiter(windowMs: number, max: number) {
  return rateLimit({
    windowMs,
    max,
    standardHeaders: true,
    legacyHeaders: false,
    message: {
      error: "rate_limit_exceeded",
      message: "Has alcanzado el límite temporal de pruebas. Intenta nuevamente en unos minutos.",
    },
  });
}

export interface DecodedImageInfo {
  bytes: Buffer;
  mimeType: "image/jpeg" | "image/png";
  cleanBase64: string;
}

export function decodeAndValidateImageBase64(
  rawBase64: string,
  maxBytes: number
): { ok: true; value: DecodedImageInfo } | { ok: false; message: string } {
  const stripped = rawBase64.replace(/^data:image\/(jpeg|jpg|png);base64,/i, "").replace(/\s+/g, "");
  if (!stripped || stripped.length < 32) {
    return { ok: false, message: "La imagen enviada está vacía o incompleta." };
  }

  // Approximate decoded byte length before allocation
  const approxBytes = Math.floor((stripped.length * 3) / 4);
  if (approxBytes > maxBytes) {
    return {
      ok: false,
      message: `La imagen supera el tamaño máximo permitido (${Math.round(maxBytes / (1024 * 1024))} MB).`,
    };
  }

  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(stripped)) {
    return { ok: false, message: "Formato base64 de imagen inválido." };
  }

  const bytes = Buffer.from(stripped, "base64");
  if (bytes.length > maxBytes) {
    return {
      ok: false,
      message: `La imagen supera el tamaño máximo permitido (${Math.round(maxBytes / (1024 * 1024))} MB).`,
    };
  }

  // Magic bytes check for JPEG (FF D8 FF) and PNG (89 50 4E 47 0D 0A 1A 0A)
  const isJpeg =
    bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff;
  const isPng =
    bytes.length >= 8 &&
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47 &&
    bytes[4] === 0x0d &&
    bytes[5] === 0x0a &&
    bytes[6] === 0x1a &&
    bytes[7] === 0x0a;

  if (!isJpeg && !isPng) {
    return {
      ok: false,
      message: "Solo se admiten fotografías en formato JPEG o PNG válidas.",
    };
  }

  return {
    ok: true,
    value: {
      bytes,
      mimeType: isJpeg ? "image/jpeg" : "image/png",
      cleanBase64: stripped,
    },
  };
}
