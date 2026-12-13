#!/usr/bin/env python3
"""Builds downloadable per-game subtitle ZIP packs and regenerates packs/catalog.json.

Merges:
  1) Built-in practical packs from app/src/main/assets/default_packs/<asset_dir>/
  2) Optional user/community full FarsiSaz files placed in packs/custom/<pack_id>/
     (supports .srt, .vtt, .json, .txt, .oxt, .csv, or nested .zip archives)

Outputs:
  - packs/dist/<pack_id>.zip
  - packs/catalog.json (uses relative downloadUrl `dist/<pack_id>.zip` so any fork works out of the box)
"""

from __future__ import annotations

import json
import os
import re
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS_BASE = ROOT / "app" / "src" / "main" / "assets" / "default_packs"
CUSTOM_BASE = ROOT / "packs" / "custom"
DIST_DIR = ROOT / "packs" / "dist"
CATALOG_PATH = ROOT / "packs" / "catalog.json"

GAMES = [
    {
        "packId": "gtav_farsi_default",
        "assetDir": "gta_v",
        "title": "GTA V",
        "titleFa": "جی‌تی‌ای ۵ (لوس سانتوس)",
        "descriptionFa": "دیالوگ‌های مایکل، فرانکلین و ترور + منوها، تنظیمات، راهنمای کلیدها و پیامک‌های گوشی",
    },
    {
        "packId": "gta_iv_farsi",
        "assetDir": "gta_iv",
        "title": "GTA IV",
        "titleFa": "جی‌تی‌ای ۴ (لیبرتی سیتی)",
        "descriptionFa": "دیالوگ‌های نیکو و رومن + پیامک‌ها، منوها و راهنمای لیبرتی سیتی",
    },
    {
        "packId": "rdr2_farsi",
        "assetDir": "rdr2",
        "title": "Red Dead Redemption 2",
        "titleFa": "رد دد ردمپشن ۲ (کامل با نامه‌ها و جانبی)",
        "descriptionFa": "دیالوگ‌های آرتور و دارودسته، مأموریت‌های جانبی، نامه‌ها، دفترچه خاطرات، منوها و کنترل اسب",
    },
    {
        "packId": "tomb_raider_2013",
        "assetDir": "tomb_raider_2013",
        "title": "Tomb Raider (2013)",
        "titleFa": "تامب رایدر ۲۰۱۳ (جزیره یاماتای)",
        "descriptionFa": "دیالوگ‌های لارا و راث + دفترچه‌ها، اسناد یاماتای، منوها و راهنمای بقا",
    },
    {
        "packId": "rise_tomb_raider",
        "assetDir": "rise_tomb_raider",
        "title": "Rise of the Tomb Raider",
        "titleFa": "رایز آو د تامب رایدر (سیبری و کیتژ)",
        "descriptionFa": "دیالوگ‌های لارا و جیکوب + اسناد کیتژ، سنگ‌نوشته‌ها، منوها و مأموریت‌های جانبی",
    },
    {
        "packId": "shadow_tomb_raider",
        "assetDir": "shadow_tomb_raider",
        "title": "Shadow of the Tomb Raider",
        "titleFa": "شدو آو د تامب رایدر (پایتیتی و پرو)",
        "descriptionFa": "دیالوگ‌های لارا، جونا و اونوراتو + کُدکس‌های مایا، منوها و راهنمای مقبره‌ها",
    },
    {
        "packId": "re7_biohazard",
        "assetDir": "re7_biohazard",
        "title": "Resident Evil 7: Biohazard",
        "titleFa": "رزیدنت اویل ۷: بایوهازارد",
        "descriptionFa": "دیالوگ‌های ایتن، میا و خانواده بیکر + پرونده‌ها، معماها، منوها و راهنمای بقا",
    },
    {
        "packId": "re8_village",
        "assetDir": "re8_village",
        "title": "Resident Evil Village",
        "titleFa": "رزیدنت اویل ویلیج (۸)",
        "descriptionFa": "دیالوگ‌های ایتن، کریس، دوک و لردها + پرونده‌های قلعه، منوها و راهنمای ساخت‌وساز",
    },
]

TEXT_EXTS = {".json", ".txt", ".srt", ".vtt", ".oxt", ".csv", ".tsv", ".xml"}


def count_cues_in_text(filename: str, text: str) -> int:
    ext = Path(filename).suffix.lower()
    if ext == ".json":
        try:
            data = json.loads(text)
            if isinstance(data, list):
                return len(data)
            if isinstance(data, dict):
                if isinstance(data.get("cues"), list):
                    return len(data["cues"])
                return len(data)
        except Exception:
            pass
    if ext in {".srt", ".vtt"}:
        return len(re.findall(r"-->", text))
    # Pipe / tab / key=value lines
    count = 0
    for line in text.splitlines():
        s = line.strip()
        if not s or s.startswith("#") or s.startswith("//"):
            continue
        if "|" in s or "=" in s or "\t" in s:
            count += 1
    return count


def build_all() -> None:
    DIST_DIR.mkdir(parents=True, exist_ok=True)
    catalog_games = []

    for game in GAMES:
        pack_id = game["packId"]
        asset_dir = ASSETS_BASE / game["assetDir"]
        custom_dir = CUSTOM_BASE / pack_id
        zip_path = DIST_DIR / f"{pack_id}.zip"

        total_cues = 0
        added_arcnames: set[str] = set()

        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
            # 1) Include built-in practical pack files
            if asset_dir.is_dir():
                for file_path in sorted(asset_dir.rglob("*")):
                    if not file_path.is_file():
                        continue
                    rel = file_path.relative_to(asset_dir).as_posix()
                    raw_bytes = file_path.read_bytes()
                    zf.writestr(rel, raw_bytes)
                    added_arcnames.add(rel)
                    if file_path.suffix.lower() in TEXT_EXTS:
                        total_cues += count_cues_in_text(rel, raw_bytes.decode("utf-8", errors="ignore"))

            # 2) Merge optional custom/full FarsiSaz files dropped into packs/custom/<packId>/
            if custom_dir.is_dir():
                for file_path in sorted(custom_dir.rglob("*")):
                    if not file_path.is_file() or file_path.name == ".gitkeep" or file_path.name.lower() == "readme.md":
                        continue
                    if file_path.suffix.lower() == ".zip":
                        # Unpack inner zip entries into custom/<zip_stem>/...
                        with zipfile.ZipFile(file_path, "r") as inner:
                            for member in inner.infolist():
                                if member.is_dir():
                                    continue
                                rel = f"custom/{file_path.stem}/{member.filename.lstrip('/')}"
                                if rel in added_arcnames:
                                    continue
                                data = inner.read(member.filename)
                                zf.writestr(rel, data)
                                added_arcnames.add(rel)
                                if Path(rel).suffix.lower() in TEXT_EXTS:
                                    total_cues += count_cues_in_text(rel, data.decode("utf-8", errors="ignore"))
                    else:
                        rel = f"custom/{file_path.relative_to(custom_dir).as_posix()}"
                        if rel in added_arcnames:
                            continue
                        raw_bytes = file_path.read_bytes()
                        zf.writestr(rel, raw_bytes)
                        added_arcnames.add(rel)
                        if file_path.suffix.lower() in TEXT_EXTS:
                            total_cues += count_cues_in_text(rel, raw_bytes.decode("utf-8", errors="ignore"))

        size_mb = round(max(0.01, zip_path.stat().st_size / (1024.0 * 1024.0)), 2)
        catalog_games.append(
            {
                "packId": pack_id,
                "title": game["title"],
                "titleFa": game["titleFa"],
                "downloadUrl": f"dist/{pack_id}.zip",
                "cueCount": total_cues,
                "sizeMb": size_mb,
                "descriptionFa": game["descriptionFa"],
            }
        )

    catalog = {
        "schemaVersion": 1,
        "hubName": "XboxSub Official Subtitle Pack Hub",
        "games": catalog_games,
    }
    CATALOG_PATH.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Built {len(catalog_games)} packs -> {CATALOG_PATH}")
    for item in catalog_games:
        print(f"  - {item['packId']}: {item['cueCount']} cues ({item['sizeMb']} MB)")


if __name__ == "__main__":
    build_all()
