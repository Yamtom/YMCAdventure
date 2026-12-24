#!/usr/bin/env python3
"""
Генератор 32 автентичних Minecraft 26.3 (DataVersion: 5023) .nbt шаблонів споруд
для події The First Settlement (8 споруд × 4 стадії: 00_ruin, 01_prep, 02_building, 03_complete).
Палітри базуються на аналізі датапаків Classic Villages 2.0 та Abandoned Villages.
"""

from __future__ import annotations

import gzip
import os
import struct
from pathlib import Path

DATA_VERSION = 5023
OUT_DIR = Path(__file__).resolve().parent.parent / "src" / "main" / "resources" / "events" / "first_settlement" / "structures"

# ---- Minimal Binary NBT Encoder ----
TAG_END = 0
TAG_INT = 3
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10


def _str_bytes(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def enc_int(name: str, val: int) -> bytes:
    return bytes([TAG_INT]) + _str_bytes(name) + struct.pack(">i", val)


def enc_string(name: str, val: str) -> bytes:
    return bytes([TAG_STRING]) + _str_bytes(name) + _str_bytes(val)


def enc_list_int(name: str, vals: list[int]) -> bytes:
    out = bytes([TAG_LIST]) + _str_bytes(name) + bytes([TAG_INT]) + struct.pack(">i", len(vals))
    for v in vals:
        out += struct.pack(">i", v)
    return out


def enc_compound(name: str, body: bytes) -> bytes:
    return bytes([TAG_COMPOUND]) + _str_bytes(name) + body + bytes([TAG_END])


def enc_list_compound(name: str, items: list[bytes]) -> bytes:
    out = bytes([TAG_LIST]) + _str_bytes(name) + bytes([TAG_COMPOUND]) + struct.pack(">i", len(items))
    for it in items:
        out += it + bytes([TAG_END])
    return out


class StructureBuilder:
    def __init__(self, sx: int, sy: int, sz: int):
        self.sx, self.sy, self.sz = sx, sy, sz
        # Заповнюємо простір air за замовчуванням лише всередині необхідного bbox при збереженні
        self.grid: dict[tuple[int, int, int], tuple[str, dict[str, str]]] = {}
        self.fill(0, 0, 0, sx - 1, sy - 1, sz - 1, "minecraft:air")

    def set(self, x: int, y: int, z: int, block: str, props: dict[str, str] | None = None) -> None:
        if 0 <= x < self.sx and 0 <= y < self.sy and 0 <= z < self.sz:
            self.grid[(x, y, z)] = (block, dict(props) if props else {})

    def fill(self, x1: int, y1: int, z1: int, x2: int, y2: int, z2: int, block: str, props: dict[str, str] | None = None) -> None:
        for x in range(min(x1, x2), max(x1, x2) + 1):
            for y in range(min(y1, y2), max(y1, y2) + 1):
                for z in range(min(z1, z2), max(z1, z2) + 1):
                    self.set(x, y, z, block, props)

    def box_hollow(self, x1: int, y1: int, z1: int, x2: int, y2: int, z2: int, block: str) -> None:
        for x in range(x1, x2 + 1):
            for y in range(y1, y2 + 1):
                for z in range(z1, z2 + 1):
                    if x in (x1, x2) or z in (z1, z2):
                        self.set(x, y, z, block)

    def corners(self, x1: int, y1: int, z1: int, x2: int, y2: int, z2: int, block: str) -> None:
        for x in (x1, x2):
            for z in (z1, z2):
                for y in range(y1, y2 + 1):
                    self.set(x, y, z, block)

    def gable_roof(self, x1: int, z1: int, x2: int, z2: int, base_y: int, stair: str, plank: str, slab: str) -> None:
        span = z2 - z1 + 1
        mid = span // 2
        for layer in range(mid + 1):
            y = base_y + layer
            za = z1 + layer
            zb = z2 - layer
            if za > zb:
                break
            if za == zb:
                for x in range(x1, x2 + 1):
                    self.set(x, y, za, slab, {"type": "bottom"})
            else:
                for x in range(x1, x2 + 1):
                    self.set(x, y, za, stair, {"facing": "south", "half": "bottom"})
                    self.set(x, y, zb, stair, {"facing": "north", "half": "bottom"})
                if layer > 0:
                    for z in range(za + 1, zb):
                        self.set(x1 + 1, y - 1, z, plank)
                        self.set(x2 - 1, y - 1, z, plank)

    def save(self, path: Path) -> None:
        palette_list: list[tuple[str, tuple[tuple[str, str], ...]]] = []
        pal_index: dict[tuple[str, tuple[tuple[str, str], ...]], int] = {}
        blocks_nbt: list[bytes] = []

        for (x, y, z), (blk, props) in sorted(self.grid.items()):
            key = (blk, tuple(sorted(props.items())))
            if key not in pal_index:
                pal_index[key] = len(palette_list)
                palette_list.append(key)
            state_idx = pal_index[key]
            blocks_nbt.append(
                enc_list_int("pos", [x, y, z]) + enc_int("state", state_idx)
            )

        pal_nbt: list[bytes] = []
        for blk, props_t in palette_list:
            entry = enc_string("Name", blk)
            if props_t:
                pbody = b"".join(enc_string(k, v) for k, v in props_t)
                entry += enc_compound("Properties", pbody)
            pal_nbt.append(entry)

        root_body = (
            enc_int("DataVersion", DATA_VERSION)
            + enc_list_int("size", [self.sx, self.sy, self.sz])
            + enc_list_compound("palette", pal_nbt)
            + enc_list_compound("blocks", blocks_nbt)
            + enc_list_compound("entities", [])
        )
        raw = enc_compound("", root_body)
        path.parent.mkdir(parents=True, exist_ok=True)
        with gzip.open(path, "wb") as gz:
            gz.write(raw)


def add_prep_site(b: StructureBuilder, x1: int, z1: int, x2: int, z2: int) -> None:
    b.fill(x1, 0, z1, x2, 0, z2, "minecraft:coarse_dirt")
    for x in range(x1, x2 + 1):
        if x % 2 == 0:
            b.set(x, 1, z1, "minecraft:oak_fence")
            b.set(x, 1, z2, "minecraft:oak_fence")
    for z in range(z1, z2 + 1):
        if z % 2 == 0:
            b.set(x1, 1, z, "minecraft:oak_fence")
            b.set(x2, 1, z, "minecraft:oak_fence")
    # Купа матеріалів
    b.set(x1 + 1, 1, z1 + 1, "minecraft:barrel", {"facing": "up"})
    b.set(x1 + 2, 1, z1 + 1, "minecraft:oak_planks")
    b.set(x2 - 1, 1, z1 + 1, "minecraft:cobblestone")
    b.set(x1 + 1, 1, z2 - 1, "minecraft:spruce_log")
    b.set(x2 - 1, 1, z2 - 1, "minecraft:crafting_table")
    b.set(x1, 2, z1, "minecraft:torch")
    b.set(x2, 2, z2, "minecraft:torch")


def build_watchtower(stage: int) -> StructureBuilder:
    b = StructureBuilder(7, 11, 7)
    if stage == 0:
        b.fill(1, 0, 1, 5, 0, 5, "minecraft:mossy_cobblestone")
        b.box_hollow(1, 1, 1, 5, 3, 5, "minecraft:cobblestone")
        b.set(3, 1, 5, "minecraft:air"); b.set(3, 2, 5, "minecraft:air")
        b.set(1, 3, 2, "minecraft:air"); b.set(2, 3, 1, "minecraft:air"); b.set(5, 3, 4, "minecraft:air")
        b.set(1, 2, 1, "minecraft:cracked_stone_bricks")
        b.set(5, 2, 5, "minecraft:mossy_cobblestone")
        b.set(2, 2, 2, "minecraft:cobweb"); b.set(4, 1, 3, "minecraft:cobweb")
        b.set(3, 1, 2, "minecraft:barrel", {"facing": "up"})
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 6, 6)
        b.fill(1, 0, 1, 5, 0, 5, "minecraft:cobblestone")
        b.fill(1, 1, 1, 1, 3, 1, "minecraft:scaffolding")
        b.fill(5, 1, 5, 5, 3, 5, "minecraft:scaffolding")
        b.set(3, 1, 3, "minecraft:barrel", {"facing": "up"})  # схованка фрагмента щоденника
        return b
    if stage == 2:
        b.fill(1, 0, 1, 5, 0, 5, "minecraft:stone_bricks")
        b.box_hollow(1, 1, 1, 5, 5, 5, "minecraft:cobblestone")
        b.corners(1, 1, 1, 5, 6, 5, "minecraft:spruce_log")
        b.fill(2, 4, 2, 4, 4, 4, "minecraft:spruce_planks")
        b.set(3, 1, 5, "minecraft:air"); b.set(3, 2, 5, "minecraft:air")
        b.fill(5, 1, 0, 5, 5, 0, "minecraft:scaffolding")
        b.set(3, 1, 2, "minecraft:barrel", {"facing": "up"})  # схованка фрагмента щоденника
        return b
    # stage 3 complete
    b.fill(1, 0, 1, 5, 0, 5, "minecraft:stone_bricks")
    b.box_hollow(1, 1, 1, 5, 7, 5, "minecraft:stone_bricks")
    b.corners(1, 1, 1, 5, 8, 5, "minecraft:spruce_log")
    b.fill(2, 4, 2, 4, 4, 4, "minecraft:spruce_planks")
    b.fill(1, 7, 1, 5, 7, 5, "minecraft:spruce_planks")
    b.set(3, 1, 5, "minecraft:spruce_door", {"facing": "south", "half": "lower", "hinge": "left", "open": "false"})
    b.set(3, 2, 5, "minecraft:spruce_door", {"facing": "south", "half": "upper", "hinge": "left", "open": "false"})
    b.set(3, 5, 1, "minecraft:glass_pane")
    b.set(3, 5, 5, "minecraft:glass_pane")
    b.set(1, 5, 3, "minecraft:glass_pane")
    b.set(5, 5, 3, "minecraft:glass_pane")
    for y in range(1, 8):
        b.set(2, y, 2, "minecraft:ladder", {"facing": "south"})
    b.set(2, 4, 2, "minecraft:ladder", {"facing": "south"})
    b.set(2, 7, 2, "minecraft:air")
    for i in range(1, 6, 2):
        b.set(i, 8, 1, "minecraft:cobblestone_wall")
        b.set(i, 8, 5, "minecraft:cobblestone_wall")
        b.set(1, 8, i, "minecraft:cobblestone_wall")
        b.set(5, 8, i, "minecraft:cobblestone_wall")
    b.set(1, 9, 1, "minecraft:lantern", {"hanging": "false"})
    b.set(5, 9, 5, "minecraft:lantern", {"hanging": "false"})
    b.set(3, 9, 3, "minecraft:campfire", {"lit": "true"})
    b.set(4, 1, 2, "minecraft:barrel", {"facing": "up"})
    return b


def build_cottage(stage: int, bed_color: str) -> StructureBuilder:
    b = StructureBuilder(9, 8, 7)
    if stage == 0:
        b.fill(1, 0, 1, 7, 0, 5, "minecraft:mossy_cobblestone")
        b.box_hollow(1, 1, 1, 7, 2, 5, "minecraft:cobblestone")
        b.corners(1, 1, 1, 7, 3, 5, "minecraft:oak_log")
        b.set(4, 1, 5, "minecraft:air"); b.set(4, 2, 5, "minecraft:air")
        b.set(6, 2, 1, "minecraft:air"); b.set(2, 2, 5, "minecraft:air")
        b.set(2, 2, 2, "minecraft:cobweb"); b.set(6, 1, 4, "minecraft:cobweb")
        b.set(3, 1, 2, "minecraft:cracked_stone_bricks")
        b.set(5, 1, 2, "minecraft:chest", {"facing": "south"})
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 8, 6)
        b.fill(1, 0, 1, 7, 0, 5, "minecraft:cobblestone")
        return b
    if stage == 2:
        b.fill(1, 0, 1, 7, 0, 5, "minecraft:cobblestone")
        b.box_hollow(1, 1, 1, 7, 3, 5, "minecraft:oak_planks")
        b.corners(1, 1, 1, 7, 4, 5, "minecraft:oak_log")
        b.set(4, 1, 5, "minecraft:air"); b.set(4, 2, 5, "minecraft:air")
        b.set(1, 4, 1, "minecraft:scaffolding"); b.set(7, 4, 5, "minecraft:scaffolding")
        return b
    # stage 3 complete
    b.fill(1, 0, 1, 7, 0, 5, "minecraft:cobblestone")
    b.fill(2, 0, 2, 6, 0, 4, "minecraft:spruce_planks")
    b.box_hollow(1, 1, 1, 7, 3, 5, "minecraft:oak_planks")
    b.corners(1, 1, 1, 7, 3, 5, "minecraft:oak_log")
    b.gable_roof(0, 0, 8, 6, 4, "minecraft:spruce_stairs", "minecraft:oak_planks", "minecraft:spruce_slab")
    b.set(4, 1, 5, "minecraft:oak_door", {"facing": "south", "half": "lower", "hinge": "left", "open": "false"})
    b.set(4, 2, 5, "minecraft:oak_door", {"facing": "south", "half": "upper", "hinge": "left", "open": "false"})
    b.set(2, 2, 5, "minecraft:glass_pane")
    b.set(6, 2, 5, "minecraft:glass_pane")
    b.set(2, 2, 1, "minecraft:glass_pane")
    b.set(6, 2, 1, "minecraft:glass_pane")
    b.set(2, 1, 2, f"minecraft:{bed_color}_bed", {"facing": "west", "part": "head"})
    b.set(3, 1, 2, f"minecraft:{bed_color}_bed", {"facing": "west", "part": "foot"})
    b.set(6, 1, 2, "minecraft:crafting_table")
    b.set(6, 1, 3, "minecraft:chest", {"facing": "west"})
    b.set(4, 3, 3, "minecraft:lantern", {"hanging": "true"})
    b.set(3, 2, 6, "minecraft:lantern", {"hanging": "false"})
    return b


def build_warehouse(stage: int) -> StructureBuilder:
    b = StructureBuilder(11, 8, 9)
    if stage == 0:
        b.fill(1, 0, 1, 9, 0, 7, "minecraft:mossy_cobblestone")
        b.box_hollow(1, 1, 1, 9, 2, 7, "minecraft:cobblestone")
        b.set(5, 1, 7, "minecraft:air"); b.set(5, 2, 7, "minecraft:air")
        b.set(2, 2, 1, "minecraft:air"); b.set(7, 2, 1, "minecraft:air")
        b.set(3, 1, 3, "minecraft:barrel", {"facing": "up"})
        b.set(8, 1, 2, "minecraft:cobweb"); b.set(2, 2, 6, "minecraft:cobweb")
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 10, 8)
        b.fill(1, 0, 1, 9, 0, 7, "minecraft:cobblestone")
        return b
    if stage == 2:
        b.fill(1, 0, 1, 9, 0, 7, "minecraft:stone_bricks")
        b.box_hollow(1, 1, 1, 9, 3, 7, "minecraft:spruce_planks")
        b.corners(1, 1, 1, 9, 4, 7, "minecraft:spruce_log")
        b.set(5, 1, 7, "minecraft:air"); b.set(5, 2, 7, "minecraft:air")
        b.set(9, 1, 8, "minecraft:scaffolding"); b.set(9, 2, 8, "minecraft:scaffolding")
        b.set(3, 1, 3, "minecraft:barrel", {"facing": "up"})  # схованка фрагмента щоденника
        return b
    b.fill(1, 0, 1, 9, 0, 7, "minecraft:stone_bricks")
    b.fill(2, 0, 2, 8, 0, 6, "minecraft:oak_planks")
    b.box_hollow(1, 1, 1, 9, 3, 7, "minecraft:spruce_planks")
    b.corners(1, 1, 1, 9, 4, 7, "minecraft:spruce_log")
    b.gable_roof(0, 0, 10, 8, 4, "minecraft:cobblestone_stairs", "minecraft:spruce_planks", "minecraft:cobblestone_slab")
    b.set(5, 1, 7, "minecraft:spruce_door", {"facing": "south", "half": "lower", "hinge": "left", "open": "false"})
    b.set(5, 2, 7, "minecraft:spruce_door", {"facing": "south", "half": "upper", "hinge": "left", "open": "false"})
    for x in (2, 3, 7, 8):
        b.set(x, 1, 2, "minecraft:barrel", {"facing": "up"})
        b.set(x, 2, 2, "minecraft:barrel", {"facing": "up"})
    b.set(2, 1, 5, "minecraft:chest", {"facing": "east"})
    b.set(2, 1, 6, "minecraft:chest", {"facing": "east"})
    b.set(8, 1, 5, "minecraft:cartography_table")
    b.set(5, 3, 4, "minecraft:lantern", {"hanging": "true"})
    b.set(4, 2, 8, "minecraft:lantern", {"hanging": "false"})
    b.set(6, 2, 8, "minecraft:lantern", {"hanging": "false"})
    return b


def build_well_plaza(stage: int) -> StructureBuilder:
    b = StructureBuilder(9, 7, 9)
    if stage == 0:
        b.fill(0, 0, 0, 8, 0, 8, "minecraft:coarse_dirt")
        b.fill(2, 0, 2, 6, 0, 6, "minecraft:mossy_cobblestone")
        b.box_hollow(3, 1, 3, 5, 1, 5, "minecraft:mossy_cobblestone")
        b.set(4, 0, 4, "minecraft:dirt")
        b.set(4, 1, 4, "minecraft:cobweb")
        b.set(2, 1, 6, "minecraft:chest", {"facing": "north"})  # скриня зі щоденником форпосту
        b.set(6, 1, 2, "minecraft:campfire", {"lit": "false"})
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 8, 8)
        b.box_hollow(3, 1, 3, 5, 1, 5, "minecraft:cobblestone")
        return b
    if stage == 2:
        b.fill(0, 0, 0, 8, 0, 8, "minecraft:gravel")
        b.fill(2, 0, 2, 6, 0, 6, "minecraft:cobblestone")
        b.box_hollow(3, 1, 3, 5, 1, 5, "minecraft:stone_bricks")
        b.set(4, 0, 4, "minecraft:water")
        b.set(3, 2, 3, "minecraft:oak_fence"); b.set(5, 2, 3, "minecraft:oak_fence")
        b.set(3, 2, 5, "minecraft:oak_fence"); b.set(5, 2, 5, "minecraft:oak_fence")
        b.set(4, 1, 6, "minecraft:lodestone")
        b.set(2, 1, 6, "minecraft:barrel", {"facing": "up"})  # схованка фрагмента щоденника
        return b
    b.fill(0, 0, 0, 8, 0, 8, "minecraft:dirt_path")
    b.fill(1, 0, 1, 7, 0, 7, "minecraft:stone_bricks")
    b.fill(2, 0, 2, 6, 0, 6, "minecraft:cobblestone")
    b.box_hollow(3, 1, 3, 5, 1, 5, "minecraft:stone_bricks")
    b.set(4, 0, 4, "minecraft:water")
    for x, z in ((3, 3), (5, 3), (3, 5), (5, 5)):
        b.set(x, 2, z, "minecraft:spruce_fence")
        b.set(x, 3, z, "minecraft:spruce_fence")
    b.fill(2, 4, 2, 6, 4, 6, "minecraft:spruce_slab", {"type": "bottom"})
    b.set(4, 4, 4, "minecraft:spruce_planks")
    b.set(4, 3, 4, "minecraft:lantern", {"hanging": "true"})
    b.set(4, 1, 6, "minecraft:lodestone")  # для Pioneer's Compass!
    b.set(4, 1, 2, "minecraft:campfire", {"lit": "true"})
    b.set(1, 1, 4, "minecraft:bell")
    b.set(2, 1, 6, "minecraft:barrel", {"facing": "up"})  # схованка фрагмента щоденника
    return b


def build_blacksmith(stage: int) -> StructureBuilder:
    b = StructureBuilder(11, 8, 9)
    if stage == 0:
        b.fill(1, 0, 1, 9, 0, 7, "minecraft:mossy_cobblestone")
        b.box_hollow(1, 1, 1, 6, 2, 6, "minecraft:cobblestone")
        b.set(3, 1, 3, "minecraft:cobweb")
        b.set(7, 1, 2, "minecraft:cracked_stone_bricks")
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 10, 8)
        b.fill(1, 0, 1, 9, 0, 7, "minecraft:cobblestone")
        return b
    if stage == 2:
        b.fill(1, 0, 1, 9, 0, 7, "minecraft:stone_bricks")
        b.box_hollow(1, 1, 1, 6, 3, 6, "minecraft:stone_bricks")
        b.fill(1, 4, 1, 2, 6, 2, "minecraft:cobblestone")
        b.corners(6, 1, 1, 9, 3, 6, "minecraft:oak_log")
        return b
    b.fill(1, 0, 1, 9, 0, 7, "minecraft:stone_bricks")
    b.box_hollow(1, 1, 1, 6, 3, 6, "minecraft:stone_bricks")
    b.fill(1, 1, 1, 2, 7, 2, "minecraft:cobblestone")
    b.set(2, 1, 2, "minecraft:blast_furnace", {"facing": "south", "lit": "true"})
    b.set(2, 2, 2, "minecraft:iron_bars")
    b.set(4, 1, 2, "minecraft:smithing_table")
    b.set(5, 1, 2, "minecraft:grindstone", {"facing": "south"})
    b.set(8, 1, 3, "minecraft:anvil", {"facing": "north"})
    b.set(8, 1, 5, "minecraft:lava")
    b.set(7, 1, 5, "minecraft:iron_bars")
    b.set(8, 1, 6, "minecraft:cobblestone")
    b.set(9, 1, 5, "minecraft:cobblestone")
    b.set(8, 1, 4, "minecraft:cobblestone")
    b.fill(6, 3, 1, 9, 3, 6, "minecraft:spruce_slab", {"type": "bottom"})
    b.set(9, 1, 1, "minecraft:oak_fence"); b.set(9, 2, 1, "minecraft:oak_fence")
    b.set(9, 1, 6, "minecraft:oak_fence"); b.set(9, 2, 6, "minecraft:oak_fence")
    b.gable_roof(0, 0, 7, 7, 4, "minecraft:cobblestone_stairs", "minecraft:spruce_planks", "minecraft:cobblestone_slab")
    b.set(4, 1, 6, "minecraft:oak_door", {"facing": "south", "half": "lower", "hinge": "left", "open": "false"})
    b.set(4, 2, 6, "minecraft:oak_door", {"facing": "south", "half": "upper", "hinge": "left", "open": "false"})
    b.set(7, 2, 3, "minecraft:lantern", {"hanging": "true"})
    b.set(3, 3, 4, "minecraft:lantern", {"hanging": "true"})
    b.set(1, 1, 4, "minecraft:chest", {"facing": "east"})
    return b


def build_farm_granary(stage: int) -> StructureBuilder:
    b = StructureBuilder(11, 7, 11)
    if stage == 0:
        b.fill(1, 0, 1, 9, 0, 9, "minecraft:coarse_dirt")
        b.set(3, 1, 3, "minecraft:hay_block")
        b.set(6, 1, 6, "minecraft:composter")
        b.set(4, 1, 4, "minecraft:cobweb")
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 10, 10)
        b.fill(1, 0, 1, 9, 0, 4, "minecraft:dirt")
        return b
    if stage == 2:
        b.fill(1, 0, 1, 9, 0, 9, "minecraft:dirt")
        b.fill(2, 0, 2, 8, 0, 8, "minecraft:farmland", {"moisture": "7"})
        b.set(5, 0, 5, "minecraft:water")
        b.box_hollow(1, 1, 1, 9, 1, 9, "minecraft:oak_fence")
        b.set(5, 1, 9, "minecraft:oak_fence_gate", {"facing": "south", "open": "false"})
        return b
    b.fill(1, 0, 1, 9, 0, 9, "minecraft:dirt")
    b.fill(2, 0, 2, 8, 0, 8, "minecraft:farmland", {"moisture": "7"})
    b.fill(2, 1, 2, 8, 1, 8, "minecraft:wheat", {"age": "7"})
    b.fill(2, 1, 6, 4, 1, 8, "minecraft:carrots", {"age": "7"})
    b.set(5, 0, 5, "minecraft:water"); b.set(5, 1, 5, "minecraft:oak_slab", {"type": "bottom"})
    b.box_hollow(1, 1, 1, 9, 1, 9, "minecraft:oak_fence")
    b.set(5, 1, 9, "minecraft:oak_fence_gate", {"facing": "south", "open": "false"})
    b.set(1, 2, 1, "minecraft:lantern", {"hanging": "false"})
    b.set(9, 2, 1, "minecraft:lantern", {"hanging": "false"})
    b.set(1, 2, 9, "minecraft:lantern", {"hanging": "false"})
    b.set(9, 2, 9, "minecraft:lantern", {"hanging": "false"})
    b.set(5, 1, 2, "minecraft:composter")
    b.set(2, 1, 1, "minecraft:hay_block")
    b.set(3, 1, 1, "minecraft:hay_block")
    b.set(8, 1, 8, "minecraft:barrel", {"facing": "up"})
    return b


def build_town_hall(stage: int) -> StructureBuilder:
    b = StructureBuilder(13, 10, 11)
    if stage == 0:
        b.fill(1, 0, 1, 11, 0, 9, "minecraft:mossy_cobblestone")
        b.box_hollow(1, 1, 1, 11, 2, 9, "minecraft:cobblestone")
        b.set(6, 1, 9, "minecraft:air"); b.set(6, 2, 9, "minecraft:air")
        b.set(3, 1, 3, "minecraft:cobweb"); b.set(9, 1, 6, "minecraft:cobweb")
        return b
    if stage == 1:
        add_prep_site(b, 0, 0, 12, 10)
        b.fill(1, 0, 1, 11, 0, 9, "minecraft:stone_bricks")
        return b
    if stage == 2:
        b.fill(1, 0, 1, 11, 0, 9, "minecraft:stone_bricks")
        b.box_hollow(1, 1, 1, 11, 4, 9, "minecraft:oak_planks")
        b.corners(1, 1, 1, 11, 5, 9, "minecraft:spruce_log")
        b.set(6, 1, 9, "minecraft:air"); b.set(6, 2, 9, "minecraft:air")
        b.set(12, 1, 9, "minecraft:scaffolding"); b.set(12, 2, 9, "minecraft:scaffolding")
        return b
    b.fill(1, 0, 1, 11, 0, 9, "minecraft:stone_bricks")
    b.fill(2, 0, 2, 10, 0, 8, "minecraft:spruce_planks")
    b.box_hollow(1, 1, 1, 11, 4, 9, "minecraft:oak_planks")
    b.corners(1, 1, 1, 11, 5, 9, "minecraft:spruce_log")
    b.gable_roof(0, 0, 12, 10, 5, "minecraft:spruce_stairs", "minecraft:oak_planks", "minecraft:spruce_slab")
    b.set(6, 1, 9, "minecraft:spruce_door", {"facing": "south", "half": "lower", "hinge": "left", "open": "false"})
    b.set(6, 2, 9, "minecraft:spruce_door", {"facing": "south", "half": "upper", "hinge": "left", "open": "false"})
    for x in (3, 4, 8, 9):
        b.set(x, 2, 9, "minecraft:glass_pane")
        b.set(x, 2, 1, "minecraft:glass_pane")
    b.set(6, 1, 3, "minecraft:lectern", {"facing": "south"})
    b.set(4, 1, 3, "minecraft:bookshelf"); b.set(8, 1, 3, "minecraft:bookshelf")
    b.set(3, 1, 3, "minecraft:bookshelf"); b.set(9, 1, 3, "minecraft:bookshelf")
    b.set(2, 1, 7, "minecraft:white_banner")
    b.set(10, 1, 7, "minecraft:white_banner")
    b.set(6, 4, 5, "minecraft:lantern", {"hanging": "true"})
    b.set(5, 2, 10, "minecraft:lantern", {"hanging": "false"})
    b.set(7, 2, 10, "minecraft:lantern", {"hanging": "false"})
    return b


BUILDERS = {
    "watchtower": build_watchtower,
    "house_north": lambda st: build_cottage(st, "red"),
    "house_south": lambda st: build_cottage(st, "green"),
    "warehouse": build_warehouse,
    "well_plaza": build_well_plaza,
    "blacksmith": build_blacksmith,
    "farm_granary": build_farm_granary,
    "town_hall": build_town_hall,
}

STAGES = ["00_ruin", "01_prep", "02_building", "03_complete"]


def main() -> None:
    count = 0
    for name, fn in BUILDERS.items():
        for idx, st_name in enumerate(STAGES):
            out = OUT_DIR / name / f"{st_name}.nbt"
            fn(idx).save(out)
            count += 1
    print(f"Generated {count} NBT structures in {OUT_DIR}")


if __name__ == "__main__":
    main()
