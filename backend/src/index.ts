import { createApp } from "./app";
import { CatalogRepository } from "./catalog";
import { loadConfig } from "./config";
import { NanoBananaService } from "./gemini";

const config = loadConfig();

if (!config.geminiApiKey) {
  console.error("FATAL: GEMINI_API_KEY is not configured.");
  process.exit(1);
}

const catalog = new CatalogRepository();
const tryOnService = new NanoBananaService(config.geminiApiKey, config.modelId, catalog);
const app = createApp(config, catalog, tryOnService);

app.listen(config.port, "0.0.0.0", () => {
  console.log(
    `Barbieri API listening on port ${config.port} (model=${config.modelId}, catalog=${catalog.data.version}, tokenAuth=${Boolean(config.appToken)})`
  );
});
