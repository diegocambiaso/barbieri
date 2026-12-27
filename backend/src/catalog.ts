import fs from "node:fs";
import path from "node:path";

export interface BarberSpecTemplate {
  guardSuggestion: string;
  stylingTip: string;
  maintenance: string;
}

export interface StyleItem {
  id: string;
  name: string;
  subtitle: string;
  category: string;
  description: string;
  barberSpec: BarberSpecTemplate;
  promptDescription: string;
  studioPrompt: string;
  hasGeneratedPortrait: boolean;
  isKeepCurrent: boolean;
  isCleanShaven: boolean;
}

export interface ModifierOption {
  id: string;
  label: string;
  prompt: string;
}

export interface CategoryOption {
  id: string;
  label: string;
}

export interface CatalogData {
  version: string;
  haircuts: StyleItem[];
  beards: StyleItem[];
  hairCategories: CategoryOption[];
  beardCategories: CategoryOption[];
  fadeTypes: ModifierOption[];
  topLengths: ModifierOption[];
  hairColors: ModifierOption[];
  quickRefinements: string[];
}

export class CatalogRepository {
  public readonly data: CatalogData;
  private readonly haircutMap: Map<string, StyleItem>;
  private readonly beardMap: Map<string, StyleItem>;
  private readonly fadeMap: Map<string, ModifierOption>;
  private readonly topLengthMap: Map<string, ModifierOption>;
  private readonly colorMap: Map<string, ModifierOption>;
  private readonly refsDir: string;
  private readonly refCache = new Map<string, { data: string; mimeType: string }>();

  constructor(catalogPath?: string, refsDir?: string) {
    const backendRoot = path.resolve(__dirname, "..");
    const resolvedCatalogPath =
      catalogPath ??
      (fs.existsSync(path.join(backendRoot, "catalog.json"))
        ? path.join(backendRoot, "catalog.json")
        : path.resolve(backendRoot, "..", "catalog", "catalog.json"));

    this.refsDir = refsDir ?? path.join(backendRoot, "catalog-refs");
    const raw = fs.readFileSync(resolvedCatalogPath, "utf-8");
    this.data = JSON.parse(raw) as CatalogData;

    this.haircutMap = new Map(this.data.haircuts.map((h) => [h.id, h]));
    this.beardMap = new Map(this.data.beards.map((b) => [b.id, b]));
    this.fadeMap = new Map(this.data.fadeTypes.map((f) => [f.id, f]));
    this.topLengthMap = new Map(this.data.topLengths.map((l) => [l.id, l]));
    this.colorMap = new Map(this.data.hairColors.map((c) => [c.id, c]));
  }

  getHaircutById(id: string): StyleItem | undefined {
    return this.haircutMap.get(id);
  }

  getBeardById(id: string): StyleItem | undefined {
    return this.beardMap.get(id);
  }

  getFadeById(id?: string): ModifierOption | undefined {
    if (!id) return undefined;
    return this.fadeMap.get(id);
  }

  getTopLengthById(id?: string): ModifierOption | undefined {
    if (!id) return undefined;
    return this.topLengthMap.get(id);
  }

  getColorById(id?: string): ModifierOption | undefined {
    if (!id) return undefined;
    return this.colorMap.get(id);
  }

  loadCatalogReferenceImage(id: string): { data: string; mimeType: string } | null {
    if (this.refCache.has(id)) {
      return this.refCache.get(id) ?? null;
    }
    // Guard against path traversal
    if (!/^[a-z0-9_]+$/.test(id)) return null;

    const jpgPath = path.join(this.refsDir, `${id}.jpg`);
    if (fs.existsSync(jpgPath)) {
      const entry = {
        data: fs.readFileSync(jpgPath).toString("base64"),
        mimeType: "image/jpeg",
      };
      this.refCache.set(id, entry);
      return entry;
    }
    const pngPath = path.join(this.refsDir, `${id}.png`);
    if (fs.existsSync(pngPath)) {
      const entry = {
        data: fs.readFileSync(pngPath).toString("base64"),
        mimeType: "image/png",
      };
      this.refCache.set(id, entry);
      return entry;
    }
    return null;
  }
}
