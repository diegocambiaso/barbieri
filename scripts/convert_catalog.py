#!/usr/bin/env python3
"""Convert raw Nano Banana catalog portraits to optimized WebP (Android) and JPEG (backend refs)."""

import json
import shutil
from pathlib import Path
from PIL import Image, ImageOps

REPO_ROOT = Path(__file__).resolve().parent.parent
CATALOG_PATH = REPO_ROOT / "catalog" / "catalog.json"
RAW_DIR = Path(__file__).resolve().parent / "raw"
ANDROID_OUT = REPO_ROOT / "android" / "app" / "src" / "main" / "assets" / "catalog"
BACKEND_REFS_OUT = REPO_ROOT / "backend" / "catalog-refs"
BACKEND_CATALOG_OUT = REPO_ROOT / "backend" / "catalog.json"

TARGET_W, TARGET_H = 512, 640  # Exact 3:4 portrait (actually 4:5? No, 480x640 is 3:4!)


def find_raw(style_id: str) -> Path:
    for ext in (".png", ".jpg", ".jpeg", ".webp"):
        candidate = RAW_DIR / f"{style_id}{ext}"
        if candidate.exists() and candidate.stat().st_size > 8000:
            return candidate
    raise FileNotFoundError(f"Missing raw image for style '{style_id}' in {RAW_DIR}")


def center_crop_resize(img: Image.Image, target_w: int, target_h: int) -> Image.Image:
    img = ImageOps.exif_transpose(img).convert("RGB")
    src_w, src_h = img.size
    target_ratio = target_w / target_h
    src_ratio = src_w / src_h

    if src_ratio > target_ratio:
        new_w = int(src_h * target_ratio)
        left = (src_w - new_w) // 2
        img = img.crop((left, 0, left + new_w, src_h))
    elif src_ratio < target_ratio:
        new_h = int(src_w / target_ratio)
        top = max(0, int((src_h - new_h) * 0.3))  # slight upward bias for head headroom
        if top + new_h > src_h:
            top = src_h - new_h
        img = img.crop((0, top, src_w, top + new_h))

    return img.resize((target_w, target_h), Image.Resampling.LANCZOS)


def main() -> None:
    import sys

    allow_missing = "--allow-missing" in sys.argv[1:]
    ANDROID_OUT.mkdir(parents=True, exist_ok=True)
    BACKEND_REFS_OUT.mkdir(parents=True, exist_ok=True)

    catalog = json.loads(CATALOG_PATH.read_text(encoding="utf-8"))
    styles = [s for s in (catalog["haircuts"] + catalog["beards"]) if s.get("hasGeneratedPortrait")]

    total_webp = 0
    total_jpg = 0
    count = 0
    missing = []

    for item in styles:
        style_id = item["id"]
        try:
            raw_path = find_raw(style_id)
        except FileNotFoundError:
            if allow_missing:
                missing.append(style_id)
                print(f"[miss] {style_id}: raw file not yet generated")
                continue
            raise
        with Image.open(raw_path) as im:
            processed = center_crop_resize(im, TARGET_W, TARGET_H)

            webp_path = ANDROID_OUT / f"{style_id}.webp"
            processed.save(webp_path, format="WEBP", quality=82, method=6)
            webp_sz = webp_path.stat().st_size
            total_webp += webp_sz

            jpg_path = BACKEND_REFS_OUT / f"{style_id}.jpg"
            processed.save(jpg_path, format="JPEG", quality=84, optimize=True)
            jpg_sz = jpg_path.stat().st_size
            total_jpg += jpg_sz

            count += 1
            print(f"[ok] {style_id}: webp={webp_sz // 1024}KB jpg={jpg_sz // 1024}KB")

    shutil.copy2(CATALOG_PATH, ANDROID_OUT / "catalog.json")
    shutil.copy2(CATALOG_PATH, BACKEND_CATALOG_OUT)

    print(
        f"Converted {count} portraits ({len(missing)} missing) -> "
        f"WebP total: {total_webp / (1024 * 1024):.2f} MB | "
        f"JPG total: {total_jpg / (1024 * 1024):.2f} MB"
    )
    if missing:
        print("Missing:", ", ".join(missing))


if __name__ == "__main__":
    main()
