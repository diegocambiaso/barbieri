import { GoogleGenAI } from "@google/genai";
import type { CatalogRepository, StyleItem } from "./catalog";

export interface TryOnModifiers {
  fadeType?: string;
  topLength?: string;
  hairColor?: string;
  freeNote?: string;
}

export interface BarberSpec {
  title: string;
  haircutName: string;
  beardName: string;
  fadeLabel: string;
  topLengthLabel: string;
  hairColorLabel: string;
  guardSuggestion: string;
  stylingTip: string;
  maintenance: string;
  notes: string[];
}

export interface TryOnRequest {
  photoBase64: string;
  photoMimeType: "image/jpeg" | "image/png";
  haircut: StyleItem;
  beard: StyleItem;
  modifiers: TryOnModifiers;
}

export interface TryOnResult {
  interactionId: string;
  imageBase64: string;
  mimeType: string;
  barberSpec: BarberSpec;
}

export interface RefineRequest {
  previousInteractionId?: string;
  instruction: string;
  fallbackImageBase64?: string;
  fallbackMimeType?: "image/jpeg" | "image/png";
}

export interface RefineResult {
  interactionId: string;
  imageBase64: string;
  mimeType: string;
}

export class ApiServiceError extends Error {
  constructor(
    public readonly statusCode: number,
    public readonly code: string,
    message: string
  ) {
    super(message);
    this.name = "ApiServiceError";
  }
}

export interface TryOnService {
  generateTryOn(req: TryOnRequest): Promise<TryOnResult>;
  refineTryOn(req: RefineRequest): Promise<RefineResult>;
}

export function hasActiveModifier(modifiers: TryOnModifiers): boolean {
  const fadeActive = Boolean(modifiers.fadeType && modifiers.fadeType !== "ninguno");
  const lenActive = Boolean(modifiers.topLength && modifiers.topLength !== "default");
  const colorActive = Boolean(modifiers.hairColor && modifiers.hairColor !== "natural");
  const noteActive = Boolean(modifiers.freeNote && modifiers.freeNote.trim().length > 0);
  return fadeActive || lenActive || colorActive || noteActive;
}

export function buildBarberSpec(
  catalog: CatalogRepository,
  haircut: StyleItem,
  beard: StyleItem,
  modifiers: TryOnModifiers
): BarberSpec {
  const fade = catalog.getFadeById(modifiers.fadeType);
  const topLength = catalog.getTopLengthById(modifiers.topLength);
  const color = catalog.getColorById(modifiers.hairColor);

  const fadeLabel = fade && fade.id !== "ninguno" ? fade.label : "Según el corte";
  const topLengthLabel =
    topLength && topLength.id !== "default" ? topLength.label : "Según el corte";
  const hairColorLabel = color && color.id !== "natural" ? color.label : "Natural";

  const guardParts: string[] = [];
  if (!haircut.isKeepCurrent) {
    guardParts.push(`Cabello: ${haircut.barberSpec.guardSuggestion}`);
  } else {
    guardParts.push("Cabello: mantener largo actual");
  }
  if (!beard.isKeepCurrent) {
    guardParts.push(`Barba: ${beard.barberSpec.guardSuggestion}`);
  } else {
    guardParts.push("Barba: mantener estilo actual");
  }

  const tips: string[] = [];
  if (!haircut.isKeepCurrent) tips.push(haircut.barberSpec.stylingTip);
  if (!beard.isKeepCurrent) tips.push(beard.barberSpec.stylingTip);

  const notes: string[] = [];
  if (fade && fade.id !== "ninguno") notes.push(`Fade solicitado: ${fade.label}`);
  if (topLength && topLength.id !== "default")
    notes.push(`Largo superior: ${topLength.label}`);
  if (color && color.id !== "natural") notes.push(`Tono deseado: ${color.label}`);
  if (modifiers.freeNote?.trim()) {
    notes.push(`Indicaciones: ${modifiers.freeNote.trim()}`);
  }

  let title = `${haircut.name} + ${beard.name}`;
  if (haircut.isKeepCurrent && !beard.isKeepCurrent) {
    title = `Barba: ${beard.name}`;
  } else if (!haircut.isKeepCurrent && beard.isKeepCurrent) {
    title = `Corte: ${haircut.name}`;
  }

  const maintenance =
    haircut.isKeepCurrent && !beard.isKeepCurrent
      ? beard.barberSpec.maintenance
      : !haircut.isKeepCurrent && beard.isKeepCurrent
        ? haircut.barberSpec.maintenance
        : `${haircut.barberSpec.maintenance} (cabello) · ${beard.barberSpec.maintenance} (barba)`;

  return {
    title,
    haircutName: haircut.name,
    beardName: beard.name,
    fadeLabel,
    topLengthLabel,
    hairColorLabel,
    guardSuggestion: guardParts.join(" | "),
    stylingTip: tips.join(" "),
    maintenance,
    notes,
  };
}

export function buildTryOnPrompt(
  catalog: CatalogRepository,
  haircut: StyleItem,
  beard: StyleItem,
  modifiers: TryOnModifiers,
  hasHairRef: boolean,
  hasBeardRef: boolean
): string {
  const fade = catalog.getFadeById(modifiers.fadeType);
  const topLength = catalog.getTopLengthById(modifiers.topLength);
  const color = catalog.getColorById(modifiers.hairColor);

  const lines: string[] = [
    "You are an expert photorealistic barbershop visual retoucher.",
    "Image 1 is the user's real photo. Preserve the person's EXACT identity from Image 1:",
    "- Keep identical face shape, eyes, eyebrows, nose, ears, lips, skin tone, natural skin texture, age, scars, moles, and expression.",
    "- Keep identical head pose, camera framing, glasses or accessories (if any), clothing, shoulders, background, lighting direction, color temperature, and shadows.",
    "- Only modify the hair and/or facial hair explicitly requested below.",
  ];

  let nextImageIndex = 2;
  let hairRefIdx: number | null = null;
  let beardRefIdx: number | null = null;
  if (hasHairRef) {
    hairRefIdx = nextImageIndex++;
  }
  if (hasBeardRef) {
    beardRefIdx = nextImageIndex++;
  }

  // Hair instructions
  if (haircut.isKeepCurrent) {
    const hairExtras: string[] = [];
    if (fade?.prompt) hairExtras.push(fade.prompt);
    if (topLength?.prompt) hairExtras.push(topLength.prompt);
    if (color?.prompt) hairExtras.push(`change hair color to ${color.prompt}`);
    if (hairExtras.length > 0) {
      lines.push(
        `HAIR: Keep the user's existing hairstyle structure from Image 1, applying only these requested adjustments: ${hairExtras.join(", ")}.`
      );
    } else {
      lines.push(`HAIR: ${haircut.promptDescription}`);
    }
  } else {
    const modParts: string[] = [];
    if (fade?.prompt) modParts.push(fade.prompt);
    if (topLength?.prompt) modParts.push(topLength.prompt);
    if (color?.prompt) modParts.push(`colored in ${color.prompt}`);
    const refNote = hairRefIdx
      ? ` Use Image ${hairRefIdx} strictly as a hairstyle reference for the silhouette, fade height, and hair texture (do NOT copy the face or skin from Image ${hairRefIdx}).`
      : "";
    lines.push(
      `HAIR: Replace the hairstyle of the person in Image 1 with ${haircut.promptDescription}${modParts.length > 0 ? ", " + modParts.join(", ") : ""}.${refNote} Keep the hair color matching the person's natural hair from Image 1 unless a different color was explicitly requested. Make the hairline and sideburn transition look completely natural on the user's forehead and temples.`
    );
  }

  // Beard instructions
  if (beard.isKeepCurrent) {
    lines.push(`BEARD: ${beard.promptDescription}`);
  } else if (beard.isCleanShaven) {
    lines.push(
      `BEARD: ${beard.promptDescription} Reconstruct natural skin tone, pores, and matching shadows seamlessly across the lower face, jaw, and neck.`
    );
  } else {
    const beardRefNote = beardRefIdx
      ? ` Use Image ${beardRefIdx} strictly as a facial hair shape, length, and density reference (do NOT copy the face or hair from Image ${beardRefIdx}).`
      : "";
    lines.push(
      `BEARD: Change the facial hair of the person in Image 1 to ${beard.promptDescription}.${beardRefNote} Match the facial hair color naturally to the person's hair color and skin lighting from Image 1.`
    );
  }

  if (modifiers.freeNote?.trim()) {
    lines.push(`USER EXTRA STYLING NOTE: "${modifiers.freeNote.trim()}" (apply subtly and naturally without altering identity or background).`);
  }

  lines.push(
    "Output a single natural photorealistic photograph with realistic hair strands, seamless scalp and cheek blending, no text, no watermarks, no collages, no borders, and no artificial CGI look."
  );

  return lines.join("\n");
}

function extractImage(interaction: {
  output_image?: { data?: string | null; mime_type?: string | null } | null;
  steps?: Array<{
    type?: string;
    content?: Array<{ type?: string; data?: string | null; mime_type?: string | null }>;
  }>;
}): { data: string; mimeType: string } | null {
  if (interaction?.output_image?.data) {
    return {
      data: interaction.output_image.data,
      mimeType: interaction.output_image.mime_type || "image/png",
    };
  }
  for (const step of interaction?.steps ?? []) {
    if (step.type !== "model_output") continue;
    for (const content of step.content ?? []) {
      if (content.type === "image" && content.data) {
        return {
          data: content.data,
          mimeType: content.mime_type || "image/png",
        };
      }
    }
  }
  return null;
}

function mapGeminiError(err: unknown): ApiServiceError {
  if (err instanceof ApiServiceError) return err;
  const anyErr = err as { status?: number; code?: string | number; message?: string; name?: string };
  const msg = String(anyErr?.message || "");
  const status = Number(anyErr?.status || 0);

  if (anyErr?.name === "AbortError" || msg.toLowerCase().includes("timeout")) {
    return new ApiServiceError(
      504,
      "generation_timeout",
      "La generación tardó demasiado. Intenta nuevamente en unos segundos."
    );
  }
  if (status === 429 || msg.includes("429") || msg.toLowerCase().includes("quota")) {
    return new ApiServiceError(
      429,
      "quota_exceeded",
      "La cuota de generación está temporalmente ocupada. Intenta en un minuto."
    );
  }
  if (status === 401 || status === 403) {
    return new ApiServiceError(
      502,
      "upstream_auth_error",
      "Error de configuración del servicio de generación de imágenes."
    );
  }
  if (msg.toLowerCase().includes("safety") || msg.toLowerCase().includes("prohibited") || msg.toLowerCase().includes("blocked")) {
    return new ApiServiceError(
      422,
      "image_rejected",
      "No pudimos procesar esa foto. Prueba con una foto frontal clara de un solo rostro."
    );
  }
  return new ApiServiceError(
    502,
    "upstream_error",
    "No fue posible generar la vista previa en este momento. Intenta de nuevo."
  );
}

export class NanoBananaService implements TryOnService {
  private readonly client: GoogleGenAI;

  constructor(
    apiKey: string,
    private readonly modelId: string,
    private readonly catalog: CatalogRepository
  ) {
    this.client = new GoogleGenAI({
      apiKey,
      httpOptions: { timeout: 120_000 },
    });
  }

  async generateTryOn(req: TryOnRequest): Promise<TryOnResult> {
    const hairRef =
      !req.haircut.isKeepCurrent && req.haircut.hasGeneratedPortrait
        ? this.catalog.loadCatalogReferenceImage(req.haircut.id)
        : null;
    const beardRef =
      !req.beard.isKeepCurrent && !req.beard.isCleanShaven && req.beard.hasGeneratedPortrait
        ? this.catalog.loadCatalogReferenceImage(req.beard.id)
        : null;

    const promptText = buildTryOnPrompt(
      this.catalog,
      req.haircut,
      req.beard,
      req.modifiers,
      Boolean(hairRef),
      Boolean(beardRef)
    );

    const input: Array<Record<string, unknown>> = [
      {
        type: "image",
        data: req.photoBase64,
        mime_type: req.photoMimeType,
      },
    ];
    if (hairRef) {
      input.push({
        type: "image",
        data: hairRef.data,
        mime_type: hairRef.mimeType,
      });
    }
    if (beardRef) {
      input.push({
        type: "image",
        data: beardRef.data,
        mime_type: beardRef.mimeType,
      });
    }
    input.push({ type: "text", text: promptText });

    try {
      const interaction = await this.client.interactions.create({
        model: this.modelId,
        input: input as never,
        response_format: {
          type: "image",
          aspect_ratio: "3:4",
          image_size: "1K",
        },
      });

      const img = extractImage(interaction as never);
      if (!img) {
        throw new ApiServiceError(
          422,
          "no_image_generated",
          "El modelo no pudo generar el cambio sobre esta foto. Prueba con mejor iluminación y el rostro centrado."
        );
      }

      return {
        interactionId: interaction.id ?? "",
        imageBase64: img.data,
        mimeType: img.mimeType,
        barberSpec: buildBarberSpec(this.catalog, req.haircut, req.beard, req.modifiers),
      };
    } catch (err) {
      throw mapGeminiError(err);
    }
  }

  async refineTryOn(req: RefineRequest): Promise<RefineResult> {
    const refinePrompt = [
      "Apply this targeted barbering refinement to the previous edited portrait:",
      `"${req.instruction.trim()}"`,
      "Preserve the exact same person's identity, face, pose, clothing, lighting, background, and every other detail that was not asked to change.",
      "Keep hair and beard strands natural and photorealistic with seamless skin blending. No text or watermarks.",
    ].join(" ");

    if (req.previousInteractionId) {
      try {
        const interaction = await this.client.interactions.create({
          model: this.modelId,
          previous_interaction_id: req.previousInteractionId,
          input: refinePrompt,
          response_format: {
            type: "image",
            aspect_ratio: "3:4",
            image_size: "1K",
          },
        });
        const img = extractImage(interaction as never);
        if (img) {
          return {
            interactionId: interaction.id ?? "",
            imageBase64: img.data,
            mimeType: img.mimeType,
          };
        }
      } catch (err) {
        // Fallback to single-turn image edit only if fallback image was provided
        if (!req.fallbackImageBase64) {
          throw mapGeminiError(err);
        }
      }
    }

    if (!req.fallbackImageBase64) {
      throw new ApiServiceError(
        400,
        "missing_refine_context",
        "No hay imagen previa ni sesión activa para aplicar el retoque."
      );
    }

    try {
      const interaction = await this.client.interactions.create({
        model: this.modelId,
        input: [
          {
            type: "image",
            data: req.fallbackImageBase64,
            mime_type: req.fallbackMimeType ?? "image/jpeg",
          },
          { type: "text", text: refinePrompt },
        ] as never,
        response_format: {
          type: "image",
          aspect_ratio: "3:4",
          image_size: "1K",
        },
      });
      const img = extractImage(interaction as never);
      if (!img) {
        throw new ApiServiceError(
          422,
          "no_image_generated",
          "No fue posible aplicar ese retoque. Intenta describirlo de otra forma."
        );
      }
      return {
        interactionId: interaction.id ?? "",
        imageBase64: img.data,
        mimeType: img.mimeType,
      };
    } catch (err) {
      throw mapGeminiError(err);
    }
  }
}
