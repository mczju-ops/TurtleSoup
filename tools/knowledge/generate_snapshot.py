#!/usr/bin/env python3
"""Compile the versioned Java Edition 26.2 TurtleSoup knowledge snapshot.

Inputs are the official 26.2 data generator output (recipes, loot, tags, worldgen),
the official vanilla server jar (structure NBT templates and English names), the
official Chinese language asset, and ``vanilla-runtime.json`` produced by
``VanillaProbe.java`` from an official 26.2 server jar.

The script is intentionally strict: any dangling ID, missing coverage, malformed
location, empty difficulty pool, missing color, or unresolved leaf fails the build.
"""

from __future__ import annotations

import argparse
import collections
import concurrent.futures
import gzip
import hashlib
import json
import math
import re
import struct
import sys
import urllib.request
import zipfile
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parents[2]
COLORS = ["white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
          "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"]
TECHNICAL_EXCLUSIONS = {
    "minecraft:air", "minecraft:cave_air", "minecraft:void_air",
    "minecraft:barrier", "minecraft:light", "minecraft:structure_block",
    "minecraft:structure_void", "minecraft:jigsaw", "minecraft:command_block",
    "minecraft:chain_command_block", "minecraft:repeating_command_block",
    "minecraft:debug_stick", "minecraft:knowledge_book", "minecraft:petrified_oak_slab",
    "minecraft:allow", "minecraft:deny", "minecraft:border", "minecraft:end_gateway",
    "minecraft:end_portal", "minecraft:nether_portal",
}
INPUT_PROCESSES = {
    "crafting": "合成", "furnace": "熔炉熔炼", "blasting": "高炉", "smoking": "烟熏炉",
    "campfire": "营火烹饪", "stonecutting": "切石", "smithing": "锻造", "brewing": "酿造",
    "villager_buy": "村民收购", "piglin_barter": "猪灵以物易物投入",
}
OUTPUT_PROCESSES = {
    "crafting": "合成", "furnace": "熔炉熔炼", "blasting": "高炉", "smoking": "烟熏炉",
    "campfire": "营火烹饪", "stonecutting": "切石", "smithing": "锻造", "brewing": "酿造",
    "villager_sell": "村民出售", "piglin_barter": "猪灵以物易物所得", "mob_drop": "生物掉落",
    "fishing": "钓鱼", "archaeology": "考古",
}
RECIPE_PROCESS = {
    "crafting_shaped": "crafting", "crafting_shapeless": "crafting",
    "crafting_transmute": "crafting", "crafting_dye": "crafting", "crafting_imbue": "crafting",
    "crafting_decorated_pot": "crafting", "crafting_special_bannerduplicate": "crafting",
    "crafting_special_bookcloning": "crafting", "crafting_special_firework_rocket": "crafting",
    "crafting_special_firework_star": "crafting", "crafting_special_firework_star_fade": "crafting",
    "crafting_special_mapextending": "crafting", "crafting_special_repairitem": "crafting",
    "crafting_special_shielddecoration": "crafting", "smelting": "furnace",
    "blasting": "blasting", "smoking": "smoking", "campfire_cooking": "campfire",
    "stonecutting": "stonecutting", "smithing_transform": "smithing", "smithing_trim": "smithing",
}
TAG_CATEGORY_ALLOWLIST = [
    ("logs", "原木/菌柄/竹块"), ("planks", "木板"), ("leaves", "树叶"), ("saplings", "树苗"),
    ("flowers", "花"), ("small_flowers", "小型花"), ("wool", "羊毛"), ("wool_carpets", "羊毛地毯"),
    ("glazed_terracotta", "带釉陶瓦"), ("banners", "旗帜"), ("beds", "床"), ("signs", "告示牌"),
    ("hanging_signs", "悬挂式告示牌"), ("buttons", "按钮"), ("doors", "门"), ("trapdoors", "活板门"),
    ("fences", "栅栏"), ("fence_gates", "栅栏门"), ("slabs", "台阶"), ("stairs", "楼梯"),
    ("walls", "墙"), ("boats", "船"), ("chests", "箱子"), ("shulker_boxes", "潜影盒"),
    ("ores", "矿石"), ("coals", "煤炭"), ("fishes", "鱼"), ("arrows", "箭"),
]
STRUCTURE_LABELS = {
    "ancient_city": "远古城市", "bastion_remnant": "堡垒遗迹", "buried_treasure": "埋藏的宝藏",
    "desert_pyramid": "沙漠神殿", "end_city": "末地城", "fortress": "下界要塞",
    "igloo": "雪屋", "jungle_pyramid": "丛林神庙", "mansion": "林地府邸",
    "mineshaft": "废弃矿井", "mineshaft_mesa": "恶地废弃矿井", "monument": "海底神殿",
    "nether_fossil": "下界化石", "ocean_ruin_cold": "寒带海底废墟", "ocean_ruin_warm": "热带海底废墟",
    "pillager_outpost": "掠夺者前哨站", "ruined_portal": "废弃传送门",
    "ruined_portal_desert": "沙漠废弃传送门", "ruined_portal_jungle": "丛林废弃传送门",
    "ruined_portal_mountain": "山地废弃传送门", "ruined_portal_nether": "下界废弃传送门",
    "ruined_portal_ocean": "海洋废弃传送门", "ruined_portal_swamp": "沼泽废弃传送门",
    "shipwreck": "沉船", "shipwreck_beached": "搁浅的船", "stronghold": "要塞",
    "swamp_hut": "沼泽小屋", "trail_ruins": "古迹废墟", "trial_chambers": "试炼密室",
    "village_desert": "沙漠村庄", "village_plains": "平原村庄", "village_savanna": "热带草原村庄",
    "village_snowy": "雪原村庄", "village_taiga": "针叶林村庄",
}
DIMENSION_LABELS = {"minecraft:overworld": "主世界", "minecraft:the_nether": "下界", "minecraft:the_end": "末地"}
NONJIGSAW_TEMPLATE_PREFIXES = {
    "end_city": ["end_city/"], "igloo": ["igloo/"], "mansion": ["woodland_mansion/"],
    "nether_fossil": ["nether_fossils/", "fossil/"], "ocean_ruin_cold": ["underwater_ruin/"],
    "ocean_ruin_warm": ["underwater_ruin/"], "pillager_outpost": ["pillager_outpost/"],
    "shipwreck": ["shipwreck/"], "shipwreck_beached": ["shipwreck/"],
}
# Structures generated by Java code rather than a data-referenced template pool.
# Every entry is an audited rule; loot is attached separately below.
MANUAL_STRUCTURE_BLOCKS = {
    "stronghold": ["stone", "stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks",
                   "chiseled_stone_bricks", "oak_planks", "oak_fence", "oak_door", "iron_bars",
                   "end_portal_frame", "stone_stairs", "stone_brick_stairs", "stone_slab",
                   "cobblestone", "andesite", "diorite", "granite", "dirt", "gravel", "bookshelf",
                   "torch", "chest", "spawner", "water", "lava", "infested_stone",
                   "infested_cobblestone", "infested_stone_bricks", "infested_mossy_stone_bricks",
                   "infested_cracked_stone_bricks", "infested_chiseled_stone_bricks"],
    "monument": ["prismarine", "prismarine_bricks", "dark_prismarine", "sea_lantern", "water",
                 "gravel", "sand", "dirt", "clay", "sponge", "wet_sponge", "gold_block",
                 "prismarine_stairs", "prismarine_slab", "prismarine_brick_stairs",
                 "prismarine_brick_slab", "dark_prismarine_stairs", "dark_prismarine_slab"],
    "desert_pyramid": ["sandstone", "cut_sandstone", "chiseled_sandstone", "smooth_sandstone",
                       "sandstone_slab", "sandstone_stairs", "orange_terracotta", "blue_terracotta",
                       "stone_pressure_plate", "chest", "sand", "water", "suspicious_sand"],
    "jungle_pyramid": ["cobblestone", "mossy_cobblestone", "chiseled_stone_bricks", "stone_bricks",
                       "dispenser", "tripwire", "tripwire_hook", "lever", "chest", "vine"],
    "swamp_hut": ["oak_planks", "oak_log", "oak_fence", "oak_stairs", "glass_pane",
                  "crafting_table", "cauldron", "flower_pot", "redstone_lamp", "torch"],
    "mineshaft": ["oak_planks", "oak_fence", "rail", "cobweb", "stone", "dirt", "gravel",
                  "deepslate", "chest", "torch", "water"],
    "mineshaft_mesa": ["oak_planks", "oak_fence", "rail", "cobweb", "stone", "dirt", "gravel",
                       "deepslate", "chest", "torch", "water"],
    "fortress": ["nether_bricks", "nether_brick_fence", "nether_brick_stairs", "netherrack",
                 "lava", "soul_sand", "nether_wart_block", "magma_block", "chest", "spawner",
                 "nether_brick_slab"],
    "ocean_ruin_cold": ["suspicious_gravel"],
    "trail_ruins": ["suspicious_sand", "suspicious_gravel"],
}
STRUCTURE_LOOT_RULES = {
    "ancient_city": ["ancient_city", "ancient_city_ice_box"],
    "bastion_remnant": ["bastion_bridge", "bastion_hoglin_stable", "bastion_other", "bastion_treasure"],
    "buried_treasure": ["buried_treasure"], "desert_pyramid": ["desert_pyramid"],
    "end_city": ["end_city_treasure"], "fortress": ["nether_bridge"], "igloo": ["igloo_chest"],
    "jungle_pyramid": ["jungle_temple", "jungle_temple_dispenser"],
    "mansion": ["woodland_mansion"], "mineshaft": ["abandoned_mineshaft"],
    "mineshaft_mesa": ["abandoned_mineshaft"], "ocean_ruin_cold": ["underwater_ruin_big", "underwater_ruin_small"],
    "ocean_ruin_warm": ["underwater_ruin_big", "underwater_ruin_small"],
    "pillager_outpost": ["pillager_outpost"], "ruined_portal": ["ruined_portal"],
    "ruined_portal_desert": ["ruined_portal"], "ruined_portal_jungle": ["ruined_portal"],
    "ruined_portal_mountain": ["ruined_portal"], "ruined_portal_nether": ["ruined_portal"],
    "ruined_portal_ocean": ["ruined_portal"], "ruined_portal_swamp": ["ruined_portal"],
    "shipwreck": ["shipwreck_map", "shipwreck_supply", "shipwreck_treasure"],
    "shipwreck_beached": ["shipwreck_map", "shipwreck_supply"],
    "stronghold": ["stronghold_corridor", "stronghold_crossing", "stronghold_library"],
    "trial_chambers": ["trial_chambers/"],
    "village_desert": ["village/"], "village_plains": ["village/"], "village_savanna": ["village/"],
    "village_snowy": ["village/"], "village_taiga": ["village/"],
}
# These are ordinary survival acquisition paths that are implemented in Java rather
# than represented by a recipe/loot/trade JSON file. Each claim is deliberately narrow.
SURVIVAL_RULES = {
    "minecraft:written_book": "write in a book and quill",
    "minecraft:writable_book": "craft from book, feather and ink sac",
    "minecraft:filled_map": "cartography table or explorer map",
    "minecraft:tipped_arrow": "craft arrows with a lingering potion",
    "minecraft:dragon_breath": "collect with a glass bottle during the dragon fight",
    "minecraft:honeycomb": "shear a full beehive or loot trial chambers",
    "minecraft:experience_bottle": "trade with a cleric or loot",
    "minecraft:debug_stick": "excluded: operator utility",
    "minecraft:trident": "drowned drop",
    "minecraft:heavy_core": "ominous trial chamber vault",
    "minecraft:trial_key": "trial chamber entrance chest",
    "minecraft:ominous_trial_key": "ominous vault or trial spawner reward",
    "minecraft:ominous_bottle": "raid captain or trial chamber reward",
    "minecraft:goat_horn": "goat ramming drop",
    "minecraft:nautilus_shell": "drowned, fishing or treasure",
    "minecraft:sniffer_egg": "sniffer laying an egg",
    "minecraft:elytra": "item frame in an end city ship",
    "minecraft:nether_star": "wither drop",
    "minecraft:chorus_plant": "chorus growth in the end",
    "minecraft:frogspawn": "frog breeding",
    "minecraft:salmon_bucket": "bucket a salmon",
    "minecraft:cod_bucket": "bucket a cod",
    "minecraft:pufferfish_bucket": "bucket a pufferfish",
    "minecraft:tropical_fish_bucket": "bucket a tropical fish",
    "minecraft:axolotl_bucket": "bucket an axolotl",
    "minecraft:tadpole_bucket": "bucket a tadpole",
    "minecraft:resin_clump": "creaking heart drop",
    "minecraft:music_disc_pigstep": "bastion remnant loot",
    "minecraft:music_disc_otherside": "stronghold or ancient city loot",
    "minecraft:music_disc_5": "craft from disc fragment 5",
    "minecraft:music_disc_relic": "trail ruins archaeology",
    "minecraft:music_disc_creator": "trial chamber ominous vault",
    "minecraft:music_disc_creator_music_box": "trial chamber ominous vault",
    "minecraft:music_disc_precipice": "trial chamber vault",
    "minecraft:music_disc_tears": "trial chamber vault",
    "minecraft:music_disc_lava_chicken": "trial chamber ominous vault",
    "minecraft:sulfur_cube_bucket": "bucket a sulfur cube",
    "minecraft:book": "craft from paper and leather",
    "minecraft:firework_rocket": "craft from paper, gunpowder and a firework star",
    "minecraft:firework_star": "craft from gunpowder and a dye",
    "minecraft:suspicious_stew": "craft with a bowl and a flower",
    "minecraft:glass_bottle": "craft from glass",
    "minecraft:ominous_bottle": "raid captain or trial chamber reward",
}
CONTAINER_BLOCKS = {
    "chest", "trapped_chest", "copper_chest", "exposed_copper_chest", "weathered_copper_chest",
    "oxidized_copper_chest", "waxed_copper_chest", "waxed_exposed_copper_chest",
    "waxed_weathered_copper_chest", "waxed_oxidized_copper_chest", "barrel", "hopper", "dispenser",
    "dropper", "furnace", "blast_furnace", "smoker", "brewing_stand", "crafter", "decorated_pot",
    "lectern", "chiseled_bookshelf", "shulker_box",
}
CONTAINER_BLOCKS.update({f"{c}_shulker_box" for c in COLORS})
CONTAINER_BLOCKS.update({f"{w}_shelf" for w in
                         ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove",
                          "cherry", "pale_oak", "bamboo", "crimson", "warped"]})
BOW_USE = "true"


def norm(s: str) -> str:
    return s if ":" in s else "minecraft:" + s


def short(s: str) -> str:
    return s.split(":", 1)[1] if ":" in s else s


def read_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def walk_strings(obj):
    if isinstance(obj, str):
        yield obj
    elif isinstance(obj, dict):
        for k, v in obj.items():
            yield from walk_strings(k)
            yield from walk_strings(v)
    elif isinstance(obj, list):
        for v in obj:
            yield from walk_strings(v)


def walk_dicts(obj):
    if isinstance(obj, dict):
        yield obj
        for v in obj.values():
            yield from walk_dicts(v)
    elif isinstance(obj, list):
        for v in obj:
            yield from walk_dicts(v)


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def semantic_version(v: str):
    parts = re.findall(r"\d+", v)
    return tuple(int(x) for x in parts) if parts else (0,)


def version_family(v: str) -> str:
    nums = re.findall(r"\d+", v)
    if not nums:
        return "1.0"
    if int(nums[0]) == 0:
        return "1.0"
    if len(nums) >= 2:
        return f"{int(nums[0])}.{int(nums[1])}"
    return str(int(nums[0]))


# ---- NBT: only what structure templates need ---------------------------------

def parse_nbt(data: bytes):
    if data[:2] == b"\x1f\x8b":
        data = gzip.decompress(data)
    pos = 0

    def u(fmt, n):
        nonlocal pos
        value = struct.unpack_from(">" + fmt, data, pos)[0]
        pos += n
        return value

    def string():
        nonlocal pos
        n = u("H", 2)
        s = data[pos:pos + n].decode("utf-8")
        pos += n
        return s

    def payload(tag):
        nonlocal pos
        if tag == 1:
            return u("b", 1)
        if tag == 2:
            return u("h", 2)
        if tag == 3:
            return u("i", 4)
        if tag == 4:
            return u("q", 8)
        if tag == 5:
            return u("f", 4)
        if tag == 6:
            return u("d", 8)
        if tag == 7:
            n = u("i", 4)
            b = data[pos:pos + n]
            pos += n
            return b
        if tag == 8:
            return string()
        if tag == 9:
            et = u("b", 1)
            n = u("i", 4)
            return [payload(et) for _ in range(n)]
        if tag == 10:
            out = {}
            while True:
                t = data[pos]
                pos += 1
                if t == 0:
                    return out
                name = string()
                out[name] = payload(t)
        if tag == 11:
            n = u("i", 4)
            return [u("i", 4) for _ in range(n)]
        if tag == 12:
            n = u("i", 4)
            return [u("q", 8) for _ in range(n)]
        raise ValueError(f"unsupported NBT tag {tag} at {pos}")

    t = data[pos]
    pos += 1
    _name = string()
    return payload(t)


def load_templates(server_jar: Path):
    templates = {}
    with zipfile.ZipFile(server_jar) as z:
        for name in z.namelist():
            if not (name.startswith("data/minecraft/structure/") and name.endswith(".nbt")):
                continue
            tid = "minecraft:" + name[len("data/minecraft/structure/"):-4]
            root = parse_nbt(z.read(name))
            palettes = []
            if "palette" in root:
                palettes.append(root["palette"])
            for palette in root.get("palettes", []) or []:
                palettes.append(palette)
            blocks = set()
            for palette in palettes:
                for entry in palette:
                    if isinstance(entry, dict) and isinstance(entry.get("Name"), str):
                        blocks.add(entry["Name"])
            loot, items = set(), set()
            refs = []
            for block in root.get("blocks", []) or []:
                nbt = block.get("nbt") if isinstance(block, dict) else None
                if isinstance(nbt, dict):
                    refs.append(nbt)
                    if isinstance(nbt.get("LootTable"), str):
                        loot.add(norm(nbt["LootTable"]))
            for entity in root.get("entities", []) or []:
                nbt = entity.get("nbt") if isinstance(entity, dict) else None
                if isinstance(nbt, dict):
                    refs.append(nbt)
            for ref in refs:
                sherds = ref.get("sherds")
                if isinstance(sherds, list):
                    items.update(norm(x) for x in sherds if isinstance(x, str))
                for d in walk_dicts(ref):
                    # Item frame / armour stand item data and shallow container
                    # items are direct placed rewards, not block entity type IDs.
                    for key in ("Item",):
                        item = d.get(key)
                        if isinstance(item, dict) and isinstance(item.get("id"), str):
                            items.add(norm(item["id"]))
                    items_list = d.get("Items")
                    if isinstance(items_list, list):
                        for item in items_list:
                            if isinstance(item, dict) and isinstance(item.get("id"), str):
                                items.add(norm(item["id"]))
            templates[tid] = {"blocks": blocks, "lootTables": loot, "directItems": items}
    return templates


def load_tags(root: Path):
    groups = {}
    base = root / "data/minecraft/tags"
    for p in base.rglob("*.json"):
        rel = p.relative_to(base)
        # Tag groups are registry IDs, not arbitrary directories: item tags may
        # live below item/enchantable/, banner patterns below pattern_item/, and
        # worldgen registries below worldgen/<registry>/has_structure/.
        parts = rel.parts
        group = "/".join(parts[:2]) if parts[0] == "worldgen" else parts[0]
        tid = "minecraft:" + p.relative_to(base / group).as_posix()[:-5]
        d = read_json(p)
        groups.setdefault(group, {})[tid] = [v.get("id") if isinstance(v, dict) else v for v in d.get("values", [])]
    result = {}
    for group, raw in groups.items():
        resolved = {}

        def resolve(tid, stack=()):
            if tid in resolved:
                return resolved[tid]
            if tid in stack:
                return set()
            out = set()
            for value in raw.get(tid, []):
                if value.startswith("#"):
                    out.update(resolve(norm(value[1:]), stack + (tid,)))
                else:
                    out.add(norm(value))
            resolved[tid] = out
            return out

        for tid in raw:
            resolve(tid)
        result[group] = resolved
    return result


def load_recipe_items(ingredients, item_ids):
    found = set()

    def add_value(value):
        if isinstance(value, str):
            if value.startswith("#"):
                pass
            elif norm(value) in item_ids:
                found.add(norm(value))
        elif isinstance(value, list):
            for v in value:
                add_value(v)
        elif isinstance(value, dict):
            for v in value.values():
                add_value(v)

    for ing in ingredients:
        add_value(ing)
    return found


def recipe_ingredient_ids(recipe, item_ids, item_tags):
    sources = []
    rtype = recipe.get("type", "").replace("minecraft:", "")
    if rtype in ("crafting_shaped",):
        sources.extend(recipe.get("key", {}).values())
    elif rtype in ("crafting_shapeless", "crafting_dye", "crafting_transmute", "crafting_imbue",
                   "crafting_special_bannerduplicate", "crafting_special_bookcloning",
                   "crafting_special_firework_rocket", "crafting_special_firework_star",
                   "crafting_special_firework_star_fade", "crafting_special_mapextending",
                   "crafting_special_repairitem", "crafting_special_shielddecoration"):
        sources.append(recipe.get("ingredients", []))
        for key in ("input", "source", "material", "base"):
            if key in recipe:
                sources.append(recipe[key])
    elif rtype in ("smithing_transform", "smithing_trim"):
        for key in ("base", "addition", "template"):
            if key in recipe:
                sources.append(recipe[key])
    elif rtype in ("smelting", "blasting", "smoking", "campfire_cooking", "stonecutting"):
        if "ingredient" in recipe:
            sources.append(recipe["ingredient"])
    out = set()

    def expand(value):
        if isinstance(value, str):
            if value.startswith("#"):
                out.update(item_tags.get(norm(value[1:]), set()))
            elif norm(value) in item_ids:
                out.add(norm(value))
        elif isinstance(value, list):
            for v in value:
                expand(v)
        elif isinstance(value, dict):
            # Newer item-stack ingredient objects use "id" or "item".
            if isinstance(value.get("id"), str):
                expand(value["id"])
            elif isinstance(value.get("item"), str):
                expand(value["item"])
            for k in ("ingredient", "ingredients", "children", "items"):
                if k in value:
                    expand(value[k])

    for source in sources:
        expand(source)
    return out


def recipe_results(recipe):
    out = set()

    def add(value):
        if isinstance(value, str):
            if value.startswith("minecraft:"):
                out.add(value)
        elif isinstance(value, dict):
            for key in ("id", "item", "result", "output"):
                if isinstance(value.get(key), str):
                    add(value[key])
            for v in value.values():
                if isinstance(v, (dict, list)):
                    add(v)
        elif isinstance(value, list):
            for v in value:
                add(v)

    for key in ("result", "output"):
        if key in recipe:
            add(recipe[key])
    return out


def load_loot(root: Path, item_tags):
    raw = {}
    for p in (root / "data/minecraft/loot_table").rglob("*.json"):
        tid = "minecraft:" + p.relative_to(root / "data/minecraft/loot_table").as_posix()[:-5]
        raw[tid] = read_json(p)
    cache = {}

    def resolve(tid, stack=()):
        tid = norm(tid)
        if tid in cache:
            return cache[tid]
        if tid in stack or tid not in raw:
            return set()
        out = set()
        for d in walk_dicts(raw[tid]):
            typ = d.get("type")
            if typ == "minecraft:item" and isinstance(d.get("name"), str):
                out.add(norm(d["name"]))
            elif typ == "minecraft:tag" and isinstance(d.get("name"), str):
                tag = norm(d["name"].lstrip("#"))
                out.update(item_tags.get(tag, set()))
            elif typ == "minecraft:loot_table":
                value = d.get("value") or d.get("name")
                if isinstance(value, str):
                    out.update(resolve(value, stack + (tid,)))
        cache[tid] = out
        return out

    return raw, resolve


def load_trades(root: Path):
    villager_gives, villager_wants, wandering_gives, wandering_wants = set(), set(), set(), set()
    base = root / "data/minecraft/villager_trade"
    for p in base.rglob("*.json"):
        d = read_json(p)
        target = "wandering" if "wandering_trader" in p.parts else "villager"

        def gather(obj):
            out = set()
            for d2 in walk_dicts(obj):
                if isinstance(d2.get("id"), str) and d2.get("id").startswith("minecraft:"):
                    out.add(d2["id"])
            return out

        gives = gather(d.get("gives", {}))
        wants = gather(d.get("wants", {})) | gather(d.get("additional_wants", []))
        if target == "wandering":
            wandering_gives |= gives
            wandering_wants |= wants
        else:
            villager_gives |= gives
            villager_wants |= wants
    return villager_gives, villager_wants, wandering_gives, wandering_wants


def named_block_ids(obj):
    out = set()
    for d in walk_dicts(obj):
        name = d.get("Name")
        if isinstance(name, str) and name.startswith("minecraft:"):
            out.add(name)
    return out


def load_history(cache_dir: Path, manifest_url: str):
    """Return item-id sets for official releases (1.14+ via mcmeta, with cache)."""
    cache_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = cache_dir / "version_manifest.json"
    if not manifest_path.exists():
        with urllib.request.urlopen(manifest_url, timeout=40) as r:
            manifest_path.write_bytes(r.read())
    manifest = read_json(manifest_path)
    releases = [v for v in manifest["versions"] if v["type"] == "release"]
    # Only release families, oldest first; deduplicate by family to make the
    # history stable against multiple patch releases in one family.
    wanted = []
    seen_family = set()
    for v in sorted(releases, key=lambda x: x.get("releaseTime", "")):
        if semantic_version(v["id"]) > (26, 2):
            continue
        family = version_family(v["id"])
        if family in seen_family:
            continue
        seen_family.add(family)
        wanted.append(v["id"])
    result = {}
    jobs = []
    for vid in wanted:
        if semantic_version(vid) < (1, 14):
            continue
        out = cache_dir / f"{vid}.json"
        jobs.append((vid, out))
    def download(item):
        vid, out = item
        if out.exists():
            return vid, out
        url = f"https://raw.githubusercontent.com/misode/mcmeta/{vid}-summary/registries/data.min.json"
        try:
            with urllib.request.urlopen(url, timeout=45) as r:
                data = json.load(r)
            out.write_text(json.dumps(data.get("item", [])), encoding="utf-8")
            return vid, out
        except Exception as exc:
            print(f"WARN history {vid}: {exc}", file=sys.stderr)
            return vid, None
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as ex:
        for vid, out in ex.map(download, jobs):
            if out is not None and out.exists():
                ids = json.loads(out.read_text(encoding="utf-8"))
                result[vid] = {norm(x) for x in ids}
    return wanted, result


def load_113_2_item_ids(cache_dir: Path):
    """Flattened 1.13.2 names are close enough to 26.2 IDs to distinguish 1.14 additions."""
    path = cache_dir / "legacy_1_13_2.json"
    if not path.exists():
        url = "https://raw.githubusercontent.com/PrismarineJS/minecraft-data/master/data/pc/1.13.2/items.json"
        try:
            with urllib.request.urlopen(url, timeout=45) as r:
                data = json.load(r)
            path.write_text(json.dumps([x["name"] for x in data]), encoding="utf-8")
        except Exception as exc:
            print(f"WARN legacy 1.13.2 history: {exc}", file=sys.stderr)
            return set()
    return {norm(x) for x in json.loads(path.read_text(encoding="utf-8"))}


def load_mcdex_first_versions(cache_dir: Path, item_ids: set[str]):
    """Use the independent mcdex history catalogue for exact 1.7.2–1.13 additions.

    The catalogue starts at 1.7.2. Items already present there keep the older
    1.0-family fallback (the official-version history is not digitised before
    1.7.2 here); every item absent in 1.7.2 gets its exact first family.
    """
    path = cache_dir / "mcdex-items.json"
    if not path.exists():
        try:
            import io
            import zipfile
            meta = json.load(urllib.request.urlopen("https://pypi.org/pypi/mcdex/json", timeout=30))
            files = meta["releases"].get("0.1.0.dev0") or meta["releases"].get("0.1.0.dev3") or []
            if not files:
                return {}
            wheel = urllib.request.urlopen(files[0]["url"], timeout=90).read()
            with zipfile.ZipFile(io.BytesIO(wheel)) as z:
                data = json.loads(z.read("mcdex/items/items.json"))
            path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        except Exception as exc:
            print(f"WARN mcdex history: {exc}", file=sys.stderr)
            return {}
    try:
        entries = json.loads(path.read_text(encoding="utf-8")).get("items", {})
    except (OSError, ValueError):
        return {}
    out = {}
    for key, entry in entries.items():
        iid = norm(key)
        if iid not in item_ids:
            continue
        ids = entry.get("ids", {})
        non_empty = [v for v, raw in ids.items() if raw]
        if not non_empty:
            continue
        earliest = min(non_empty, key=semantic_version)
        if earliest == "1.7.2":
            continue
        out[iid] = version_family(earliest)
    return out


def compute_first_versions(item_ids, history_ids, releases, legacy_113, mcdex_first=None):
    first = dict(mcdex_first or {})
    ordered = [v for v in releases if semantic_version(v) >= (1, 14)]
    for idx, vid in enumerate(ordered):
        for iid in history_ids.get(vid, set()):
            if iid in item_ids and iid not in first and iid not in legacy_113:
                first[iid] = version_family(vid)
    for iid in item_ids:
        first.setdefault(iid, "1.0")
    return first


HARVEST_SPEED_CLASSES = ("sword", "pickaxe", "shovel", "axe", "hoe", "shears")
HARVEST_DROP_CLASSES = ("sword", "pickaxe", "shovel", "axe", "hoe", "shears", "silk_touch", "hand")
HARVEST_DROP_REPRESENTATIVES = {
    "sword": "minecraft:netherite_sword",
    "pickaxe": "minecraft:netherite_pickaxe",
    "shovel": "minecraft:netherite_shovel",
    "axe": "minecraft:netherite_axe",
    "hoe": "minecraft:netherite_hoe",
    "shears": "minecraft:shears",
}


def harvest_tool_class(tool_id: str):
    """Collapse material tiers into the six audited tool classes."""
    name = short(tool_id)
    for cls in ("pickaxe", "shovel", "axe", "hoe", "sword"):
        if name.endswith("_" + cls):
            return cls
    if name == "shears":
        return "shears"
    return None


def _loot_condition_holds(condition, ctx, item_tags):
    kind = condition.get("condition", "").removeprefix("minecraft:")
    if kind == "survives_explosion":
        return True
    if kind == "block_state_property":
        if norm(condition.get("block", "")) != ctx["block"]:
            return False
        for key, expected in condition.get("properties", {}).items():
            if str(ctx["state"].get(key)) != str(expected):
                return False
        return True
    if kind == "match_tool":
        predicate = condition.get("predicate", {})
        wanted_items = predicate.get("items")
        if wanted_items is not None:
            values = wanted_items if isinstance(wanted_items, list) else [wanted_items]
            matched = False
            for value in values:
                if not isinstance(value, str):
                    continue
                if value.startswith("#"):
                    if ctx["tool"] is not None and ctx["tool"] in item_tags.get(norm(value[1:]), set()):
                        matched = True
                elif ctx["tool"] is not None and norm(value) == ctx["tool"]:
                    matched = True
            if not matched:
                return False
        for key, value in predicate.get("predicates", {}).items():
            if key not in ("minecraft:enchantments", "enchantments"):
                return False
            entries = value if isinstance(value, list) else [value]
            for entry in entries:
                if not isinstance(entry, dict):
                    return False
                ench = norm(entry.get("enchantments", entry.get("enchantment", "")))
                levels = entry.get("levels", {})
                min_level = levels.get("min", 1) if isinstance(levels, dict) else 1
                max_level = levels.get("max", 255) if isinstance(levels, dict) else 255
                if ench == "minecraft:silk_touch":
                    if not ctx["silk"] or not (min_level <= 1 <= max_level):
                        return False
                else:
                    # The evaluator models only the unenchanted tools and Silk Touch.
                    return False
        return True
    if kind == "any_of":
        return any(_loot_condition_holds(term, ctx, item_tags) for term in condition.get("terms", []))
    if kind == "all_of":
        return all(_loot_condition_holds(term, ctx, item_tags) for term in condition.get("terms", []))
    if kind == "inverted":
        return not _loot_condition_holds(condition.get("term", {}), ctx, item_tags)
    if kind == "table_bonus":
        chances = condition.get("chances", [])
        return bool(chances) and chances[0] > 0  # no Fortune in any audited context
    if kind == "random_chance":
        return condition.get("chance", 0) > 0
    if kind in ("location_check", "entity_properties"):
        # The only uses are tall-plant half checks (the default lower half is
        # placed next to its upper half) and empty entity predicates.
        return True
    return False


def _loot_condition_certain(condition, ctx, item_tags):
    """Whether a holding condition always holds (not merely with positive chance)."""
    kind = condition.get("condition", "").removeprefix("minecraft:")
    if kind == "random_chance":
        return condition.get("chance", 0) >= 1.0
    if kind == "table_bonus":
        chances = condition.get("chances", [])
        return bool(chances) and chances[0] >= 1.0
    if kind == "any_of":
        return any(_loot_condition_certain(term, ctx, item_tags) for term in condition.get("terms", []))
    if kind == "all_of":
        return all(_loot_condition_certain(term, ctx, item_tags) for term in condition.get("terms", []))
    # Other conditions modeled by the generator are deterministic; inverted
    # probabilistic conditions appear nowhere in the audited 26.2 tables.
    return _loot_condition_holds(condition, ctx, item_tags)


def _loot_entry_yields(entry, self_id, ctx, item_tags):
    if not all(_loot_condition_holds(c, ctx, item_tags) for c in entry.get("conditions", [])):
        return False
    typ = entry.get("type")
    if typ == "minecraft:item":
        if norm(entry.get("name", "")) != self_id:
            return False
        for function in entry.get("functions", []):
            name = function.get("function")
            if name == "minecraft:set_count":
                count = function.get("count", 1)
                if isinstance(count, (int, float)) and count <= 0:
                    return False
                if isinstance(count, dict) and count.get("min", 1) <= 0 and count.get("max", 1) <= 0:
                    return False
            if name == "minecraft:limit_count":
                limit = function.get("limit", {})
                if isinstance(limit, dict) and limit.get("max") is not None and limit.get("max") <= 0:
                    return False
        return True
    if typ == "minecraft:alternatives":
        for child in entry.get("children", []):
            conditions = child.get("conditions", [])
            if not all(_loot_condition_holds(c, ctx, item_tags) for c in conditions):
                continue
            if _loot_entry_yields(child, self_id, ctx, item_tags):
                return True
            # A probabilistic branch (e.g. gravel's 10% flint roll) may fail and
            # fall through to later alternatives; only a certain non-self child
            # makes the rest of the alternatives unreachable.
            if all(_loot_condition_certain(c, ctx, item_tags) for c in conditions):
                return False
        return False
    if typ == "minecraft:tag":
        return self_id in item_tags.get(norm(entry.get("name", "").lstrip("#")), set())
    return False


def loot_table_yields_self(table, self_id, ctx, item_tags):
    if table is None:
        return False
    for pool in table.get("pools", []):
        if not all(_loot_condition_holds(c, ctx, item_tags) for c in pool.get("conditions", [])):
            continue
        rolls = pool.get("rolls", 1)
        if isinstance(rolls, (int, float)) and rolls <= 0:
            continue
        if isinstance(rolls, dict) and rolls.get("min", 1) <= 0 and rolls.get("max", 1) <= 0:
            continue
        for entry in pool.get("entries", []):
            if _loot_entry_yields(entry, self_id, ctx, item_tags):
                return True
    return False


def compute_harvest_v2(harvest_tools, harvest_faster, harvest_required, block_form_candidates,
                       runtime_block_items, block_flags, default_states, loot_dir, item_tags):
    """Two audited questions:
    * speed: the tool class is faster than breaking by hand (drop irrelevant);
    * drop:  breaking with that tool class/context yields the block item itself.

    Tool tiers collapse to classes; netherite is the representative tier for
    is-correct-tool checks and Silk Touch uses the corresponding max-tier class.
    """
    speed = {cls: set() for cls in HARVEST_SPEED_CLASSES}
    for tool in harvest_tools:
        cls = harvest_tool_class(tool)
        if cls in speed:
            speed[cls] |= (harvest_faster.get(tool, set()) & block_form_candidates)

    drop = {cls: set() for cls in HARVEST_DROP_CLASSES}
    tables = {}
    for item in sorted(block_form_candidates):
        block = norm(runtime_block_items.get(item, ""))
        if not block:
            continue
        state = default_states.get(block, {})
        requires_tool = bool(block_flags.get(block, {}).get("requiresCorrectToolForDrops", False))
        if block not in tables:
            path = loot_dir / (short(block) + ".json")
            tables[block] = read_json(path) if path.exists() else None
        table = tables[block]

        def tool_is_correct(tool_id):
            if tool_id is None:
                return not requires_tool
            if not requires_tool:
                return True
            return item in harvest_required.get(tool_id, set())

        for cls in ("sword", "pickaxe", "shovel", "axe", "hoe", "shears"):
            tool = HARVEST_DROP_REPRESENTATIVES[cls]
            ctx = {"block": block, "state": state, "tool": tool, "silk": False}
            if tool_is_correct(tool) and loot_table_yields_self(table, item, ctx, item_tags):
                drop[cls].add(item)
        hand_ctx = {"block": block, "state": state, "tool": None, "silk": False}
        if tool_is_correct(None) and loot_table_yields_self(table, item, hand_ctx, item_tags):
            drop["hand"].add(item)
        silk_tool = None
        if not requires_tool:
            silk_tool = HARVEST_DROP_REPRESENTATIVES["pickaxe"]
        else:
            for candidate in ("minecraft:netherite_pickaxe", "minecraft:netherite_axe",
                              "minecraft:netherite_shovel", "minecraft:netherite_hoe"):
                if item in harvest_required.get(candidate, set()):
                    silk_tool = candidate
                    break
        if silk_tool is not None:
            silk_ctx = {"block": block, "state": state, "tool": silk_tool, "silk": True}
            if loot_table_yields_self(table, item, silk_ctx, item_tags):
                drop["silk_touch"].add(item)

    return ({cls: sorted(values) for cls, values in speed.items()},
            {cls: sorted(values) for cls, values in drop.items()})


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--generated", default="build/mojang-generated")
    ap.add_argument("--server-jar", default="build/knowledge-input/server-26.2.jar")
    ap.add_argument("--runtime-json", default="build/knowledge-input/vanilla-runtime.json")
    ap.add_argument("--zh-cn", default="build/knowledge-input/official/zh_cn.json")
    ap.add_argument("--en-us", default="build/knowledge-input/official/en_us.json")
    ap.add_argument("--renewable-audit", default="tools/knowledge/renewable-audit.json")
    ap.add_argument("--first-version-audit", default="tools/knowledge/first-version-audit.json")
    ap.add_argument("--meta-json", default="build/knowledge-input/official/26.2.json")
    ap.add_argument("--history-cache", default="build/knowledge-input/history")
    ap.add_argument("--out", default="src/main/resources/knowledge/minecraft-26.2.snapshot.json")
    ap.add_argument("--report", default="build/knowledge-input/snapshot-report.json")
    args = ap.parse_args()
    generated = ROOT / args.generated if not Path(args.generated).is_absolute() else Path(args.generated)
    server_jar = ROOT / args.server_jar if not Path(args.server_jar).is_absolute() else Path(args.server_jar)
    root = generated / "data" / "minecraft"
    reports = generated / "reports"
    runtime = read_json(ROOT / args.runtime_json if not Path(args.runtime_json).is_absolute() else Path(args.runtime_json))
    blocks_report = read_json(reports / "blocks.json")
    block_state_defaults = {}
    for bname, binfo in blocks_report.items():
        states = binfo.get("states", [])
        chosen = next((s for s in states if s.get("default")), states[0] if states else {})
        block_state_defaults[norm(bname)] = chosen.get("properties", {})

    registries = read_json(reports / "registries.json")
    item_ids = {norm(x) for x in registries["minecraft:item"]["entries"]}
    block_ids = {norm(x) for x in registries["minecraft:block"]["entries"]}
    tags = load_tags(generated)
    item_tags = tags.get("item", {})
    block_tags = tags.get("block", {})
    biome_tags = tags.get("worldgen/biome", {})
    for k, v in tags.get("item", {}).items():
        item_tags[k] = v
    runtime_block_items = runtime.get("blockItems", {})
    block_form_items = {norm(i) for i in runtime_block_items}
    block_item_by_block = {norm(b): norm(i) for i, b in runtime_block_items.items()}
    for iid, bid in runtime_block_items.items():
        item_ids.add(norm(iid))
        block_ids.add(norm(bid))

    # Item components / names.
    comp_dir = reports / "minecraft" / "components" / "item"
    components = {}
    for p in comp_dir.glob("*.json"):
        components["minecraft:" + p.stem] = read_json(p).get("components", {})
    en = read_json(ROOT / args.en_us if not Path(args.en_us).is_absolute() else Path(args.en_us))
    zh = read_json(ROOT / args.zh_cn if not Path(args.zh_cn).is_absolute() else Path(args.zh_cn))
    # The vanilla server jar embeds en_us in 26.2; allow the caller to extract it.
    if not en:
        with zipfile.ZipFile(server_jar) as z:
            en = json.loads(z.read("assets/minecraft/lang/en_us.json").decode("utf-8"))

    # Recipes, loot, trades, templates, worldgen.
    recipe_ingredients = collections.defaultdict(lambda: collections.defaultdict(set))
    recipe_outputs = collections.defaultdict(set)
    survival_evidence = collections.defaultdict(set)
    for p in (root / "recipe").glob("*.json"):
        r = read_json(p)
        rtype = r.get("type", "").replace("minecraft:", "")
        process = RECIPE_PROCESS.get(rtype)
        results = recipe_results(r)
        for rid in results:
            survival_evidence[rid].add(f"recipe:{p.stem}")
        if process:
            ings = recipe_ingredient_ids(r, item_ids, item_tags)
            for rid in results:
                recipe_outputs[process].add(rid)
                for ing in ings:
                    recipe_ingredients[process][ing].add(rid)
    loot_raw, loot_resolve = load_loot(generated, item_tags)
    all_loot_items = set()
    for tid in loot_raw:
        all_loot_items |= loot_resolve(tid)
    for iid in all_loot_items:
        survival_evidence[iid].add("loot_table")
    villager_gives, villager_wants, wandering_gives, wandering_wants = load_trades(generated)
    for iid in villager_gives | wandering_gives:
        survival_evidence[iid].add("villager_trade")
    for iid in villager_wants | wandering_wants:
        survival_evidence[iid].add("villager_wants")

    # Runtime-derived blocks and item classes.
    burnable = {norm(x) for x in runtime.get("burnableBlocks", [])}
    falling = {norm(x) for x in runtime.get("fallingBlocks", [])}
    copper_chain = {norm(k): v for k, v in runtime.get("copperChain", {}).items()}
    strippables = {norm(k): norm(v) for k, v in runtime.get("strippables", {}).items()}
    block_flags = {norm(k): v for k, v in runtime.get("blockFlags", {}).items()}
    fuel_ticks = {norm(k): v for k, v in runtime.get("fuelTicks", {}).items()}
    harvest_raw = runtime.get("harvest", {})
    harvest_tools = [norm(t) for t in harvest_raw.get("tools", [])]
    harvest_faster = {norm(t): {norm(x) for x in xs} for t, xs in harvest_raw.get("faster", {}).items()}
    harvest_required = {norm(t): {norm(x) for x in xs} for t, xs in harvest_raw.get("required", {}).items()}
    item_classes = {norm(k): v for k, v in runtime.get("itemClasses", {}).items()}
    item_use = {norm(k): v for k, v in runtime.get("itemUseOverrides", {}).items()}

    # Worldgen: blocks belonging to biomes and structures.
    placed_paths = root / "worldgen" / "placed_feature"
    placed_to_feature = {}
    for p in placed_paths.glob("*.json"):
        d = read_json(p)
        placed_to_feature["minecraft:" + p.stem] = norm(d.get("feature", ""))
    raw_feature_blocks, raw_feature_json = {}, {}
    for p in (root / "worldgen" / "configured_feature").glob("*.json"):
        d = read_json(p)
        blocks = named_block_ids(d)
        if isinstance(d.get("config"), dict) and "multiface_growth" in str(d.get("type", "")):
            b = d["config"].get("block")
            if isinstance(b, str):
                blocks.add(norm(b))
        fid = "minecraft:" + p.stem
        raw_feature_blocks[fid] = blocks
        raw_feature_json[fid] = d
    feature_blocks = {}

    def expand_feature(fid, stack=()):
        if fid in feature_blocks:
            return feature_blocks[fid]
        if fid in stack:
            return set()
        out = set(raw_feature_blocks.get(fid, set()))
        # Feature compositions (random_selector, random_boolean_selector, ...)
        # reference other configured features by string ID. Follow those edges.
        for value in walk_strings(raw_feature_json.get(fid, {})):
            if isinstance(value, str) and norm(value.lstrip("#")) in raw_feature_blocks:
                out |= expand_feature(norm(value.lstrip("#")), stack + (fid,))
        feature_blocks[fid] = out
        return out

    for fid in raw_feature_blocks:
        expand_feature(fid)
    carver_blocks = {}
    for p in (root / "worldgen" / "configured_carver").glob("*.json"):
        carver_blocks["minecraft:" + p.stem] = named_block_ids(read_json(p))

    biomes = {}
    for p in (root / "worldgen" / "biome").glob("*.json"):
        d = read_json(p)
        b = set()
        placed = d.get("features", [])
        for layer in placed:
            for pid in layer:
                fid = placed_to_feature.get(norm(pid))
                if fid:
                    b |= feature_blocks.get(fid, set())
        for cid in d.get("carvers", []) or []:
            if isinstance(cid, str):
                b |= carver_blocks.get(norm(cid), set())
        biomes["minecraft:" + p.stem] = b
    # Dimension -> noise settings -> base blocks.
    preset = read_json(root / "worldgen" / "world_preset" / "normal.json")
    dim_settings = {}
    for dim, info in preset["dimensions"].items():
        settings = info.get("generator", {}).get("settings")
        if isinstance(settings, str):
            dim_settings[dim] = settings
    base_dim_blocks = {}
    for dim, settings in dim_settings.items():
        p = root / "worldgen" / "noise_settings" / (short(settings) + ".json")
        base_dim_blocks[dim] = named_block_ids(read_json(p)) if p.exists() else set()
    biome_dim = {}
    for bid in biomes:
        if bid in biome_tags.get("minecraft:is_nether", set()):
            biome_dim[bid] = "minecraft:the_nether"
        elif bid in biome_tags.get("minecraft:is_end", set()):
            biome_dim[bid] = "minecraft:the_end"
        else:
            biome_dim[bid] = "minecraft:overworld"
    for bid in biomes:
        biomes[bid] |= base_dim_blocks.get(biome_dim[bid], set())
    # Bedrock is the dimension floor/roof everywhere in the Overworld and Nether;
    # in the End it is generated by the central exit portal fountain.
    for bid, dim in biome_dim.items():
        if dim in ("minecraft:overworld", "minecraft:the_nether") or bid == "minecraft:the_end":
            biomes[bid].add("minecraft:bedrock")
    # 26.2 implements chorus generation as an End feature in code rather than as
    # an inline state provider; end_highlands is the biome carrying the feature.
    biomes["minecraft:end_highlands"].update({"minecraft:chorus_plant", "minecraft:chorus_flower"})

    templates = load_templates(server_jar)
    pool_dir = root / "worldgen" / "template_pool"
    pool_json = {("minecraft:" + p.relative_to(pool_dir).as_posix()[:-5]): read_json(p)
                 for p in pool_dir.rglob("*.json")}
    structure_json = {("minecraft:" + p.stem): read_json(p)
                      for p in (root / "worldgen" / "structure").glob("*.json")}

    def template_closure(struct_id: str, sjson: dict):
        found_templates, found_pools = set(), set()
        queue = collections.deque()
        all_pool_ids, all_template_ids = set(pool_json), set(templates)
        for v in walk_strings(sjson):
            if not isinstance(v, str):
                continue
            vv = norm(v.lstrip("#"))
            if vv in all_template_ids:
                found_templates.add(vv)
            if vv in all_pool_ids:
                queue.append(vv)
        while queue:
            pid = queue.popleft()
            if pid in found_pools or pid not in pool_json:
                continue
            found_pools.add(pid)
            for v in walk_strings(pool_json[pid]):
                if not isinstance(v, str):
                    continue
                vv = norm(v.lstrip("#"))
                if vv in all_template_ids:
                    found_templates.add(vv)
                if vv in all_pool_ids and vv not in found_pools:
                    queue.append(vv)
        prefix = NONJIGSAW_TEMPLATE_PREFIXES.get(short(struct_id), [])
        for tid in all_template_ids:
            tpath = short(tid)
            if any(tpath.startswith(px) for px in prefix):
                found_templates.add(tid)
        # Some pools are only reachable under a top-level prefix (e.g. aliases in code).
        if sjson.get("type", "").endswith(":jigsaw") and isinstance(sjson.get("start_pool"), str):
            start = short(sjson["start_pool"])
            head = start.split("/")[0] + "/"
            if len(head) > 1:
                for tid in all_template_ids:
                    if short(tid).startswith(head):
                        # Village pools are per-style; only add same-style templates.
                        if head == "village/":
                            style = start.split("/")[1] + "/" if len(start.split("/")) > 2 else ""
                            if not short(tid).startswith("village/" + style):
                                continue
                        found_templates.add(tid)
        return found_templates

    structure_natural_blocks = {}
    structure_templates_used = {}
    structure_loot_items = {}

    def structure_block_item_drops(block_id):
        """Items dropped by wall-mounted / potted block variants found in templates."""
        s = short(block_id)
        out = set()
        if s == "dragon_wall_head":
            out.add("minecraft:dragon_head")
        elif s.endswith("_wall_banner"):
            out.add("minecraft:" + s[:-len("_wall_banner")] + "_banner")
        elif s.endswith("_wall_hanging_sign"):
            out.add("minecraft:" + s[:-len("_wall_hanging_sign")] + "_hanging_sign")
        elif s.endswith("_wall_sign"):
            out.add("minecraft:" + s[:-len("_wall_sign")] + "_sign")
        elif s == "wall_torch":
            out.add("minecraft:torch")
        elif s.endswith("_wall_torch"):
            out.add("minecraft:" + s[:-len("_wall_torch")] + "_torch")
        elif s.endswith("_wall_coral_fan"):
            out.add("minecraft:" + s[:-len("_wall_coral_fan")] + "_coral_fan")
        elif s.endswith("_wall_head"):
            out.add("minecraft:" + s[:-len("_wall_head")] + "_head")
        elif s.endswith("_wall_skull"):
            out.add("minecraft:" + s[:-len("_wall_skull")] + "_skull")
        elif s.startswith("potted_"):
            out.add("minecraft:" + s[len("potted_"):])
        elif s == "redstone_wire":
            out.add("minecraft:redstone")
        elif s == "water_cauldron":
            out.add("minecraft:cauldron")
        elif s in ("melon_stem", "pumpkin_stem"):
            out.add("minecraft:" + s[:-len("_stem")] + "_seeds")
        elif s == "wheat":
            out.update({"minecraft:wheat", "minecraft:wheat_seeds"})
        return {i for i in out if i in item_ids}

    for sid, sjson in structure_json.items():
        tids = template_closure(sid, sjson)
        structure_templates_used[sid] = sorted(tids)
        blocks = set()
        explicit_loot, direct_items = set(), set()
        for tid in tids:
            t = templates.get(tid)
            if not t:
                continue
            blocks |= t["blocks"]
            explicit_loot |= t["lootTables"]
            direct_items |= t.get("directItems", set())
        for b in MANUAL_STRUCTURE_BLOCKS.get(short(sid), []):
            blocks.add(norm(b))
        structure_natural_blocks[sid] = blocks & block_ids
        loot = set(direct_items)
        for prefix in STRUCTURE_LOOT_RULES.get(short(sid), []):
            for tid in loot_raw:
                if tid.startswith("minecraft:chests/" + prefix):
                    loot |= loot_resolve(tid)
        for lt in explicit_loot:
            loot |= loot_resolve(lt)
        # Structure templates usually contain a wall variant (dragon_wall_head,
        # magenta_wall_banner, potted flower, ...) while the collectible item uses
        # the standing name. Count what those blocks drop so the item is found in
        # the structure/biome/dimension that contains the block.
        for block in structure_natural_blocks[sid]:
            loot |= structure_block_item_drops(block)
        structure_loot_items[sid] = loot
    # Direct generated rewards that vanilla adds from Java after placing a template.
    for sid, extras in {"minecraft:end_city": ["minecraft:elytra"]}.items():
        if sid in structure_loot_items:
            structure_loot_items[sid].update(norm(x) for x in extras)

    # Resolve structure biomes and dimensions.
    structure_biomes, structure_dims = {}, {}
    for sid, sjson in structure_json.items():
        b = sjson.get("biomes")
        if isinstance(b, str) and b.startswith("#"):
            bs = set(biome_tags.get(norm(b[1:]), set()))
        elif isinstance(b, list):
            bs = {norm(x) for x in b}
        elif isinstance(b, str):
            bs = {norm(b)}
        else:
            bs = set()
        bs &= set(biomes)
        structure_biomes[sid] = bs
        structure_dims[sid] = {biome_dim[x] for x in bs}
    # Add structure blocks / loot to each biome and dimension (spatial inclusion).
    for bid in list(biomes):
        for sid, bs in structure_biomes.items():
            if bid in bs:
                biomes[bid] |= structure_natural_blocks.get(sid, set())
    dim_blocks = {d: set() for d in DIMENSION_LABELS}
    for bid, b in biomes.items():
        dim_blocks[biome_dim[bid]] |= b
    dim_loot = {d: set() for d in DIMENSION_LABELS}
    for sid, ds in structure_dims.items():
        for d in ds:
            dim_blocks[d] |= structure_natural_blocks.get(sid, set())
            dim_loot[d] |= structure_loot_items.get(sid, set())
    biome_loot = {}
    for bid in biomes:
        items = set()
        for sid, bs in structure_biomes.items():
            if bid in bs:
                items |= structure_loot_items.get(sid, set())
        biome_loot[bid] = items & item_ids
    for sid in structure_loot_items:
        structure_loot_items[sid] &= item_ids

    # Survival pool: data-backed obtainable/visible items, excluding technical blocks.
    natural_items = {block_item_by_block[b] for b in
                     set().union(*biomes.values()) | set().union(*structure_natural_blocks.values()) | set().union(*dim_blocks.values())
                     if b in block_item_by_block}
    candidates = {i for i in (all_loot_items | villager_gives | villager_wants | wandering_gives |
                              wandering_wants | set().union(*recipe_outputs.values()) | natural_items |
                              set().union(*structure_loot_items.values()))
                  if i in item_ids and i not in TECHNICAL_EXCLUSIONS}
    for iid in list(candidates):
        if iid.startswith("minecraft:") and "spawn_egg" in iid:
            candidates.discard(iid)
    for iid, why in SURVIVAL_RULES.items():
        if iid in item_ids and not why.startswith("excluded:"):
            candidates.add(iid)
            survival_evidence[iid].add("rule:" + why)
    # Add evidence labels for natural and rule-generated items.
    for iid in natural_items:
        survival_evidence[iid].add("worldgen")
    for iid in candidates:
        survival_evidence[iid] = set(survival_evidence.get(iid, set()))
        if not survival_evidence[iid]:
            survival_evidence[iid].add("audited_survival_rule")

    # Basic data helpers for facts.
    def block_of(item_id):
        return runtime_block_items.get(item_id)

    def is_bool_block_feature_applicable(item_id):
        return item_id in block_form_items

    # Category membership.
    cats = {}
    def add_cat(cid, kind, label, members):
        m = sorted((set(members) & candidates))
        if m:
            cats[cid] = {"id": cid, "kind": kind, "label": label, "members": m}

    # Subject categories.
    plant = set()
    for tag_id in ("minecraft:saplings", "minecraft:flowers", "minecraft:small_flowers", "minecraft:tall_flowers"):
        plant |= item_tags.get(tag_id, set())
    plant |= {i for i in candidates if any(s in short(i) for s in (
        "moss", "dripleaf", "vine", "glow_lichen", "lily_pad", "firefly_bush", "dead_bush",
        "fern", "grass", "kelp", "seagrass", "sugar_cane", "cactus", "bamboo", "sweet_berry_bush",
        "chorus_flower", "chorus_plant", "nether_sprouts", "crimson_roots", "warped_roots"))}
    EXCLUDE_PLANT = {"minecraft:brown_mushroom", "minecraft:red_mushroom", "minecraft:crimson_fungus",
                     "minecraft:warped_fungus", "minecraft:leaf_litter", "minecraft:oak_leaves"}
    plant = {i for i in plant if i in candidates and i not in EXCLUDE_PLANT and
             not any(x in short(i) for x in ("mushroom", "fungus", "leaves", "log", "planks", "wood"))}
    for iid in list(candidates):
        cls = runtime.get("blockClasses", {}).get(block_of(iid) or "", "")
        if block_of(iid) and any(x in cls for x in ("SaplingBlock", "FlowerBlock", "TallFlowerBlock",
                "CropBlock", "StemBlock", "BambooStalkBlock", "CactusBlock", "SugarCaneBlock", "KelpBlock",
                "SeagrassBlock", "Dripleaf", "VineBlock", "GlowLichenBlock", "MossBlock", "LilyPadBlock",
                "FireflyBushBlock", "DeadBushBlock", "NetherSproutsBlock", "RootsBlock", "Chorus")):
            if not any(x in short(iid) for x in ("mushroom", "fungus", "leaves", "leaf_litter", "log", "planks", "wood")):
                plant.add(iid)
    add_cat("subject.plant", "subject", "植物", plant)
    # 26.2 no longer exposes one universal "ores" tag. Freeze an editable-origin
    # subject set from the real per-material tags plus every *_ore block and the
    # ancient-debris ore analogue.
    ore_items = {i for i in candidates if short(i).endswith("_ore") or short(i) == "ancient_debris"}
    for tag_name, members in item_tags.items():
        if tag_name.endswith("_ores"):
            ore_items |= members
    add_cat("subject.ore", "subject", "矿石", ore_items)
    add_cat("subject.potion", "subject", "药水", {"minecraft:potion", "minecraft:splash_potion", "minecraft:lingering_potion"})
    add_cat("subject.enchanted_book", "subject", "附魔书", {"minecraft:enchanted_book"})
    add_cat("subject.wool", "subject", "羊毛", item_tags.get("minecraft:wool", set()))
    add_cat("subject.dye", "subject", "染料", item_tags.get("minecraft:dyes", set()))
    add_cat("subject.terracotta", "subject", "陶瓦", item_tags.get("minecraft:terracotta", set()))
    add_cat("subject.spawn_egg", "subject", "生成蛋", {i for i in candidates if "spawn_egg" in short(i)})
    add_cat("subject.music_disc", "subject", "音乐唱片", {i for i in candidates if "jukebox_playable" in components.get(i, {})})
    add_cat("subject.smithing_template", "subject", "锻造模板", {i for i in candidates if short(i).endswith("smithing_template")})
    add_cat("subject.banner_pattern", "subject", "旗帜图案", {i for i in candidates if "provides_banner_patterns" in components.get(i, {}) or short(i).endswith("banner_pattern")})
    add_cat("subject.food", "subject", "食物", {i for i in candidates if "minecraft:food" in components.get(i, {})})
    equip = set()
    for tag_name in ("swords", "axes", "pickaxes", "shovels", "hoes", "head_armor", "chest_armor",
                     "leg_armor", "foot_armor"):
        equip |= item_tags.get("minecraft:" + tag_name, set())
    equip |= {i for i in candidates if "minecraft:equippable" in components.get(i, {}) or
              "minecraft:tool" in components.get(i, {}) or "minecraft:weapon" in components.get(i, {})}
    add_cat("subject.equipment", "subject", "装备", equip)
    container_items = {block_item_by_block[norm(b)] for b in CONTAINER_BLOCKS
                       if norm(b) in block_item_by_block and block_item_by_block[norm(b)] in candidates}
    add_cat("subject.container", "subject", "容器", container_items)
    fuel_items = set(fuel_ticks) & candidates
    add_cat("subject.fuel", "subject", "燃料", fuel_items)

    # Creative tabs (11 real tabs; hotbar/search/inventory are UI views).
    creative_tabs = runtime.get("creativeTabs", {})
    for tab_id, members in creative_tabs.items():
        name = short(tab_id)
        if name in ("hotbar", "search", "inventory"):
            continue
        labels = {"building_blocks": "建筑方块", "colored_blocks": "着色方块", "natural_blocks": "自然方块",
                  "functional_blocks": "功能方块", "redstone_blocks": "红石方块",
                  "tools_and_utilities": "工具与实用", "combat": "战斗", "food_and_drinks": "食物与饮品",
                  "ingredients": "原材料", "spawn_eggs": "生成蛋", "op_blocks": "管理员方块"}
        add_cat("creative." + name, "creative", labels.get(name, name), members)
    # Every vanilla #minecraft item tag is a searchable category; search makes
    # the full tag set usable without hand-curating a small allowlist.
    TAG_LABELS = {tag: label for tag, label in TAG_CATEGORY_ALLOWLIST}
    for full_tag in sorted(item_tags):
        tag = short(full_tag)
        add_cat("tag." + tag, "tag", TAG_LABELS.get(tag, tag), item_tags[full_tag])

    # Location label maps.
    location_defs = {"structure": {}, "biome": {}, "dimension": {}}
    for sid in sorted(structure_json):
        location_defs["structure"][sid] = {
            "id": sid, "kind": "structure", "label": STRUCTURE_LABELS.get(short(sid), short(sid)),
            "biomes": sorted(structure_biomes.get(sid, set())), "dimensions": sorted(structure_dims.get(sid, set())),
            "naturalBlocks": sorted(structure_natural_blocks.get(sid, set())),
            "lootItems": sorted(structure_loot_items.get(sid, set())),
        }
    for bid in sorted(biomes):
        key = "biome.minecraft." + short(bid)
        location_defs["biome"][bid] = {
            "id": bid, "kind": "biome", "label": zh.get(key, en.get(key, short(bid))),
            "dimensions": [biome_dim[bid]], "naturalBlocks": sorted(biomes[bid]),
            "lootItems": sorted(biome_loot.get(bid, set())),
        }
    for did in sorted(DIMENSION_LABELS):
        location_defs["dimension"][did] = {
            "id": did, "kind": "dimension", "label": DIMENSION_LABELS[did],
            "naturalBlocks": sorted(dim_blocks[did]), "lootItems": sorted(dim_loot[did]),
        }

    # First versions (1.14+ from official-version history; older fallback is refined below when history is available).
    try:
        releases, history_ids = load_history(ROOT / args.history_cache, "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
        legacy_113 = load_113_2_item_ids(ROOT / args.history_cache)
        mcdex_first = load_mcdex_first_versions(ROOT / args.history_cache, candidates)
        first_versions = compute_first_versions(candidates, history_ids, releases, legacy_113, mcdex_first)
    except Exception as exc:
        print(f"WARN: version history unavailable: {exc}", file=sys.stderr)
        first_versions = {iid: "1.0" for iid in candidates}
    # 1.20.3/1.20.5 shipped some Update 1.21 features only behind the experimental
    # data pack. "First joined" means the first normal release family, so ignore
    # those experimental debuts (audited from each item's Java Edition history).
    fv_arg = Path(args.first_version_audit)
    fv_path = fv_arg if fv_arg.is_absolute() else ROOT / fv_arg
    fv_doc = read_json(fv_path)
    fv_overrides = fv_doc.get("experimental_preview_overrides", {})
    if not isinstance(fv_overrides, dict):
        raise SystemExit(f"首次版本审计文件缺少 experimental_preview_overrides: {fv_path}")
    unknown_fv = sorted(set(fv_overrides) - set(candidates))
    if unknown_fv:
        raise SystemExit(f"首次版本审计包含未知物品: {unknown_fv[:5]}")
    for iid, family in fv_overrides.items():
        if not isinstance(family, str) or first_versions.get(iid) != "1.20":
            raise SystemExit(f"首次版本审计假设不成立: {iid} 当前={first_versions.get(iid)} 覆盖={family!r}")
        first_versions[iid] = family
    # First-version ledger for a handful of well-known items that predate mcmeta's 1.14 coverage.
    legacy_first = {
        "minecraft:stone": "1.0", "minecraft:dirt": "1.0", "minecraft:cobblestone": "1.0",
        "minecraft:oak_planks": "1.0", "minecraft:diamond": "1.0", "minecraft:spawner": "1.0",
        "minecraft:written_book": "1.0", "minecraft:potion": "1.0", "minecraft:map": "1.0",
        "minecraft:shears": "1.0", "minecraft:iron_bars": "1.0", "minecraft:end_portal_frame": "1.0",
    }
    for iid, family in legacy_first.items():
        if iid in candidates and first_versions.get(iid, "1.0") == "1.0":
            first_versions[iid] = family
    version_families = sorted(set(first_versions.values()) | {version_family(v) for v in releases},
                              key=lambda v: semantic_version(v))

    # Difficulty: explicit frozen metadata derived from audited categories / rarity / names.
    easy = {"minecraft:dirt", "minecraft:cobblestone", "minecraft:wheat", "minecraft:bread",
            "minecraft:diamond", "minecraft:stone", "minecraft:oak_planks", "minecraft:stick",
            "minecraft:coal", "minecraft:iron_ingot", "minecraft:apple", "minecraft:glass"}
    expert_always = {
        "minecraft:dragon_egg", "minecraft:echo_shard", "minecraft:heavy_core", "minecraft:elytra",
        "minecraft:nether_star", "minecraft:budding_amethyst", "minecraft:reinforced_deepslate",
        "minecraft:end_portal_frame", "minecraft:bedrock", "minecraft:trial_spawner", "minecraft:vault",
        "minecraft:creaking_heart", "minecraft:disc_fragment_5", "minecraft:ancient_debris",
    }
    hard_words = ("end_", "nether_", "wither", "dragon", "sculk", "echo", "shulker", "elytra",
                  "trident", "trial_", "ominous", "heart_of_the_sea", "nautilus_shell", "breeze",
                  "mace", "heavy_core", "smiting", "smithing", "sherd", "banner_pattern", "skull",
                  "head", "music_disc", "enchanted", "golden_apple", "respawn_anchor", "lodestone",
                  "conduit", "beacon", "end_crystal", "crying_obsidian", "suspicious", "sulfur",
                  "cinnabar")

    def difficulty_for(iid):
        if iid in easy:
            return "NORMAL"
        if iid in expert_always:
            return "EXPERT"
        rarity = components.get(iid, {}).get("minecraft:rarity")
        if rarity == "epic":
            return "EXPERT"
        if rarity in ("rare", "uncommon"):
            return "HARD"
        s = short(iid)
        if any(w in s for w in hard_words):
            return "HARD"
        if iid in natural_items and "minecraft:nether" in s:
            return "HARD"
        return "NORMAL"

    # Build item facts.
    feature_block_only = {
        "feature.ignitable": lambda iid, bid: bid in burnable if bid else None,
        "feature.oxidizable": lambda iid, bid: copper_chain[bid]["canOxidize"] if bid in copper_chain else None,
        "feature.container": lambda iid, bid: short(bid) in CONTAINER_BLOCKS if bid else None,
        "feature.transparent": lambda iid, bid: (not block_flags.get(bid, {}).get("canOcclude", True)) if bid else None,
        "feature.powerable": lambda iid, bid: short(bid) in POWERABLE_BLOCKS if bid else None,
        "feature.gravity": lambda iid, bid: bid in falling if bid else None,
    }
    stackable = {i for i in candidates if components.get(i, {}).get("minecraft:max_stack_size", 64) > 1}
    # Complete per-item renewable audit (see tools/knowledge/renewable-audit.json).
    # Every survival-visible item must be explicitly covered; there is no default.
    audit_arg = Path(args.renewable_audit)
    audit_path = audit_arg if audit_arg.is_absolute() else ROOT / audit_arg
    audit_doc = read_json(audit_path)
    renewable_audit = audit_doc.get("items")
    if not isinstance(renewable_audit, dict):
        raise SystemExit(f"可再生审计文件缺少 items 映射: {audit_path}")
    missing_audit = sorted(set(candidates) - set(renewable_audit))
    extra_audit = sorted(set(renewable_audit) - set(candidates))
    if missing_audit or extra_audit:
        raise SystemExit(f"可再生审计覆盖不一致：缺失 {len(missing_audit)}，多余 {len(extra_audit)}")
    if any(type(v) is not bool for v in renewable_audit.values()):
        raise SystemExit("可再生审计 items 的值必须全部是 JSON 布尔值")

    def is_renewable(iid):
        return renewable_audit[iid]

    def material_of(iid):
        s = short(iid)
        for prefix, value in (("wooden_", "wood"), ("stone_", "stone"), ("copper_", "copper"),
                              ("iron_", "iron"), ("golden_", "gold"), ("diamond_", "diamond"),
                              ("netherite_", "netherite"), ("leather_", "leather"),
                              ("chainmail_", "chainmail"), ("turtle_", "turtle_scute"),
                              ("armadillo_", "armadillo_scute")):
            if s.startswith(prefix) and (
                    "tool" in s or "pickaxe" in s or "axe" in s or "shovel" in s or "hoe" in s or
                    "sword" in s or "spear" in s or "helmet" in s or "chestplate" in s or
                    "leggings" in s or "boots" in s or "horse_armor" in s or "wolf_armor" in s or
                    "nautilus_armor" in s):
                return value
        if s == "turtle_helmet":
            return "turtle_scute"
        if s == "wolf_armor":
            return "armadillo_scute"
        return None

    def color_of(iid):
        s = short(iid)
        for c in sorted(COLORS, key=len, reverse=True):
            if s.startswith(c + "_"):
                suffix = s[len(c) + 1:]
                if suffix in ("wool", "carpet", "terracotta", "glazed_terracotta", "concrete",
                               "concrete_powder", "stained_glass", "stained_glass_pane", "candle",
                               "shulker_box", "bed", "banner", "dye", "bundle", "harness", "cushion"):
                    return c
        return None

    def is_plant_category(iid):
        return iid in cats.get("subject.plant", {}).get("members", [])

    # Determine which leaves will exist in the tree. Location/version labels are
    # needed by the compiled tree.
    tree_locations = {
        "structure": sorted(location_defs["structure"]),
        "biome": sorted(location_defs["biome"]),
        "dimension": sorted(DIMENSION_LABELS),
    }

    # Action predicates.
    def action_values(iid):
        s = short(iid)
        comp = components.get(iid, {})
        consumable = comp.get("minecraft:consumable")
        anim = (consumable or {}).get("animation") if isinstance(consumable, dict) else None
        eat = isinstance(consumable, dict) and anim in (None, "eat")
        drink = anim == "drink"
        equ = comp.get("minecraft:equippable")
        wear = isinstance(equ, dict) and ("allowed_entities" not in equ) and equ.get("slot") in (
            "head", "chest", "legs", "feet", "offhand") or (isinstance(equ, dict) and equ.get("slot") == "offhand")
        place = iid in block_form_items
        throw_ids = {"snowball", "egg", "ender_pearl", "experience_bottle", "splash_potion",
                     "lingering_potion", "wind_charge", "trident"}
        throw = s in throw_ids or "spear" in s
        u = item_use.get(iid, {})
        use = bool(u.get("use") or u.get("useOn") or eat or drink or throw or wear)
        return {
            "action.use": use, "action.eat": eat, "action.drink": drink,
            "action.place_block": place, "action.throw": throw, "action.wear": wear,
        }

    # Process membership.
    input_members = {}
    output_members = {}
    for proc in INPUT_PROCESSES:
        if proc == "brewing":
            input_members[proc] = BREWING_INPUTS & candidates
        elif proc == "villager_buy":
            input_members[proc] = villager_wants & candidates
        elif proc == "piglin_barter":
            input_members[proc] = {"minecraft:gold_ingot"} & candidates
        else:
            input_members[proc] = set(recipe_ingredients.get(proc, {})) & candidates
            input_members[proc] |= {i for i in candidates if any(i in r for r in [])}
    for proc in OUTPUT_PROCESSES:
        if proc == "brewing":
            output_members[proc] = {"minecraft:potion", "minecraft:splash_potion", "minecraft:lingering_potion"} & candidates
        elif proc == "villager_sell":
            # Only actual villagers; wandering trader is intentionally a different source.
            trade_gives, _, _, _ = load_trades_for_villagers_only(generated)
            output_members[proc] = trade_gives & candidates
        elif proc == "piglin_barter":
            out = set()
            for tid in loot_raw:
                if tid.endswith("gameplay/piglin_bartering") or tid.endswith("gameplay/piglin_bartering"):
                    out |= loot_resolve(tid)
            output_members[proc] = out & candidates
        elif proc == "mob_drop":
            out = set()
            for tid in loot_raw:
                if tid.startswith("minecraft:entities/") or tid.endswith("gameplay/armadillo_shed"):
                    out |= loot_resolve(tid)
            output_members[proc] = out & candidates
        elif proc == "fishing":
            out = set()
            for tid in loot_raw:
                if tid.startswith("minecraft:gameplay/fishing"):
                    out |= loot_resolve(tid)
            output_members[proc] = out & candidates
        elif proc == "archaeology":
            out = set()
            for tid in loot_raw:
                if tid.startswith("minecraft:archaeology/"):
                    out |= loot_resolve(tid)
            output_members[proc] = out & candidates
        else:
            output_members[proc] = recipe_outputs.get(proc, set()) & candidates

    # Brewing reverse index: item-type answers, only for audited ingredients.
    for ing in BREWING_INPUTS & candidates:
        for res in ("minecraft:potion", "minecraft:splash_potion", "minecraft:lingering_potion"):
            if res in candidates:
                recipe_ingredients["brewing"][ing].add(res)
    for proc in ("villager_buy", "piglin_barter"):
        pass
    # Item-parameter ingredient index for villagers/piglin: a wants item can lead to the
    # corresponding outputs; we intentionally keep this to actual recipe processes plus brewing.

    # Build per-item explicit booleans/attributes and assemble snapshot items.
    items = {}
    boolean_leaf_keys = []
    for iid in sorted(candidates):
        bid = block_of(iid)
        booleans = {}
        av = action_values(iid)
        booleans.update(av)
        for key, fn in feature_block_only.items():
            value = fn(iid, bid)
            if value is not None:
                booleans[key] = bool(value)
        booleans["feature.fuel"] = iid in fuel_items
        booleans["feature.renewable"] = is_renewable(iid)
        booleans["feature.stackable"] = iid in stackable
        for category in cats.values():
            if iid in category["members"]:
                booleans["category." + category["id"]] = True
        # Keep every boolean predicate explicit for the item, including category false.
        # (Packed below after the full category list is known.)
        for sid in tree_locations["structure"]:
            booleans["location.structure." + short(sid)] = (
                block_item_by_block.get(bid) in structure_natural_blocks.get(sid, set()) if bid else False) or iid in structure_loot_items.get(sid, set())
        for bid2 in tree_locations["biome"]:
            booleans["location.biome." + short(bid2)] = (
                (bid in biomes.get(bid2, set()) if bid else False) or iid in biome_loot.get(bid2, set()))
        for dim in tree_locations["dimension"]:
            booleans["location.dimension." + short(dim)] = (
                (bid in dim_blocks.get(dim, set()) if bid else False) or iid in dim_loot.get(dim, set()))
        for proc in INPUT_PROCESSES:
            booleans["process.input." + proc] = iid in input_members.get(proc, set())
        for proc in OUTPUT_PROCESSES:
            booleans["process.obtain." + proc] = iid in output_members.get(proc, set())
        numbers = {"max_stack": int(components.get(iid, {}).get("minecraft:max_stack_size", 1))}
        md = components.get(iid, {}).get("minecraft:max_damage")
        if isinstance(md, (int, float)):
            numbers["durability"] = int(md)
        # Attack damage: player base 1 + main-hand attack_damage modifiers.
        attack = 1.0
        for mod in components.get(iid, {}).get("minecraft:attribute_modifiers", []) or []:
            if isinstance(mod, dict) and str(mod.get("type", "")).endswith("attack_damage"):
                if mod.get("slot") in (None, "mainhand", "hand"):
                    attack += float(mod.get("amount", 0.0))
        numbers["attack_damage"] = int(round(attack))
        attrs = {}
        material = material_of(iid)
        if material:
            attrs["material"] = material
        color = color_of(iid)
        if color:
            attrs["color"] = color
        if isinstance(bid, str) and bid in copper_chain:
            attrs["waxed"] = bool(copper_chain[bid]["waxed"])
        if isinstance(bid, str):
            if bid in strippables:
                attrs["stripped"] = False
            if bid in set(strippables.values()):
                attrs["stripped"] = True
        en_name = translated_name(iid, components, en, zh)
        zh_name = translated_name(iid, components, zh, en)
        items[iid] = {
            "id": iid, "zhName": zh_name, "enName": en_name,
            "icon": short(components.get(iid, {}).get("minecraft:item_model", iid)),
            "difficulty": difficulty_for(iid),
            "booleans": booleans,
            "numbers": numbers,
            "attributes": attrs,
            "firstVersion": first_versions.get(iid, "1.0"),
            "hasBlockForm": bid is not None,
            "sources": sorted(survival_evidence.get(iid, [])),
        }

    # 26.2 gives smithing templates, banner patterns and music discs one generic
    # item name and carries the variant name in ".new"/".desc". Keep the base word
    # searchable but make every display name unique for question/guess UI.
    for field in ("zhName", "enName"):
        seen_names = {}
        for iid, item in items.items():
            name = item[field]
            if name in seen_names:
                raise SystemExit(f"重复的{field}「{name}」: {seen_names[name]} / {iid}")
            seen_names[name] = iid

    # Define the leaf predicate catalog after items, so every boolean leaf can be
    # validated as explicit true/false for every item (with block-only exceptions).
    leaf_catalog = []
    for key, label, q in [
        ("action.use", "使用", "它能被玩家使用吗？"), ("action.eat", "食用", "它能被玩家食用吗？"),
        ("action.drink", "饮用", "它能被玩家饮用吗？"), ("action.place_block", "作为方块放置", "它能被玩家作为方块放置吗？"),
        ("action.throw", "掷出", "它能被玩家掷出吗？"), ("action.wear", "穿戴", "它能被玩家穿戴吗？"),
    ]:
        leaf_catalog.append({"id": key, "type": "boolean", "key": key, "label": label, "question": q})
    for key, label, q in [
        ("feature.ignitable", "可点燃", "它的方块形态能被火点燃吗？"),
        ("feature.fuel", "可作为燃料", "它能作为熔炉燃料吗？"),
        ("feature.renewable", "可再生", "它在原版生存中是可再生资源吗？"),
        ("feature.oxidizable", "可氧化", "它的方块形态仍能继续氧化吗？"),
        ("feature.container", "为容器", "它的方块形态是容器吗？"),
        ("feature.transparent", "为透明方块", "它的方块形态是不遮挡相邻面的透明方块吗？"),
        ("feature.powerable", "可被充能", "它的方块形态可接受红石信号并作出激活行为吗？"),
        ("feature.stackable", "可堆叠", "它能堆叠到两个或更多吗？"),
        ("feature.gravity", "方块受重力影响", "它的方块形态失去支撑时会下落吗？"),
    ]:
        leaf_catalog.append({"id": key, "type": "boolean", "key": key, "label": label, "question": q,
                             "blockOnly": key in feature_block_only,
                             "partialBlock": key == "feature.oxidizable"})
    for c in cats.values():
        leaf_catalog.append({"id": "category." + c["id"], "type": "boolean", "key": "category." + c["id"],
                             "label": c["label"], "question": f"它属于「{c['label']}」类别吗？"})
    for sid in tree_locations["structure"]:
        leaf_catalog.append({"id": "location.structure." + short(sid), "type": "location", "key": "location.structure." + short(sid),
                             "label": location_defs["structure"][sid]["label"],
                             "question": f"它能在结构「{location_defs['structure'][sid]['label']}」中自然找到吗？"})
    for bid2 in tree_locations["biome"]:
        leaf_catalog.append({"id": "location.biome." + short(bid2), "type": "location", "key": "location.biome." + short(bid2),
                             "label": location_defs["biome"][bid2]["label"],
                             "question": f"它能在群系「{location_defs['biome'][bid2]['label']}」中自然找到吗？"})
    for did in tree_locations["dimension"]:
        leaf_catalog.append({"id": "location.dimension." + short(did), "type": "location", "key": "location.dimension." + short(did),
                             "label": location_defs["dimension"][did]["label"],
                             "question": f"它能在维度「{location_defs['dimension'][did]['label']}」中自然找到吗？"})
    for proc, label in INPUT_PROCESSES.items():
        leaf_catalog.append({"id": "process.input." + proc, "type": "process", "key": "process.input." + proc,
                             "label": label, "question": f"它能作为「{label}」的原料／投入品吗？"})
    for proc, label in OUTPUT_PROCESSES.items():
        leaf_catalog.append({"id": "process.obtain." + proc, "type": "process", "key": "process.obtain." + proc,
                             "label": label, "question": f"它能通过「{label}」过程获得吗？"})
    for key, label, metric in [("stack", "堆叠上限", "max_stack"), ("durability", "耐久", "durability"),
                               ("attack_damage", "攻击伤害", "attack_damage")]:
        for op, op_label in (("eq", "等于"), ("lt", "小于"), ("gt", "大于")):
            leaf_catalog.append({"id": f"number.{key}.{op}", "type": "number", "metric": metric, "op": op,
                                 "label": f"{label} {op_label}…", "questionTemplate": f"它的{label}{op_label}〔数值〕吗？"})
    for metric, label, values in [
        ("material", "材质", ["wood", "stone", "copper", "iron", "gold", "diamond", "netherite", "leather", "chainmail", "turtle_scute", "armadillo_scute"]),
        ("color", "颜色", COLORS),
    ]:
        for value in values:
            leaf_catalog.append({"id": f"attribute.{metric}.{value}", "type": "attribute", "metric": metric, "value": value,
                                 "label": f"{label}是「{value}」", "questionTemplate": f"它的{label}是「{value}」吗？"})
    for metric, label in (("waxed", "是否涂蜡"), ("stripped", "是否去皮")):
        for value, text in ((True, "是"), (False, "不是")):
            leaf_catalog.append({"id": f"attribute.{metric}.{str(value).lower()}", "type": "attribute", "metric": metric,
                                 "value": value, "label": f"{label}：{text}", "questionTemplate": f"它{label}吗？"})
    harvest_leaf_order = (
        ("speed", "sword", "剑", "用「剑」加速挖掘它是否更快？", "只判断速度，不判断是否掉落本体。"),
        ("speed", "pickaxe", "镐", "用「镐」加速挖掘它是否更快？", "只判断速度，不判断是否掉落本体。"),
        ("speed", "shovel", "铲", "用「铲」加速挖掘它是否更快？", "只判断速度，不判断是否掉落本体。"),
        ("speed", "axe", "斧", "用「斧」加速挖掘它是否更快？", "只判断速度，不判断是否掉落本体。"),
        ("speed", "hoe", "锄", "用「锄」加速挖掘它是否更快？", "只判断速度，不判断是否掉落本体。"),
        ("speed", "shears", "剪刀", "用「剪刀」加速挖掘它是否更快？", "只判断速度，不判断是否掉落本体。"),
        ("drop", "sword", "剑", "用「剑」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "pickaxe", "镐", "用「镐」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "shovel", "铲", "用「铲」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "axe", "斧", "用「斧」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "hoe", "锄", "用「锄」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "shears", "剪刀", "用「剪刀」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "silk_touch", "精准采集工具", "用「精准采集工具」采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
        ("drop", "hand", "空手", "空手采集它能否掉落本体？", "判断能否掉落方块本体，不只看速度。"),
    )
    for mode, tool, glabel, question_text, description in harvest_leaf_order:
        leaf_catalog.append({"id": f"harvest.{mode}.{tool}", "type": "harvest", "mode": mode, "tool": tool,
                             "label": glabel, "question": question_text, "description": description})
    for proc, label in (("crafting", "合成"), ("furnace", "熔炉熔炼"), ("blasting", "高炉"), ("smoking", "烟熏炉"),
                        ("campfire", "营火烹饪"), ("stonecutting", "切石"), ("smithing", "锻造"), ("brewing", "酿造")):
        leaf_catalog.append({"id": "ingredient." + proc, "type": "ingredient", "process": proc,
                             "label": label, "questionTemplate": f"它能由〔X〕作为原料，通过「{label}」获得吗？"})
    for family in version_families:
        for comparison, glabel, question_text in (
                ("before", "先于", f"它首次加入 Java 版的版本先于「{family}」吗？"),
                ("equal", "在", f"它首次加入 Java 版的版本是「{family}」吗？"),
                ("after", "晚于", f"它首次加入 Java 版的版本晚于「{family}」吗？")):
            leaf_catalog.append({"id": f"version.{comparison}.{family}", "type": "version", "value": family,
                                 "comparison": comparison, "label": f"{glabel} {family} 被加入",
                                 "question": question_text})

    # Presentation icons: every option and every final leaf has an icon item id.
    # These are display-only item models (rendered on a clock base by ItemCreator)
    # and never change any fact or answer.
    CATEGORY_ICONS = {
        "subject.plant": "minecraft:oak_sapling", "subject.ore": "minecraft:gold_ore",
        "subject.potion": "minecraft:potion", "subject.enchanted_book": "minecraft:enchanted_book",
        "subject.wool": "minecraft:white_wool", "subject.dye": "minecraft:red_dye",
        "subject.terracotta": "minecraft:terracotta",
        "subject.smithing_template": "minecraft:netherite_upgrade_smithing_template",
        "subject.banner_pattern": "minecraft:creeper_banner_pattern",
        "subject.food": "minecraft:bread", "subject.equipment": "minecraft:diamond_chestplate",
        "subject.container": "minecraft:chest", "subject.fuel": "minecraft:coal",
        "creative.building_blocks": "minecraft:bricks",
        "creative.colored_blocks": "minecraft:cyan_concrete",
        "creative.natural_blocks": "minecraft:grass_block",
        "creative.functional_blocks": "minecraft:crafting_table",
        "creative.redstone_blocks": "minecraft:redstone",
        "creative.tools_and_utilities": "minecraft:iron_pickaxe",
        "creative.combat": "minecraft:diamond_sword",
        "creative.food_and_drinks": "minecraft:golden_apple",
        "creative.ingredients": "minecraft:iron_ingot",
        "creative.spawn_eggs": "minecraft:spawner",
        "creative.op_blocks": "minecraft:painting",
        "tag.logs": "minecraft:oak_log", "tag.planks": "minecraft:oak_planks",
        "tag.leaves": "minecraft:oak_leaves", "tag.saplings": "minecraft:oak_sapling",
        "tag.flowers": "minecraft:poppy", "tag.small_flowers": "minecraft:dandelion",
        "tag.wool": "minecraft:white_wool", "tag.wool_carpets": "minecraft:white_carpet",
        "tag.glazed_terracotta": "minecraft:white_glazed_terracotta",
        "tag.banners": "minecraft:white_banner", "tag.beds": "minecraft:red_bed",
        "tag.signs": "minecraft:oak_sign", "tag.hanging_signs": "minecraft:oak_hanging_sign",
        "tag.buttons": "minecraft:oak_button", "tag.doors": "minecraft:oak_door",
        "tag.trapdoors": "minecraft:oak_trapdoor", "tag.fences": "minecraft:oak_fence",
        "tag.fence_gates": "minecraft:oak_fence_gate", "tag.slabs": "minecraft:stone_slab",
        "tag.stairs": "minecraft:stone_stairs", "tag.walls": "minecraft:cobblestone_wall",
        "tag.boats": "minecraft:oak_boat", "tag.shulker_boxes": "minecraft:shulker_box",
        "tag.coals": "minecraft:coal", "tag.fishes": "minecraft:cod", "tag.arrows": "minecraft:arrow",
    }
    VERSION_ICONS = {
        "1.0": "minecraft:dragon_egg", "1.1": "minecraft:zombie_spawn_egg",
        "1.2": "minecraft:jungle_sapling", "1.3": "minecraft:emerald",
        "1.4": "minecraft:beacon", "1.5": "minecraft:hopper",
        "1.6": "minecraft:saddle", "1.7": "minecraft:terracotta",
        "1.8": "minecraft:slime_block", "1.9": "minecraft:elytra",
        "1.10": "minecraft:magma_block", "1.11": "minecraft:shulker_box",
        "1.12": "minecraft:white_concrete", "1.13": "minecraft:trident",
        "1.14": "minecraft:bamboo", "1.15": "minecraft:honey_bottle",
        "1.16": "minecraft:netherite_ingot", "1.17": "minecraft:copper_ingot",
        "1.18": "minecraft:music_disc_otherside", "1.19": "minecraft:echo_shard",
        "1.20": "minecraft:cherry_sapling", "1.21": "minecraft:mace",
        "26.1": "minecraft:golden_dandelion", "26.2": "minecraft:sulfur",
    }
    PROCESS_ICONS = {
        "crafting": "minecraft:crafting_table", "furnace": "minecraft:furnace",
        "blasting": "minecraft:blast_furnace", "smoking": "minecraft:smoker",
        "campfire": "minecraft:campfire", "stonecutting": "minecraft:stonecutter",
        "smithing": "minecraft:smithing_table", "brewing": "minecraft:brewing_stand",
        "villager_buy": "minecraft:emerald", "villager_sell": "minecraft:emerald_block",
        "piglin_barter": "minecraft:gold_ingot", "mob_drop": "minecraft:rotten_flesh",
        "fishing": "minecraft:fishing_rod", "archaeology": "minecraft:brush",
    }
    ACTION_ICONS = {
        "use": "minecraft:oak_button", "eat": "minecraft:bread", "drink": "minecraft:milk_bucket",
        "place_block": "minecraft:grass_block", "throw": "minecraft:snowball",
        "wear": "minecraft:diamond_chestplate",
    }
    FEATURE_ICONS = {
        "ignitable": "minecraft:flint_and_steel", "fuel": "minecraft:coal",
        "renewable": "minecraft:bone_meal", "oxidizable": "minecraft:copper_block",
        "container": "minecraft:chest", "transparent": "minecraft:glass",
        "powerable": "minecraft:redstone_torch", "stackable": "minecraft:iron_ingot",
        "gravity": "minecraft:sand",
    }
    HARVEST_ICONS = {
        "speed.sword": "minecraft:iron_sword", "speed.pickaxe": "minecraft:iron_pickaxe",
        "speed.shovel": "minecraft:iron_shovel", "speed.axe": "minecraft:iron_axe",
        "speed.hoe": "minecraft:iron_hoe", "speed.shears": "minecraft:shears",
        "drop.sword": "minecraft:diamond_sword", "drop.pickaxe": "minecraft:diamond_pickaxe",
        "drop.shovel": "minecraft:diamond_shovel", "drop.axe": "minecraft:diamond_axe",
        "drop.hoe": "minecraft:diamond_hoe", "drop.shears": "minecraft:shears",
        "drop.silk_touch": "minecraft:enchanted_book", "drop.hand": "minecraft:barrier",
    }
    NUMBER_ICONS = {
        "stack.eq": "minecraft:chest", "stack.lt": "minecraft:barrel", "stack.gt": "minecraft:shulker_box",
        "durability.eq": "minecraft:anvil", "durability.lt": "minecraft:grindstone",
        "durability.gt": "minecraft:smithing_table",
        "attack_damage.eq": "minecraft:iron_sword", "attack_damage.lt": "minecraft:wooden_sword",
        "attack_damage.gt": "minecraft:diamond_sword",
    }
    MATERIAL_ICONS = {
        "wood": "minecraft:oak_planks", "stone": "minecraft:stone", "copper": "minecraft:copper_ingot",
        "iron": "minecraft:iron_ingot", "gold": "minecraft:gold_ingot", "diamond": "minecraft:diamond",
        "netherite": "minecraft:netherite_ingot", "leather": "minecraft:leather",
        "chainmail": "minecraft:iron_chain", "turtle_scute": "minecraft:turtle_scute",
        "armadillo_scute": "minecraft:armadillo_scute",
    }
    STRUCTURE_ICONS = {
        "ancient_city": "minecraft:sculk_catalyst", "bastion_remnant": "minecraft:gilded_blackstone",
        "buried_treasure": "minecraft:heart_of_the_sea", "desert_pyramid": "minecraft:sandstone",
        "end_city": "minecraft:purpur_block", "fortress": "minecraft:nether_bricks",
        "igloo": "minecraft:snow_block", "jungle_pyramid": "minecraft:mossy_cobblestone",
        "mansion": "minecraft:dark_oak_planks", "mineshaft": "minecraft:rail",
        "mineshaft_mesa": "minecraft:rail", "monument": "minecraft:prismarine",
        "nether_fossil": "minecraft:bone_block", "ocean_ruin_cold": "minecraft:prismarine_bricks",
        "ocean_ruin_warm": "minecraft:sandstone", "pillager_outpost": "minecraft:crossbow",
        "shipwreck": "minecraft:oak_boat", "shipwreck_beached": "minecraft:spruce_boat",
        "stronghold": "minecraft:stone_bricks", "swamp_hut": "minecraft:cauldron",
        "trail_ruins": "minecraft:brush", "trial_chambers": "minecraft:trial_key",
        "village_plains": "minecraft:hay_block", "village_desert": "minecraft:sandstone",
        "village_savanna": "minecraft:acacia_planks", "village_snowy": "minecraft:snow_block",
        "village_taiga": "minecraft:spruce_planks", "ruined_portal": "minecraft:crying_obsidian",
        "ruined_portal_desert": "minecraft:crying_obsidian", "ruined_portal_jungle": "minecraft:crying_obsidian",
        "ruined_portal_mountain": "minecraft:crying_obsidian", "ruined_portal_nether": "minecraft:crying_obsidian",
        "ruined_portal_ocean": "minecraft:crying_obsidian", "ruined_portal_swamp": "minecraft:crying_obsidian",
    }
    STRUCTURE_PALETTE = [
        "minecraft:cobblestone", "minecraft:mossy_stone_bricks", "minecraft:deepslate_bricks",
        "minecraft:end_stone_bricks", "minecraft:quartz_block", "minecraft:red_sandstone",
        "minecraft:polished_blackstone_bricks", "minecraft:prismarine_bricks", "minecraft:oak_planks",
        "minecraft:spruce_planks", "minecraft:birch_planks", "minecraft:jungle_planks",
        "minecraft:acacia_planks", "minecraft:dark_oak_planks", "minecraft:mangrove_planks",
        "minecraft:cherry_planks", "minecraft:bamboo_planks", "minecraft:crimson_planks",
        "minecraft:warped_planks", "minecraft:copper_block", "minecraft:iron_block",
        "minecraft:gold_block", "minecraft:diamond_block", "minecraft:emerald_block",
        "minecraft:lapis_block", "minecraft:redstone_block", "minecraft:coal_block",
        "minecraft:amethyst_block", "minecraft:obsidian", "minecraft:sponge",
        "minecraft:hay_block", "minecraft:brick_block", "minecraft:stone",
        "minecraft:granite", "minecraft:diorite", "minecraft:andesite",
    ]
    BIOME_PALETTE = [
        "minecraft:grass_block", "minecraft:dirt", "minecraft:coarse_dirt", "minecraft:podzol",
        "minecraft:rooted_dirt", "minecraft:mycelium", "minecraft:sand", "minecraft:red_sand",
        "minecraft:gravel", "minecraft:clay", "minecraft:ice", "minecraft:packed_ice",
        "minecraft:blue_ice", "minecraft:snow_block", "minecraft:powder_snow_bucket", "minecraft:mud",
        "minecraft:moss_block", "minecraft:stone", "minecraft:granite", "minecraft:diorite",
        "minecraft:andesite", "minecraft:deepslate", "minecraft:tuff", "minecraft:calcite",
        "minecraft:dripstone_block", "minecraft:amethyst_block", "minecraft:budding_amethyst",
        "minecraft:sculk", "minecraft:sculk_catalyst", "minecraft:netherrack", "minecraft:soul_sand",
        "minecraft:basalt", "minecraft:blackstone", "minecraft:magma_block", "minecraft:glowstone",
        "minecraft:shroomlight", "minecraft:end_stone", "minecraft:purpur_block",
        "minecraft:chorus_plant", "minecraft:oak_log", "minecraft:spruce_log", "minecraft:birch_log",
        "minecraft:jungle_log", "minecraft:acacia_log", "minecraft:dark_oak_log",
        "minecraft:mangrove_log", "minecraft:cherry_log", "minecraft:pale_oak_log",
        "minecraft:bamboo_block", "minecraft:crimson_stem", "minecraft:warped_stem",
        "minecraft:cactus", "minecraft:sugar_cane", "minecraft:bamboo", "minecraft:kelp",
        "minecraft:seagrass", "minecraft:dead_bush", "minecraft:lily_pad", "minecraft:vine",
        "minecraft:terracotta", "minecraft:snow", "minecraft:moss_carpet", "minecraft:brown_mushroom",
        "minecraft:red_mushroom", "minecraft:oak_leaves", "minecraft:spruce_leaves",
    ]
    STRUCTURE_IDS = [norm(sid) for sid in tree_locations["structure"]]
    BIOME_IDS = [norm(bid) for bid in tree_locations["biome"]]
    structure_fallback = {sid: STRUCTURE_PALETTE[i % len(STRUCTURE_PALETTE)] for i, sid in enumerate(STRUCTURE_IDS)}
    biome_fallback = {bid: BIOME_PALETTE[i % len(BIOME_PALETTE)] for i, bid in enumerate(BIOME_IDS)}
    DIMENSION_ICONS = {"minecraft:overworld": "minecraft:grass_block",
                       "minecraft:the_end": "minecraft:end_stone",
                       "minecraft:the_nether": "minecraft:netherrack"}

    def icon_for_leaf(leaf_id):
        if leaf_id.startswith("category."):
            category_id = leaf_id[len("category."):]
            if category_id in CATEGORY_ICONS:
                return CATEGORY_ICONS[category_id]
            members = cats.get(category_id, {}).get("members", [])
            return members[0] if members else "minecraft:compass"
        if leaf_id.startswith("action."):
            return ACTION_ICONS[leaf_id[len("action."):]]
        if leaf_id.startswith("feature."):
            return FEATURE_ICONS[leaf_id[len("feature."):]]
        if leaf_id.startswith("harvest."):
            return HARVEST_ICONS[leaf_id[len("harvest."):]]
        if leaf_id.startswith("number."):
            return NUMBER_ICONS[leaf_id[len("number."):]]
        if leaf_id.startswith("ingredient."):
            return PROCESS_ICONS[leaf_id[len("ingredient."):]]
        if leaf_id.startswith("version."):
            parts = leaf_id.split(".", 2)
            comparison, family = parts[1], parts[2]
            if comparison == "before":
                return "minecraft:recovery_compass"
            if comparison == "after":
                return "minecraft:spyglass"
            return VERSION_ICONS[family]
        if leaf_id.startswith("location.dimension."):
            return DIMENSION_ICONS.get("minecraft:" + leaf_id[len("location.dimension."):], "minecraft:compass")
        if leaf_id.startswith("location.structure."):
            return STRUCTURE_ICONS.get(leaf_id[len("location.structure."):],
                                       structure_fallback.get("minecraft:" + leaf_id[len("location.structure."):], "minecraft:compass"))
        if leaf_id.startswith("location.biome."):
            return biome_fallback.get("minecraft:" + leaf_id[len("location.biome."):], "minecraft:compass")
        if leaf_id.startswith("process.input."):
            return PROCESS_ICONS.get(leaf_id[len("process.input."):], "minecraft:crafting_table")
        if leaf_id.startswith("process.obtain."):
            return PROCESS_ICONS.get(leaf_id[len("process.obtain."):], "minecraft:chest")
        if leaf_id.startswith("attribute.material."):
            return MATERIAL_ICONS.get(leaf_id[len("attribute.material."):], "minecraft:iron_ingot")
        if leaf_id.startswith("attribute.color."):
            return "minecraft:" + leaf_id[len("attribute.color."):] + "_dye"
        if leaf_id.startswith("attribute.waxed."):
            return "minecraft:honeycomb" if leaf_id.endswith(".true") else "minecraft:copper_block"
        if leaf_id.startswith("attribute.stripped."):
            return "minecraft:stripped_oak_log" if leaf_id.endswith(".true") else "minecraft:oak_log"
        return "minecraft:compass"

    for leaf_entry in leaf_catalog:
        leaf_entry["icon"] = icon_for_leaf(leaf_entry["id"])

    # Coverage gate: every item x boolean leaf explicit, except audited block-only
    # availability which must be exactly the block-form item set.
    boolean_keys = [leaf["key"] for leaf in leaf_catalog if "key" in leaf]
    block_only_keys = [leaf["key"] for leaf in leaf_catalog if leaf.get("blockOnly")]
    partial_block_keys = {"feature.oxidizable"}
    for iid, item in items.items():
        b = item["booleans"]
        for key in boolean_keys:
            if key in block_only_keys:
                if not item["hasBlockForm"]:
                    if key in b:
                        raise AssertionError(f"non-block has block-only fact {iid} {key}")
                elif key in partial_block_keys:
                    bid = block_of(iid)
                    expected = bid in copper_chain
                    if expected and key not in b:
                        raise AssertionError(f"partial coverage missing {iid} {key}")
                    if not expected and key in b:
                        raise AssertionError(f"partial fact should be unavailable {iid} {key}")
                elif key not in b:
                    raise AssertionError(f"block coverage missing {iid} {key}")
            elif key not in b:
                # All non-block-only boolean predicates are total over the pool.
                b[key] = False

    # Fill missing locations/processes already done for booleans; add category false already.
    # Coverage for numbers/attributes.
    FORCED_APPLICABLE = {"max_stack", "attack_damage"}
    for iid, item in items.items():
        for metric in FORCED_APPLICABLE:
            if metric not in item["numbers"]:
                raise AssertionError(f"missing numeric {iid} {metric}")
        for metric in ("material", "color", "waxed", "stripped"):
            key = metric
            # Absence is the audited "not applicable" state; values that must exist
            # for a known class are checked by explicit regression tests and counts.
        if item["difficulty"] not in ("NORMAL", "HARD", "EXPERT"):
            raise AssertionError("bad difficulty " + iid)

    # Difficulty pool gate.
    difficulty_counts = collections.Counter(i["difficulty"] for i in items.values())
    for d in ("NORMAL", "HARD", "EXPERT"):
        assert difficulty_counts[d] > 0, f"empty difficulty pool {d}"

    # Harvest coverage: only block-form items are applicable; false is the
    # complement for every tool class in both audited question families.
    block_form_candidates = {i for i in candidates if i in block_form_items}
    harvest_speed, harvest_drop = compute_harvest_v2(
        harvest_tools, harvest_faster, harvest_required, block_form_candidates,
        runtime_block_items, runtime.get("blockFlags", {}), block_state_defaults,
        root / "loot_table" / "blocks", item_tags)
    for values in list(harvest_speed.values()) + list(harvest_drop.values()):
        assert set(values) <= block_form_candidates
    assert set(harvest_speed) == set(HARVEST_SPEED_CLASSES)
    assert set(harvest_drop) == set(HARVEST_DROP_CLASSES)
    harvest_snapshot = {"speed": harvest_speed, "drop": harvest_drop}

    # Location fact coverage: ensure location definitions cover every location leaf.
    for kind, defs in location_defs.items():
        for lid, d in defs.items():
            assert d["id"] == lid and d["label"]

    # Reverse recipes: only keep survival items and only for direct recipe processes.
    reverse = {}
    for proc in ("crafting", "furnace", "blasting", "smoking", "campfire", "stonecutting", "smithing", "brewing"):
        m = {}
        for ing, results in recipe_ingredients.get(proc, {}).items():
            if ing not in candidates:
                continue
            keep = sorted(x for x in results if x in candidates)
            if keep:
                m[ing] = keep
        reverse[proc] = m

    # Compile a compact immutable-looking tree onto the leaf catalog.
    def leaf(node_id, leaf_id):
        d = dict(next(l for l in leaf_catalog if l["id"] == leaf_id))
        d.update({"id": node_id, "leafId": leaf_id})
        return d

    def branch(node_id, label, children, search=None):
        return {"id": node_id, "label": label, "children": children, **({"searchTerms": search} if search else {})}

    # Tree labels can repeat; stable IDs are independent from visible wording.
    action_children = []
    for key, label in (("action.use", "使用"), ("action.eat", "食用"), ("action.drink", "饮用"),
                       ("action.place_block", "作为方块放置"), ("action.throw", "掷出"), ("action.wear", "穿戴")):
        action_children.append(leaf("actions:" + key.split(".", 1)[1], key))
    category_groups = []
    for kind, label in (("subject", "常用类别"), ("creative", "创造模式物品栏"), ("tag", "原版标签")):
        cs = [c for c in cats.values() if c["kind"] == kind]
        if cs:
            category_groups.append(branch("categories:" + kind, label,
                [leaf("categories:" + c["id"], "category." + c["id"]) for c in cs]))
    feature_children = []
    for key, label in (("feature.ignitable", "可点燃"), ("feature.fuel", "可作为燃料"),
                       ("feature.renewable", "可再生"), ("feature.oxidizable", "可氧化"),
                       ("feature.container", "为容器"), ("feature.transparent", "为透明方块"),
                       ("feature.powerable", "可被充能"), ("feature.stackable", "可堆叠"),
                       ("feature.gravity", "方块受重力影响")):
        feature_children.append(leaf("features:" + key.split(".", 1)[1], key))
    speed_children = [leaf("harvest:mine_speed:" + tool, "harvest.speed." + tool)
                      for mode, tool, _, _, _ in harvest_leaf_order if mode == "speed"]
    drop_children = [leaf("harvest:mine_drop:" + tool, "harvest.drop." + tool)
                     for mode, tool, _, _, _ in harvest_leaf_order if mode == "drop"]
    feature_children.append(branch("features:mine_speed", "由什么工具加速挖掘", speed_children))
    feature_children.append(branch("features:mine_drop", "由什么工具采集", drop_children))
    attribute_children = []
    for key, label in (("stack", "堆叠上限"), ("durability", "耐久"), ("attack_damage", "攻击伤害")):
        attribute_children.append(branch("attributes:" + key, label,
            [leaf(f"attributes:{key}:{op}", f"number.{key}.{op}") for op in ("eq", "lt", "gt")]))
    attribute_children.append(branch("attributes:material", "材质",
        [leaf("attributes:material:" + v, "attribute.material." + v) for v in ["wood", "stone", "copper", "iron", "gold", "diamond", "netherite", "leather", "chainmail", "turtle_scute", "armadillo_scute"]]))
    attribute_children.append(branch("attributes:color", "颜色",
        [leaf("attributes:color:" + c, "attribute.color." + c) for c in COLORS]))
    for metric, label, vals in (("waxed", "是否涂蜡", ((True, "是"), (False, "不是"))),
                                ("stripped", "是否去皮", ((True, "是"), (False, "不是")))):
        attribute_children.append(branch("attributes:" + metric, label,
            [leaf(f"attributes:{metric}:{str(v).lower()}", f"attribute.{metric}.{str(v).lower()}") for v, _ in vals]))
    location_children = [
        branch("locations:structure", "结构", [leaf("locations:structure:" + short(lid), "location.structure." + short(lid)) for lid in tree_locations["structure"]]),
        branch("locations:biome", "群系", [leaf("locations:biome:" + short(lid), "location.biome." + short(lid)) for lid in tree_locations["biome"]]),
        branch("locations:dimension", "维度", [leaf("locations:dimension:" + short(lid), "location.dimension." + short(lid)) for lid in tree_locations["dimension"]]),
    ]
    process_children = [
        branch("processes:input", "作为原料／投入品", [leaf("processes:input:" + p, "process.input." + p) for p in INPUT_PROCESSES]),
        branch("processes:obtain", "通过过程获得", [leaf("processes:obtain:" + p, "process.obtain." + p) for p in OUTPUT_PROCESSES]),
    ]
    ingredient_children = [leaf("ingredients:" + p, "ingredient." + p) for p in ("crafting", "furnace", "blasting", "smoking", "campfire", "stonecutting", "smithing", "brewing")]
    version_children = [
        branch("versions:" + f, f, [
            leaf("versions:" + f + ":before", "version.before." + f),
            leaf("versions:" + f + ":equal", "version.equal." + f),
            leaf("versions:" + f + ":after", "version.after." + f),
        ]) for f in version_families
    ]
    tree = branch("root", "请选择问题", [
        branch("root:actions", "能被玩家怎样操作", action_children),
        branch("root:categories", "属于什么类别", category_groups),
        branch("root:features", "有什么特性", feature_children),
        branch("root:attributes", "有什么属性", attribute_children),
        branch("root:locations", "能在哪里自然找到", location_children),
        branch("root:processes", "能怎样参与获取过程", process_children),
        branch("root:ingredients", "可由什么原料获得", ingredient_children),
        branch("root:versions", "加入版本是什么", version_children),
    ])
    NODE_ICONS = {
        "root": "minecraft:spyglass",
        "root:actions": "minecraft:oak_button", "root:categories": "minecraft:chest",
        "root:features": "minecraft:diamond_pickaxe", "root:attributes": "minecraft:anvil",
        "root:locations": "minecraft:filled_map", "root:processes": "minecraft:furnace",
        "root:ingredients": "minecraft:crafting_table", "root:versions": "minecraft:bookshelf",
        "categories:subject": "minecraft:poppy", "categories:creative": "minecraft:glowstone",
        "categories:tag": "minecraft:name_tag",
        "features:mine_speed": "minecraft:golden_pickaxe", "features:mine_drop": "minecraft:diamond_pickaxe",
        "attributes:stack": "minecraft:chest", "attributes:durability": "minecraft:anvil",
        "attributes:attack_damage": "minecraft:iron_sword", "attributes:material": "minecraft:iron_ingot",
        "attributes:color": "minecraft:red_dye", "attributes:waxed": "minecraft:honeycomb",
        "attributes:stripped": "minecraft:stripped_oak_log",
        "locations:structure": "minecraft:chiseled_stone_bricks", "locations:biome": "minecraft:grass_block",
        "locations:dimension": "minecraft:ender_eye",
        "processes:input": "minecraft:crafting_table", "processes:obtain": "minecraft:hopper",
    }

    def assign_branch_icons(node):
        if "children" not in node:
            return
        nid = node["id"]
        if nid.startswith("versions:"):
            node["icon"] = VERSION_ICONS[nid.split(":", 1)[1]]
        else:
            node["icon"] = NODE_ICONS.get(nid, "minecraft:compass")
        for child in node["children"]:
            assign_branch_icons(child)

    assign_branch_icons(tree)
    icon_ids = {entry["icon"] for entry in leaf_catalog}
    def collect_icons(node, out):
        if "icon" in node:
            out.add(node["icon"])
        for child in node.get("children", []):
            collect_icons(child, out)
    collect_icons(tree, icon_ids)
    unknown_icons = icon_ids - item_ids
    assert not unknown_icons, f"tree icons reference unknown items: {sorted(unknown_icons)}"

    # Coverage report numbers for auditability.
    report = {
        "minecraftVersion": runtime.get("minecraftVersion", "26.2"),
        "dataVersion": runtime.get("dataVersion"),
        "itemRegistry": len(registries["minecraft:item"]["entries"]),
        "survivalItems": len(items),
        "diffcultyCounts": dict(difficulty_counts),
        "booleanLeafCount": len(boolean_keys),
        "booleanFacts": sum(len(i["booleans"]) for i in items.values()),
        "categoryCount": len(cats),
        "locationCount": sum(len(v) for v in location_defs.values()),
        "templatesLoaded": len(templates),
        "structures": len(structure_json),
        "biomes": len(biomes),
        "firstVersionFamilies": version_families,
        "unresolved": 0,
        "warnings": [],
        "sourceHashes": {"serverJarSha256": sha256(server_jar), "runtimeProbeJsonSha256": sha256(ROOT / args.runtime_json if not Path(args.runtime_json).is_absolute() else Path(args.runtime_json)), "zhCnSha256": sha256(ROOT / args.zh_cn if not Path(args.zh_cn).is_absolute() else Path(args.zh_cn)), "enUsSha256": sha256(ROOT / args.en_us if not Path(args.en_us).is_absolute() else Path(args.en_us))},
    }
    snapshot = {
        "formatVersion": 1, "snapshotVersion": "minecraft-26.2-v1",
        "minecraftVersion": "26.2", "dataVersion": runtime.get("dataVersion"),
        "generatedBy": "tools/knowledge/generate_snapshot.py + VanillaProbe.java",
        "sourceHashes": report["sourceHashes"],
        "difficultyPools": ["NORMAL", "HARD", "EXPERT"],
        "items": items,
        "categories": list(cats.values()),
        "locations": location_defs,
        "harvest": harvest_snapshot,
        "reverseRecipes": reverse,
        "leafCatalog": leaf_catalog,
        "versionFamilies": version_families,
        "tree": tree,
        "provenance": {
            "rules": {
                "ignitable": "26.2 FireBlock.canBurn(defaultBlockState) via VanillaProbe",
                "fuel": "26.2 FuelValues.vanillaBurnTimes via VanillaProbe",
                "transparent": "BlockStateBase.canOcclude false via VanillaProbe",
                "oxidizable": "WeatheringCopper.getNext + HoneycombItem.WAX_OFF_BY_BLOCK via VanillaProbe",
                "container": "audited 26.2 store-item block list (CONTAINER_BLOCKS)",
                "powerable": "audited redstone-reactive block list (POWERABLE_BLOCKS)",
                "gravity": "FallingBlock instanceof via VanillaProbe",
                "renewable": "tools/knowledge/renewable-audit.json: complete per-item audit (Minecraft Wiki infobox/list, Java 26.2, vault-only counted non-renewable)",
                "locations": "worldgen JSON + structure NBT + spatial inclusion; manual Java-structure rule tables",
                "version": "official release history (1.14+ mcmeta) + mcdex pre-1.14 ledger; first-version-audit.json ignores 1.20.3/1.20.5 experimental-only Update 1.21 debuts",
            },
        },
        "coverage": {k: report[k] for k in ("survivalItems", "booleanLeafCount", "booleanFacts", "locationCount", "unresolved")},
    }
    # Add exact version facts and tree into runtime-friendly shape.
    # Self-describing content hash: exclude the hash field itself.
    canonical = json.dumps(snapshot, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    snapshot["contentHash"] = hashlib.sha256(canonical).hexdigest()
    out = ROOT / args.out if not Path(args.out).is_absolute() else Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(snapshot, ensure_ascii=False, indent=1, sort_keys=False) + "\n", encoding="utf-8")
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    out.with_suffix(out.suffix + ".sha256").write_text(digest + "\n", encoding="utf-8")
    report["snapshotContentHash"] = snapshot["contentHash"]
    report["snapshotBytes"] = out.stat().st_size
    rp = ROOT / args.report if not Path(args.report).is_absolute() else Path(args.report)
    rp.parent.mkdir(parents=True, exist_ok=True)
    rp.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


def translated_name(iid, components, lang, fallback_lang=None):
    comp = components.get(iid, {})
    nm = comp.get("minecraft:item_name")
    if isinstance(nm, dict) and isinstance(nm.get("translate"), str):
        key = nm["translate"]
        if key in lang:
            base = lang[key]
            sid = short(iid)
            cjk = any("\u4e00" <= ch <= "\u9fff" for ch in base)
            if sid.endswith("_smithing_template"):
                variant = lang.get(key + ".new")
                if fallback_lang and (not variant or not variant.strip()):
                    variant = fallback_lang.get(key + ".new")
                if variant and variant.strip():
                    return f"{variant}{base}" if cjk else f"{variant} {base}"
            if sid.endswith("_banner_pattern"):
                variant = lang.get(key + ".new")
                if fallback_lang and (not variant or not variant.strip()):
                    variant = fallback_lang.get(key + ".new")
                if variant and variant.strip():
                    return variant
            if sid.startswith("music_disc_"):
                desc = lang.get(key + ".desc")
                if fallback_lang and (not desc or not desc.strip()):
                    desc = fallback_lang.get(key + ".desc")
                if not desc or not desc.strip():
                    desc = sid.removeprefix("music_disc_").replace("_", " ")
                return f"{base}（{desc}）" if cjk else f"{base} ({desc})"
            return base
    return short(iid).replace("_", " ").title()


def load_trades_for_villagers_only(generated: Path):
    root = generated / "data" / "minecraft"
    gives, wants = set(), set()
    for p in (root / "villager_trade").rglob("*.json"):
        if "wandering_trader" in p.parts:
            continue
        d = read_json(p)
        for obj, target in ((d.get("gives", {}), gives), (d.get("wants", {}), wants)):
            for d2 in walk_dicts(obj):
                if isinstance(d2.get("id"), str) and d2["id"].startswith("minecraft:"):
                    target.add(d2["id"])
    return gives, wants, set(), set()


BREWING_INPUTS = {
    "minecraft:nether_wart", "minecraft:redstone", "minecraft:glowstone_dust",
    "minecraft:fermented_spider_eye", "minecraft:gunpowder", "minecraft:dragon_breath",
    "minecraft:magma_cream", "minecraft:sugar", "minecraft:rabbit_foot", "minecraft:glistering_melon_slice",
    "minecraft:spider_eye", "minecraft:ghast_tear", "minecraft:blaze_powder", "minecraft:turtle_helmet",
    "minecraft:phantom_membrane", "minecraft:golden_carrot", "minecraft:pufferfish",
    "minecraft:stone", "minecraft:amethyst_shard", "minecraft:rabbit_foot",
}
POWERABLE_BLOCKS = {
    "acacia_button", "birch_button", "crimson_button", "dark_oak_button", "jungle_button",
    "mangrove_button", "oak_button", "pale_oak_button", "spruce_button", "bamboo_button",
    "cherry_button", "warped_button", "stone_button", "polished_blackstone_button",
    "acacia_door", "birch_door", "copper_door", "crimson_door", "dark_oak_door", "iron_door",
    "jungle_door", "mangrove_door", "oak_door", "pale_oak_door", "spruce_door", "bamboo_door",
    "cherry_door", "warped_door", "exposed_copper_door", "weathered_copper_door",
    "oxidized_copper_door", "waxed_copper_door", "waxed_exposed_copper_door",
    "waxed_weathered_copper_door", "waxed_oxidized_copper_door",
    "acacia_fence_gate", "birch_fence_gate", "crimson_fence_gate", "dark_oak_fence_gate",
    "jungle_fence_gate", "mangrove_fence_gate", "oak_fence_gate", "pale_oak_fence_gate",
    "spruce_fence_gate", "bamboo_fence_gate", "cherry_fence_gate", "warped_fence_gate",
    "acacia_trapdoor", "birch_trapdoor", "crimson_trapdoor", "dark_oak_trapdoor", "iron_trapdoor",
    "jungle_trapdoor", "mangrove_trapdoor", "oak_trapdoor", "pale_oak_trapdoor", "spruce_trapdoor",
    "bamboo_trapdoor", "cherry_trapdoor", "warped_trapdoor", "copper_trapdoor",
    "exposed_copper_trapdoor", "weathered_copper_trapdoor", "oxidized_copper_trapdoor",
    "waxed_copper_trapdoor", "waxed_exposed_copper_trapdoor", "waxed_weathered_copper_trapdoor",
    "waxed_oxidized_copper_trapdoor", "note_block", "redstone_lamp", "tnt", "powered_rail",
    "activator_rail", "piston", "sticky_piston", "dispenser", "dropper", "hopper", "crafter",
    "bell", "copper_bulb", "exposed_copper_bulb", "weathered_copper_bulb", "oxidized_copper_bulb",
    "waxed_copper_bulb", "waxed_exposed_copper_bulb", "waxed_weathered_copper_bulb",
    "waxed_oxidized_copper_bulb",
}


if __name__ == "__main__":
    main()
