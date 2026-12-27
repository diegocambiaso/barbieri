export interface AppConfig {
  port: number;
  geminiApiKey: string;
  appToken: string;
  modelId: string;
  rateLimitWindowMs: number;
  rateLimitMax: number;
  apkDownloadUrl: string;
  maxImageBytes: number;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  return {
    port: Number(env.PORT) || 8080,
    geminiApiKey: env.GEMINI_API_KEY?.trim() || "",
    appToken: env.BARBIERI_APP_TOKEN?.trim() || "",
    modelId: env.MODEL_ID?.trim() || "gemini-nano-banana-2.1",
    rateLimitWindowMs: Number(env.RATE_LIMIT_WINDOW_MS) || 15 * 60 * 1000,
    rateLimitMax: Number(env.RATE_LIMIT_MAX) || 25,
    apkDownloadUrl:
      env.APK_DOWNLOAD_URL?.trim() ||
      "https://github.com/diegocambiaso/barbieri/releases/latest/download/barbieri-android.apk",
    maxImageBytes: 6 * 1024 * 1024, // 6 MB decoded limit
  };
}
