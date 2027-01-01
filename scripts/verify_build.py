#!/usr/bin/env python3
"""Verifies the built Copy&Paste&Repeat remapped jar and prints hashes/integrity details."""
from __future__ import annotations

import hashlib
import io
import json
import sys
import zipfile
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
JAR = ROOT / "build/libs/copy_paste_repeat-1.0.0.jar"
NS = "copy_paste_repeat"

REQUIRED = [
    "fabric.mod.json",
    f"assets/{NS}/icon.png",
    f"assets/{NS}/items/copy_paste_wand.json",
    f"assets/{NS}/models/item/wand_copy.json",
    f"assets/{NS}/models/item/wand_paste_block.json",
    f"assets/{NS}/models/item/wand_paste_entity.json",
    f"assets/{NS}/textures/item/wand_copy.png",
    f"assets/{NS}/textures/item/wand_paste_block.png",
    f"assets/{NS}/textures/item/wand_paste_entity.png",
    f"assets/{NS}/lang/en_us.json",
    f"data/{NS}/recipe/copy_paste_wand.json",
    f"data/{NS}/advancement/recipes/copy_paste_wand.json",
    "com/copypasterepeat/CopyPasteRepeatMod.class",
    "com/copypasterepeat/item/CopyPasteWandItem.class",
    "com/copypasterepeat/item/ModItems.class",
    "com/copypasterepeat/event/CprEvents.class",
    "com/copypasterepeat/command/CprCommands.class",
    "com/copypasterepeat/config/CprConfig.class",
    "com/copypasterepeat/wand/CopyPasteService.class",
    "com/copypasterepeat/wand/WandData.class",
]


def fail(msg: str) -> None:
    print(f"JAR_VERIFY: FAIL: {msg}")
    raise SystemExit(1)


def main() -> None:
    if not JAR.is_file():
        fail(f"missing jar {JAR}")
    raw = JAR.read_bytes()
    print(f"JAR: {JAR}")
    print(f"JAR_BYTES: {len(raw)}")
    print(f"JAR_SHA256: {hashlib.sha256(raw).hexdigest()}")
    with zipfile.ZipFile(io.BytesIO(raw)) as zf:
        bad = zf.testzip()
        if bad is not None:
            fail(f"corrupt zip entry {bad}")
        names = set(zf.namelist())
        for req in REQUIRED:
            if req not in names:
                fail(f"missing entry {req}")
        print(f"ENTRIES: {len(names)} (all {len(REQUIRED)} required entries present)")

        mod = json.loads(zf.read("fabric.mod.json"))
        if mod.get("id") != NS or mod.get("version") != "1.0.0":
            fail("fabric.mod.json id/version mismatch")
        if mod.get("icon") != f"assets/{NS}/icon.png":
            fail("fabric.mod.json icon path mismatch")
        main_eps = mod.get("entrypoints", {}).get("main", [])
        if main_eps != ["com.copypasterepeat.CopyPasteRepeatMod"]:
            fail(f"unexpected main entrypoint: {main_eps}")
        if "client" in mod.get("entrypoints", {}):
            fail("unexpected client entrypoint")
        if mod.get("environment") != "*":
            fail("mod should be environment * (dedicated-server safe)")
        print(f"MOD_JSON: id={mod['id']} version={mod['version']} entrypoint={main_eps[0]} environment={mod['environment']}")

        recipe = json.loads(zf.read(f"data/{NS}/recipe/copy_paste_wand.json"))
        if recipe.get("type") != "minecraft:crafting_shaped":
            fail("recipe type mismatch")
        if recipe.get("pattern") != ["III", "ISI", "III"]:
            fail(f"unexpected recipe pattern {recipe.get('pattern')}")
        if recipe.get("result") != {"count": 1, "id": f"{NS}:copy_paste_wand"}:
            fail(f"unexpected recipe result {recipe.get('result')}")
        if recipe.get("key", {}).get("I") != "minecraft:iron_ingot" or recipe.get("key", {}).get("S") != "minecraft:stick":
            fail("unexpected recipe ingredients")
        print("RECIPE: crafting_shaped III/ISI/III, 8 iron ingots + 1 stick -> copy_paste_wand (1.21.11 id/count result format)")

        adv = json.loads(zf.read(f"data/{NS}/advancement/recipes/copy_paste_wand.json"))
        if adv.get("rewards", {}).get("recipes") != [f"{NS}:copy_paste_wand"]:
            fail("advancement reward mismatch")
        print("ADVANCEMENT: recipe unlock advancement valid")

        item_def = json.loads(zf.read(f"assets/{NS}/items/copy_paste_wand.json"))
        model = item_def.get("model", {})
        if model.get("type") != "minecraft:select" or model.get("property") != "minecraft:custom_model_data":
            fail(f"unexpected item definition model selector: {model.get('type')} / {model.get('property')}")
        cases = {c["when"]: c["model"]["model"] for c in model.get("cases", [])}
        expected_cases = {
            "copy": f"{NS}:item/wand_copy",
            "paste_block": f"{NS}:item/wand_paste_block",
            "paste_entity": f"{NS}:item/wand_paste_entity",
        }
        if cases != expected_cases:
            fail(f"unexpected item select cases: {cases}")
        if model.get("fallback", {}).get("model") != f"{NS}:item/wand_copy":
            fail("unexpected item model fallback")
        for name in ("wand_copy", "wand_paste_block", "wand_paste_entity"):
            m = json.loads(zf.read(f"assets/{NS}/models/item/{name}.json"))
            if m.get("parent") != "minecraft:item/generated" or m.get("textures", {}).get("layer0") != f"{NS}:item/{name}":
                fail(f"bad model {name}: {m}")
        print("ITEM_MODEL: top-level model/select property=minecraft:custom_model_data cases=copy,paste_block,paste_entity fallback=wand_copy")

        lang = json.loads(zf.read(f"assets/{NS}/lang/en_us.json"))
        for key in ("item.copy_paste_repeat.copy_paste_wand", "tooltip.copy_paste_repeat.mode",
                    "tooltip.copy_paste_repeat.hint.copy", "message.copy_paste_repeat.copied_block",
                    "message.copy_paste_repeat.error.players", "command.copy_paste_repeat.no_wand"):
            if key not in lang:
                fail(f"missing lang key {key}")
        print(f"LANG: en_us.json valid ({len(lang)} keys)")

        hashes = {}
        for name in ("wand_copy", "wand_paste_block", "wand_paste_entity"):
            data = zf.read(f"assets/{NS}/textures/item/{name}.png")
            img = Image.open(io.BytesIO(data))
            if img.size != (16, 16) or img.mode != "RGBA":
                fail(f"{name}.png must be 16x16 RGBA, got {img.size} {img.mode}")
            alpha = list(img.getchannel("A").tobytes())
            transparent = sum(1 for a in alpha if a == 0)
            opaque = sum(1 for a in alpha if a == 255)
            if transparent == 0 or opaque < 80:
                fail(f"{name}.png alpha invalid (transparent={transparent}, opaque={opaque})")
            raw_px = img.tobytes()
            outline = sum(1 for i in range(0, len(raw_px), 4) if tuple(raw_px[i:i + 4]) == (21, 24, 34, 255))
            if outline < 20:
                fail(f"{name}.png missing crisp dark outline pixels")
            sha = hashlib.sha256(data).hexdigest()
            hashes[name] = sha
            print(f"TEXTURE {name}.png: 16x16 RGBA transparent={transparent} opaque={opaque} outline={outline} sha256={sha}")
        if len(set(hashes.values())) != 3:
            fail("item textures are not distinct")
        icon = Image.open(io.BytesIO(zf.read(f"assets/{NS}/icon.png")))
        if icon.size != (64, 64) or icon.mode != "RGBA":
            fail(f"icon.png must be 64x64 RGBA, got {icon.size} {icon.mode}")
        print(f"ICON icon.png: 64x64 RGBA sha256={hashlib.sha256(zf.read(f'assets/{NS}/icon.png')).hexdigest()}")

        client_refs = []
        class_files = [n for n in sorted(names) if n.endswith(".class")]
        for name in class_files:
            data = zf.read(name)
            for needle in (b"net/minecraft/client", b"net.minecraft.client", b"com/mojang/blaze3d"):
                if needle in data:
                    client_refs.append((name, needle.decode()))
        if client_refs:
            fail(f"client-only references found in common classes: {client_refs}")
        print(f"CLIENT_ISOLATION: scanned {len(class_files)} .class files, zero net.minecraft.client / blaze3d references")

        extra_entries = sorted(n for n in names if n.startswith("com/copypasterepeat/") and n.endswith(".class"))
        print(f"CLASSES: {', '.join(Path(n).stem for n in extra_entries)}")
    print("JAR_VERIFY: OK")


if __name__ == "__main__":
    main()
