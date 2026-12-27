import { GoogleGenAI } from "@google/genai";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");
const CATALOG_PATH = path.join(REPO_ROOT, "catalog", "catalog.json");
const RAW_DIR = path.join(__dirname, "raw");
const MODEL_ID = "gemini-nano-banana-2.1";
const CONCURRENCY = 3;
const MAX_RETRIES = 3;

const args = new Set(process.argv.slice(2));
const force = args.has("--force");
const onlyArg = process.argv.find((a) => a.startsWith("--only="));
const onlyIds = onlyArg
  ? new Set(onlyArg.slice("--only=".length).split(",").map((s) => s.trim()).filter(Boolean))
  : null;

if (!process.env.GEMINI_API_KEY) {
  console.error("Error: GEMINI_API_KEY environment variable is not set.");
  process.exit(1);
}

fs.mkdirSync(RAW_DIR, { recursive: true });

const catalog = JSON.parse(fs.readFileSync(CATALOG_PATH, "utf-8"));
const allStyles = [...catalog.haircuts, ...catalog.beards].filter((item) => {
  if (!item.hasGeneratedPortrait) return false;
  if (onlyIds && !onlyIds.has(item.id)) return false;
  return true;
});

const ai = new GoogleGenAI({
  httpOptions: { timeout: 120_000 },
});

function buildEditorialPrompt(item) {
  const isBeard = catalog.beards.some((b) => b.id === item.id);
  const framingNote = isBeard
    ? "Slightly closer chest-up portrait focusing crisply on the jawline, mustache, beard texture, and cheek lines."
    : "Head-and-shoulders portrait showing the full top crown, hairline, temples, and sides clearly with balanced headroom.";

  return [
    "High-end editorial barbershop lookbook studio portrait photography of",
    item.studioPrompt + ".",
    framingNote,
    "Three-quarter slightly turned front angle looking calmly at the camera, relaxed confident natural expression.",
    "Wearing a simple matte black crewneck t-shirt.",
    "Deep matte charcoal seamless studio backdrop (#151412).",
    "Dramatic warm directional key light with subtle warm bronze rim lighting highlighting hair and beard strands cleanly.",
    "Shot on 85mm f/2.0 full-frame portrait lens, ultra-natural realistic skin texture and pores, sharp focus on hair strands.",
    "No text, no labels, no logos, no watermarks, no borders, no split screen, no props."
  ].join(" ");
}

function extractImageFromInteraction(interaction) {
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

function findExistingRaw(id) {
  for (const ext of [".png", ".jpg", ".jpeg", ".webp"]) {
    const p = path.join(RAW_DIR, `${id}${ext}`);
    if (fs.existsSync(p) && fs.statSync(p).size > 8000) return p;
  }
  return null;
}

async function generateOne(item) {
  if (!force) {
    const existing = findExistingRaw(item.id);
    if (existing) {
      console.log(`[skip] ${item.id} already exists (${path.basename(existing)})`);
      return { id: item.id, status: "skipped" };
    }
  }

  const prompt = buildEditorialPrompt(item);
  let lastError = null;

  for (let attempt = 1; attempt <= MAX_RETRIES; attempt++) {
    try {
      console.log(`[gen ] ${item.id} (attempt ${attempt}/${MAX_RETRIES})...`);
      const interaction = await ai.interactions.create({
        model: MODEL_ID,
        input: prompt,
        response_format: {
          type: "image",
          aspect_ratio: "3:4",
          image_size: "1K",
        },
      });

      const img = extractImageFromInteraction(interaction);
      if (!img) {
        throw new Error(`No image returned for ${item.id}`);
      }

      const ext = img.mimeType.includes("jpeg") || img.mimeType.includes("jpg") ? ".jpg" : ".png";
      const outPath = path.join(RAW_DIR, `${item.id}${ext}`);
      fs.writeFileSync(outPath, Buffer.from(img.data, "base64"));
      const kb = Math.round(fs.statSync(outPath).size / 1024);
      console.log(`[done] ${item.id} -> ${path.basename(outPath)} (${kb} KB)`);
      return { id: item.id, status: "generated" };
    } catch (err) {
      lastError = err;
      const msg = err?.message || String(err);
      const status = err?.status || err?.code || "";
      console.warn(`[warn] ${item.id} attempt ${attempt} failed (${status}): ${msg}`);
      if (attempt < MAX_RETRIES) {
        const delayMs = 2000 * Math.pow(2, attempt - 1);
        await new Promise((r) => setTimeout(r, delayMs));
      }
    }
  }

  console.error(`[fail] ${item.id} failed after ${MAX_RETRIES} attempts`);
  throw lastError;
}

async function runPool(items, limit) {
  const queue = [...items];
  const results = [];
  const workers = Array.from({ length: Math.min(limit, queue.length) }, async () => {
    while (queue.length > 0) {
      const next = queue.shift();
      if (!next) break;
      const res = await generateOne(next);
      results.push(res);
    }
  });
  await Promise.all(workers);
  return results;
}

console.log(`Generating ${allStyles.length} catalog portraits using ${MODEL_ID} (concurrency=${CONCURRENCY}, force=${force})`);
const started = Date.now();
const results = await runPool(allStyles, CONCURRENCY);
const elapsed = ((Date.now() - started) / 1000).toFixed(1);
const genCount = results.filter((r) => r.status === "generated").length;
const skipCount = results.filter((r) => r.status === "skipped").length;
console.log(`Complete in ${elapsed}s: ${genCount} generated, ${skipCount} skipped.`);
