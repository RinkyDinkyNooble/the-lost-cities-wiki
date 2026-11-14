#!/usr/bin/env python3
"""A builder with no body: `script` and `schem place` to build, `look` to see.

    python mod/tools/check-cmd-schem.py

Needs the wiki's test rig, the same way the other server checks do.

Everything is asked over RCON. Every file the mod writes is read back here by code
that shares nothing with the mod: the text by `json`, the pictures by a PNG reader
below, the schematic by an NBT reader below. What it asserts:

  1. **`script` runs a file of commands at the plot's corner**, and `look` then
     writes the plot as text that is, cell for cell, what those commands build.

  2. **`look` draws it.** Five pictures and a sheet, each side seen from outside:
     a block on the north wall near the west end is on the right of the north
     picture, and one on the west wall is where its z puts it.

  3. **`schem save` writes a Sponge schematic** a reader that is not the mod's
     agrees with, and `schem place` of that file on another plot gives a plot that
     reads back as the same text.

  4. **A text building goes in as written**: a stair keeps the shape it was given,
     a chest keeps its loot table, a layer given as a number repeats that layer,
     and a missing character is air. It lands centred, and the plot's settings are
     set to its height: 8 blocks is two levels, the upper one part filled, and
     no top, because a top would be drawn in place of that upper level.

  5. **Every refusal says what to change**: a row one character short, a block the
     game does not have, a building wider than the plot, a name that leaves the
     folder. `missing` places the rest of a file with an unknown block.

  6. **`script` stops at the line that fails and says which**, and `keepgoing`
     runs the rest.

  7. **A paste replaces what stood there and keeps a copy of it.**

  8. **A vanilla structure file and a version 3 Sponge schematic both go in.**

  9. **`look <from> <to>` reads any box**, not only a plot.

 10. **A pasted plot exports.**

 11. **`keep` pastes over what is there, `y=` lifts a paste, `cellars=` says how
     many of its levels are below ground.**

 12. **`schem list` names the files, and `schem save` does not write over one
     unless `replace` says so.**

 13. **A picture draws a block by its outline**: a slab is the lower half of its
     square, a stair's step is darker than its foot, and a whole block is whole.
"""
import gzip
import io
import json
import os
import shutil
import struct
import sys
import zlib

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from rcon import Rcon  # noqa: E402
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
WORKSHOP = "lostcitiesdevtool:workshop"
WORLD = os.path.join(SERVER, "world")
CONFIG = os.path.join(SERVER, "config", "lostcitiesdevtool")
SCHEMATICS = os.path.join(CONFIG, "schematics")
SCRIPTS = os.path.join(CONFIG, "scripts")
PLOTS = os.path.join(WORLD, "lostcitiesdevtool", "plots.json")
BASE = -63
P = ["building/1x1/%d" % i for i in range(8)]

STAIR = ("minecraft:oak_stairs[facing=east,half=bottom,shape=inner_left,"
         "waterlogged=false]")


# ------------------------------------------------------------ readers of our own

def read_png(path):
    """(width, height, rows of (r, g, b)) of an 8 bit RGB or RGBA PNG."""
    raw = open(path, "rb").read()
    assert raw[:8] == b"\x89PNG\r\n\x1a\n", "not a PNG"
    at, data, width, height, channels = 8, b"", 0, 0, 3
    while at < len(raw):
        length, kind = struct.unpack(">I4s", raw[at:at + 8])
        body = raw[at + 8:at + 8 + length]
        if kind == b"IHDR":
            width, height, depth, colour = struct.unpack(">IIBB", body[:10])
            assert depth == 8 and colour in (2, 6), "an unexpected PNG kind"
            channels = 3 if colour == 2 else 4
        elif kind == b"IDAT":
            data += body
        at += 12 + length
    flat = zlib.decompress(data)
    stride = width * channels
    rows, before = [], bytearray(stride)
    for y in range(height):
        start = y * (stride + 1)
        how, line = flat[start], bytearray(flat[start + 1:start + 1 + stride])
        for i in range(stride):
            a = line[i - channels] if i >= channels else 0
            b = before[i]
            c = before[i - channels] if i >= channels else 0
            if how == 1:
                line[i] = (line[i] + a) & 255
            elif how == 2:
                line[i] = (line[i] + b) & 255
            elif how == 3:
                line[i] = (line[i] + (a + b) // 2) & 255
            elif how == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc
                                      else b if pb <= pc else c)) & 255
        rows.append([tuple(line[x * channels:x * channels + 3])
                     for x in range(width)])
        before = line
    return width, height, rows


def read_nbt(path):
    """(root name, root) of a compressed NBT file."""
    data = gzip.open(path, "rb").read()
    at = [0]

    def take(fmt):
        size = struct.calcsize(fmt)
        value = struct.unpack(fmt, data[at[0]:at[0] + size])
        at[0] += size
        return value[0]

    def text():
        size = take(">H")
        value = data[at[0]:at[0] + size].decode("utf8")
        at[0] += size
        return value

    def payload(kind):
        if kind in (1, 2, 3, 4, 5, 6):
            return take({1: ">b", 2: ">h", 3: ">i", 4: ">q", 5: ">f", 6: ">d"}[kind])
        if kind == 7:
            size = take(">i")
            value = data[at[0]:at[0] + size]
            at[0] += size
            return value
        if kind == 8:
            return text()
        if kind == 9:
            inner, size = take(">b"), take(">i")
            return [payload(inner) for _ in range(size)]
        if kind == 10:
            out = {}
            while True:
                inner = take(">b")
                if inner == 0:
                    return out
                name = text()
                out[name] = payload(inner)
        if kind in (11, 12):
            return [take(">i" if kind == 11 else ">q") for _ in range(take(">i"))]
        raise ValueError("NBT tag %d" % kind)

    kind = take(">b")
    name = text()
    return name, payload(kind)


class Nbt:
    """Just enough of an NBT writer for a structure file and a schematic."""

    def __init__(self):
        self.out = bytearray()

    def name(self, kind, name):
        self.out += struct.pack(">bH", kind, len(name)) + name.encode("utf8")

    def write(self, name, value):
        if isinstance(value, dict):
            self.name(10, name)
            self.compound(value)
        elif isinstance(value, Short):
            self.name(2, name)
            self.out += struct.pack(">h", value.n)
        elif isinstance(value, bool):
            raise ValueError("no booleans in NBT")
        elif isinstance(value, int):
            self.name(3, name)
            self.out += struct.pack(">i", value)
        elif isinstance(value, str):
            self.name(8, name)
            self.out += struct.pack(">H", len(value)) + value.encode("utf8")
        elif isinstance(value, bytes):
            self.name(7, name)
            self.out += struct.pack(">i", len(value)) + value
        elif isinstance(value, Ints):
            self.name(11, name)
            self.out += struct.pack(">i", len(value.ns))
            for n in value.ns:
                self.out += struct.pack(">i", n)
        elif isinstance(value, list):
            self.name(9, name)
            if value and isinstance(value[0], dict):
                self.out += struct.pack(">bi", 10, len(value))
                for item in value:
                    self.compound(item)
            else:
                self.out += struct.pack(">bi", 3, len(value))
                for item in value:
                    self.out += struct.pack(">i", item)
        else:
            raise ValueError(repr(value))

    def compound(self, value):
        for key, item in value.items():
            self.write(key, item)
        self.out += b"\x00"


class Short:
    def __init__(self, n):
        self.n = n


class Ints:
    def __init__(self, ns):
        self.ns = ns


def write_nbt(path, root_name, root):
    nbt = Nbt()
    nbt.write(root_name, root)
    with gzip.open(path, "wb") as out:
        out.write(bytes(nbt.out))


def varints(ids):
    out = bytearray()
    for n in ids:
        while n & ~0x7F:
            out.append((n & 0x7F) | 0x80)
            n >>= 7
        out.append(n)
    return bytes(out)


# ------------------------------------------------------------------- the fixtures

HUT = [
    "# a hut, in plot coordinates",
    "fill ~ ~ ~ ~15 ~5 ~15 minecraft:stone_bricks hollow",
    "fill ~1 ~ ~1 ~14 ~ ~14 minecraft:oak_planks",
    "",
    "setblock ~2 ~3 ~ minecraft:gold_block",
    "setblock ~ ~2 ~5 minecraft:emerald_block",
    "setblock ~3 ~5 ~4 minecraft:gold_block",
    "setblock ~7 ~1 ~7 minecraft:chest",
    "setblock ~4 ~3 ~15 minecraft:diamond_block",
    "setblock ~15 ~3 ~6 minecraft:lapis_block",
]


def hut(x, y, z):
    """What the hut's script leaves at one cell of the plot, as a block id."""
    if (x, y, z) in ((2, 3, 0), (3, 5, 4)):
        return "minecraft:gold_block"
    if (x, y, z) == (0, 2, 5):
        return "minecraft:emerald_block"
    if (x, y, z) == (7, 1, 7):
        return "minecraft:chest"
    if (x, y, z) == (4, 3, 15):
        return "minecraft:diamond_block"
    if (x, y, z) == (15, 3, 6):
        return "minecraft:lapis_block"
    edge = x in (0, 15) or z in (0, 15) or y in (0, 5)
    if y == 0 and 1 <= x <= 14 and 1 <= z <= 14:
        return "minecraft:oak_planks"
    return "minecraft:stone_bricks" if edge else "minecraft:air"


TOWER = {
    "format": "lcdev-building",
    "palette": {
        "#": "minecraft:stone_bricks",
        "s": STAIR,
        "g": "minecraft:gold_block",
        "c": {"block": "minecraft:chest[facing=south]",
              "nbt": "{LootTable:\"minecraft:chests/simple_dungeon\"}"},
    },
    "layers": [
        ["#####", "#...#", "#.c.#", "#...#", "#####"],
        ["#####", "#...#", "#...#", "#...#", "##s##"],
        1, 1, 1, 1,
        ["#####", "#####", "##g##", "#####", "#####"],
        [".....", ".....", "..g..", ".....", "....."],
    ],
}
TOWER_BLOCKS = len([c for layer in (
    [TOWER["layers"][0]] + [TOWER["layers"][1]] * 5 + TOWER["layers"][6:])
    for row in layer for c in row if c != "."])


def write_json(name, doc):
    os.makedirs(SCHEMATICS, exist_ok=True)
    io.open(os.path.join(SCHEMATICS, name), "w", encoding="utf-8",
            newline="\n").write(json.dumps(doc, indent=1) + "\n")


def cells(doc):
    """A text building as {(x, y, z): (block, nbt)}, air left out."""
    palette = {}
    for key, value in doc["palette"].items():
        palette[key] = (value, None) if isinstance(value, str) else (
            value["block"], value.get("nbt"))
    out, layers = {}, []
    for y, layer in enumerate(doc["layers"]):
        layers.append(layers[layer] if isinstance(layer, int) else layer)
        for z, row in enumerate(layers[y]):
            for x, c in enumerate(row):
                # A dot the palette does not define is air, as the mod reads it.
                block = palette.get(c, ("minecraft:air", None)) if c == "." \
                    else palette[c]
                if block[0] != "minecraft:air":
                    out[(x, y, z)] = block
    return out


def ask(con, command):
    raw = con.command("lcdev json " + command)
    try:
        return json.loads(raw)
    except ValueError:
        fail("`json %s` did not answer with JSON: %r" % (command, raw[:200]))
        return {"ok": None, "data": {}, "text": [], "failures": [], "facts": [],
                "findings": [], "warnings": []}


def looked(con, plot):
    """`look` at a plot: (reply data, the text it wrote as a document or None)."""
    reply = ask(con, "lcdev at %s lcdev look" % plot)
    path = reply["data"].get("text")
    if reply["ok"] is not True or not path or not os.path.isfile(path):
        fail("`look` at %s wrote no text: %s" % (plot, reply["failures"][:1]))
        return reply["data"], None
    return reply["data"], json.load(io.open(path, encoding="utf-8"))


def why(reply):
    return " ".join("%s %s %s" % (f.get("subject"), f.get("where"), f.get("fix"))
                    for f in reply["failures"])


for folder in (WORLD, SCHEMATICS, SCRIPTS, os.path.join(CONFIG, "views"),
               os.path.join(CONFIG, "backups", "plots"),
               os.path.join(CONFIG, "exports", "schemcheck")):
    if os.path.isdir(folder):
        shutil.rmtree(folder)
dest = rig.install(SERVER, JAR)
os.makedirs(SCRIPTS)
io.open(os.path.join(SCRIPTS, "hut.txt"), "w", encoding="utf-8",
        newline="\n").write("\n".join(HUT) + "\n")
io.open(os.path.join(SCRIPTS, "loop.txt"), "w", encoding="utf-8",
        newline="\n").write("lcdev script loop.txt\n")
io.open(os.path.join(SCRIPTS, "broken.txt"), "w", encoding="utf-8",
        newline="\n").write("setblock ~1 ~1 ~1 minecraft:gold_block\n"
                            "setblock ~2 ~1 ~1 minecraft:no_such_block\n"
                            "setblock ~3 ~1 ~1 minecraft:gold_block\n")
write_json("tower.json", TOWER)
# Three shapes of one stone in a row along the north edge: a slab, a stair that
# climbs away from a viewer standing south of it, and a whole block.
write_json("relief.json", {
    "palette": {"s": "minecraft:stone_brick_slab[type=bottom]",
                "t": "minecraft:stone_brick_stairs[facing=north,half=bottom]",
                "#": "minecraft:stone_bricks"},
    "layers": [["s.t.#"]]})
short = json.loads(json.dumps(TOWER))
short["layers"][1][2] = "#..#"
write_json("short.json", short)
alien = json.loads(json.dumps(TOWER))
alien["palette"]["g"] = "othermod:glowing_brick"
write_json("alien.json", alien)
write_json("wide.json", {"palette": {"#": "minecraft:stone"},
                         "layers": [["#" * 17] * 16]})
write_json("tall.json", {"palette": {"#": "minecraft:stone"},
                         "layers": [["###"] * 3] + [0] * 11})
# What a structure block saves: two blocks of a 3 by 2 by 3 box.
write_nbt(os.path.join(SCHEMATICS, "small.nbt"), "", {
    "size": [3, 2, 3],
    "palette": [{"Name": "minecraft:gold_block"},
                {"Name": "minecraft:oak_log", "Properties": {"axis": "x"}}],
    "blocks": [{"pos": [0, 0, 0], "state": 0}, {"pos": [2, 1, 1], "state": 1}],
    "entities": [],
    "DataVersion": 3465,
})
# Version 3 of the Sponge format: everything under Schematic, blocks under Blocks.
write_nbt(os.path.join(SCHEMATICS, "three.schem"), "", {"Schematic": {
    "Version": 3, "DataVersion": 3465,
    "Width": Short(2), "Height": Short(1), "Length": Short(3),
    "Blocks": {
        "Palette": {"minecraft:air": 0, "minecraft:emerald_block": 1,
                    "minecraft:oak_log[axis=z]": 2},
        "Data": varints([1, 0, 0, 2, 0, 1]),
        "BlockEntities": [],
    },
}})
print("fresh world, jar installed: %s\n" % os.path.basename(JAR))

proc, _ = rig.boot()
print("server up\n")
try:
    with Rcon(port=25575, password="lcwiki") as con:
        con.command("lcdev workshop build")
        by_id = {p["id"]: p for p in
                 json.load(io.open(PLOTS, encoding="utf-8"))["plots"]}

        # ---------------------------------------------------------------- 1
        print("1. script builds at the plot's corner, and look reads it back")
        reply = ask(con, "lcdev at %s lcdev script hut.txt" % P[0])
        print("   script: ok %s, ran %s, failed %s" % (
            reply["ok"], reply["data"].get("ran"), reply["data"].get("failed")))
        if reply["ok"] is not True or reply["data"].get("ran") != 8:
            fail("the hut's eight commands did not all run: %s" % why(reply))
        data, doc = looked(con, P[0])
        want = {(x, y, z): hut(x, y, z) for x in range(16) for y in range(6)
                for z in range(16) if hut(x, y, z) != "minecraft:air"}
        if doc is not None:
            got = cells(doc)
            wrong = [at for at in set(want) | set(got)
                     if got.get(at, ("minecraft:air",))[0].split("[")[0]
                     != want.get(at, "minecraft:air")]
            print("   look: size %s, %d cells, %d expected, %d differ"
                  % (doc["size"], len(got), len(want), len(wrong)))
            if doc["size"] != [16, 6, 16]:
                fail("the hut reads back as %s, not 16 by 6 by 16" % doc["size"])
            if wrong or not got:
                fail("the text `look` wrote is not the hut at %s" % sorted(wrong)[:3])
            chest = got.get((7, 1, 7), (None, None))
            if not chest[1]:
                fail("the chest's block entity is not in the text: %r" % (chest,))
            if data.get("blocks") != len(want) or data.get("height") != 6:
                fail("look counts %s blocks and height %s for a hut of %d and 6"
                     % (data.get("blocks"), data.get("height"), len(want)))
            if data.get("counts", {}).get("minecraft:gold_block") != 2:
                fail("look's counts do not hold the hut's two gold blocks")

        # ---------------------------------------------------------------- 2
        print("2. look draws it, each side from outside")
        images = data.get("images", {})
        missing = [n for n in ("north", "east", "south", "west", "top", "sheet")
                   if not os.path.isfile(images.get(n, ""))]
        if missing:
            fail("look wrote no picture for %s" % missing)
        else:
            w, h, top = read_png(images["top"])
            _, _, north = read_png(images["north"])
            nw, nh = len(north[0]), len(north)
            _, _, west = read_png(images["west"])
            s = w // 16
            print("   top %dx%d, north %dx%d, %d pixels a block" % (w, h, nw, nh, s))
            if (w, h) != (16 * s, 16 * s) or (nw, nh) != (16 * s, 6 * s) or s < 2:
                fail("the pictures are not 16 by 16 and 16 by 6 blocks")
            else:
                def px(rows, col, row):
                    return rows[row * s + s // 2][col * s + s // 2]
                gold, stone = px(top, 3, 4), px(top, 10, 10)
                print("   gold %s, stone %s, north gold %s, its mirror %s"
                      % (gold, stone, px(north, 13, 2), px(north, 2, 2)))
                if gold == stone:
                    fail("gold and stone are one colour in the top picture")
                # x 2 on the north wall: seen from the north, east is on the left.
                if px(north, 13, 2) != gold or px(north, 2, 2) != stone:
                    fail("the north picture does not show the gold block where a "
                         "person standing north of the plot would see it")
                # z 5 on the west wall: seen from the west, north is on the left.
                if px(west, 5, 3) in (stone, gold) or px(west, 10, 3) != stone:
                    fail("the west picture does not show the emerald block at its z")
                # x 4 on the south wall: seen from the south, west is on the left.
                _, _, south = read_png(images["south"])
                if px(south, 4, 2) in (stone, gold) or px(south, 11, 2) != stone:
                    fail("the south picture does not show the diamond block at its x")
                # z 6 on the east wall: seen from the east, south is on the left.
                _, _, east = read_png(images["east"])
                if px(east, 9, 2) in (stone, gold) or px(east, 6, 2) != stone:
                    fail("the east picture does not show the lapis block where a "
                         "person standing east of the plot would see it")
            sw, sh, _ = read_png(images["sheet"])
            if sw < 4 * nw or sh < nh + h:
                fail("the sheet is %dx%d, too small to hold all five views"
                     % (sw, sh))

        # ---------------------------------------------------------------- 3
        print("3. schem save, read by another reader, and placed elsewhere")
        reply = ask(con, "lcdev at %s lcdev schem save hut" % P[0])
        saved = reply["data"].get("file", "")
        if reply["ok"] is not True or not os.path.isfile(saved):
            fail("schem save wrote no file: %s" % why(reply))
        else:
            name, root = read_nbt(saved)
            print("   root %r, version %s, %sx%sx%s, %d palette entries"
                  % (name, root.get("Version"), root.get("Width"),
                     root.get("Height"), root.get("Length"),
                     len(root.get("Palette", {}))))
            if name != "Schematic" or root.get("Version") != 2:
                fail("the saved file is not a version 2 Sponge schematic")
            if (root.get("Width"), root.get("Height"), root.get("Length")) != (16, 6, 16):
                fail("the saved schematic is not 16 by 6 by 16")
            if "minecraft:gold_block" not in root.get("Palette", {}):
                fail("the saved schematic's palette has no gold block")
            if len(root.get("BlockEntities", [])) != 1:
                fail("the saved schematic does not carry the chest")
        reply = ask(con, "lcdev schem info hut.schem")
        print("   info: %s, blocks %s, row %s" % (reply["data"].get("format"),
                                                reply["data"].get("blocks"),
                                                reply["data"].get("row")))
        if reply["data"].get("blocks") != len(want) or reply["data"].get(
                "row") != "building/1x1":
            fail("schem info does not describe the hut: %s" % reply["data"])
        reply = ask(con, "lcdev at %s lcdev schem place hut.schem" % P[1])
        if reply["ok"] is not True or reply["data"].get("placed") != len(want):
            fail("placing the saved hut put down %s blocks, not %d: %s"
                 % (reply["data"].get("placed"), len(want), why(reply)))
        _, copy = looked(con, P[1])
        if doc is not None and copy is not None and (
                copy["layers"] != doc["layers"] or copy["palette"] != doc["palette"]):
            fail("the hut saved and placed again does not read back as the hut")

        # ---------------------------------------------------------------- 4
        print("4. a text building goes in as written")
        reply = ask(con, "lcdev at %s lcdev schem place tower.json" % P[2])
        data = reply["data"]
        print("   place: ok %s, placed %s, offset %s, settings %s"
              % (reply["ok"], data.get("placed"), data.get("offset"),
                 data.get("settings")))
        if reply["ok"] is not True or data.get("placed") != TOWER_BLOCKS:
            fail("the tower put down %s blocks, not %d: %s"
                 % (data.get("placed"), TOWER_BLOCKS, why(reply)))
        if data.get("offset") != [5, 0, 5]:
            fail("a 5 wide tower on a 16 wide plot was not centred at 5")
        if data.get("settings") != {"cellars": 0, "floors": 1}:
            fail("8 blocks of tower did not become two levels and no top")
        data2, doc2 = looked(con, P[2])
        if os.path.isfile(data2.get("images", {}).get("north", "")):
            # Eight blocks tall in a plot of two levels, so the picture is twelve
            # layers high with a level line six blocks up: the top row of pixels
            # of the sixth layer is drawn over and the row under it is not.
            w, h, north = read_png(data2["images"]["north"])
            s = w // 16
            across = 8 * s + s // 2
            print("   level line: %s over %s, picture %d layers high"
                  % (north[6 * s][across], north[6 * s + 2][across], h // s))
            if h != 12 * s or north[6 * s][across] == north[6 * s + 2][across]:
                fail("no line marks the sixth layer, where one level ends")
        if doc2 is not None:
            got = cells(doc2)
            want2 = {(x + 5, y, z + 5): b for (x, y, z), b in cells(TOWER).items()}
            stairs = [b for b in got.values() if b[0] == STAIR]
            chest = got.get((7, 0, 7), ("", ""))
            print("   read back: %d cells, %d stairs as written, chest %r"
                  % (len(got), len(stairs), chest))
            if set(got) != set(want2):
                fail("the tower's cells are not where the file put them")
            if len(stairs) != 5:
                fail("the stairs did not keep the shape the file gave them")
            if "simple_dungeon" not in (chest[1] or ""):
                fail("the chest lost its loot table")
        # Asked of the mod, since the settings file is JSON5 with comments in it.
        held = {}
        for key in ("floors", "tops"):
            facts = ask(con, "lcdev at %s lcdev plot get %s" % (P[2], key))["facts"]
            held[key] = next((f.get("value") for f in facts
                              if f.get("key") == "value"), None)
        print("   plot get: floors %s, tops %s" % (held["floors"], held["tops"]))
        if held["floors"] != "1" or held["tops"] != "unset":
            fail("the plot's settings do not hold the tower's levels")

        # ---------------------------------------------------------------- 5
        print("5. every refusal says what to change")
        reply = ask(con, "lcdev at %s lcdev schem place short.json" % P[5])
        print("   short row: %s" % why(reply)[:110])
        if reply["ok"] is not False or "layer 1 row 2" not in why(reply):
            fail("a row one character short was not refused by layer and row")
        reply = ask(con, "lcdev at %s lcdev schem place alien.json" % P[5])
        print("   unknown block: %s" % why(reply)[:110])
        if reply["ok"] is not False or "othermod:glowing_brick" not in why(reply):
            fail("a block the game does not have was not refused by name")
        height = ask(con, "lcdev at %s lcdev workshop here" % P[5])["data"].get(
            "plot", {}).get("height")
        if height != 0:
            fail("a refused paste left blocks on the plot")
        reply = ask(con, "lcdev at %s lcdev schem place alien.json missing" % P[5])
        print("   with missing: placed %s, unknown %s" % (
            reply["data"].get("placed"), reply["data"].get("unknown")))
        if reply["ok"] is not True or reply["data"].get("placed") != TOWER_BLOCKS - 2:
            fail("`missing` did not place the tower less its two unknown cells")
        reply = ask(con, "lcdev at %s lcdev schem place wide.json" % P[6])
        print("   too wide: %s" % why(reply)[:130])
        if reply["ok"] is not False or "multibuilding/2x1" not in why(reply):
            fail("a 17 wide building was not refused with the row it fits")
        reply = ask(con, 'lcdev schem info "../plots.json"')
        if reply["ok"] is not False or "leaves" not in why(reply):
            fail("a name that leaves the schematics folder was read")

        # ---------------------------------------------------------------- 6
        print("6. script stops at the line that fails")
        reply = ask(con, "lcdev at %s lcdev script broken.txt" % P[6])
        failed = reply["data"].get("failed", [])
        print("   stopped: ran %s, failed %s" % (reply["data"].get("ran"),
                                                 [f.get("line") for f in failed]))
        if reply["ok"] is not False or reply["data"].get("ran") != 2 or [
                f.get("line") for f in failed] != [2]:
            fail("the script did not stop at line 2")
        elif "no_such_block" not in failed[0].get("said", ""):
            fail("the failed line's own message is not in the reply")
        reply = ask(con, "lcdev at %s lcdev script broken.txt keepgoing" % P[6])
        if reply["data"].get("ran") != 3:
            fail("keepgoing ran %s lines of 3" % reply["data"].get("ran"))
        # A script that runs itself. Without a limit the stack runs out and the
        # caller gets an error where the JSON should be.
        reply = ask(con, "lcdev at %s lcdev script loop.txt" % P[6])
        print("   a script that runs itself: ok %s, nested too deep said: %s"
              % (reply["ok"], "nested too deep" in why(reply)))
        if reply["ok"] is not False or "nested too deep" not in why(reply):
            fail("a script that runs itself was not stopped with the reason")

        # ---------------------------------------------------------------- 7
        print("7. a paste replaces what stood there and keeps a copy")
        reply = ask(con, "lcdev at %s lcdev schem place tower.json corner" % P[0])
        data = reply["data"]
        backup = data.get("backup", "")
        print("   cleared %s, backup %s" % (data.get("cleared"),
                                            os.path.basename(backup)))
        if data.get("offset") != [0, 0, 0]:
            fail("`corner` did not put the tower on the plot's corner")
        if data.get("cleared") != len(want):
            fail("the paste cleared %s blocks of a hut of %d"
                 % (data.get("cleared"), len(want)))
        if not os.path.isfile(backup):
            fail("no copy of the hut was kept")
        else:
            _, root = read_nbt(backup)
            if "minecraft:emerald_block" not in root.get("Palette", {}):
                fail("the kept copy is not the hut")
        # Three more straight after, as a script does. A copy is named for the
        # second it was made in, and each has to be a file of its own.
        copies = [backup] + [
            ask(con, "lcdev at %s lcdev schem place tower.json corner" % P[0])[
                "data"].get("backup", "") for _ in range(3)]
        print("   four pastes kept %d copies" % len(set(copies)))
        if len(set(copies)) != 4 or not all(os.path.isfile(c) for c in copies):
            fail("pastes inside one second wrote over each other's copy: %s"
                 % [os.path.basename(c) for c in copies])
        after, _ = looked(con, P[0])
        if after.get("blocks") != TOWER_BLOCKS:
            fail("after the paste the plot holds %s blocks, not the tower's %d"
                 % (after.get("blocks"), TOWER_BLOCKS))

        # ---------------------------------------------------------------- 8
        print("8. a structure file and a version 3 schematic go in")
        reply = ask(con, "lcdev at %s lcdev schem place small.nbt corner" % P[3])
        _, doc3 = looked(con, P[3])
        got = cells(doc3) if doc3 else {}
        print("   structure: %s, %r" % (reply["data"].get("format"), got))
        if got != {(0, 0, 0): ("minecraft:gold_block", None),
                   (2, 1, 1): ("minecraft:oak_log[axis=x]", None)}:
            fail("the structure file's two blocks are not what was placed")
        reply = ask(con, "lcdev at %s lcdev schem place three.schem corner" % P[4])
        _, doc4 = looked(con, P[4])
        got = cells(doc4) if doc4 else {}
        print("   version 3: %s, %r" % (reply["data"].get("format"), got))
        if got != {(0, 0, 0): ("minecraft:emerald_block", None),
                   (1, 0, 1): ("minecraft:oak_log[axis=z]", None),
                   (1, 0, 2): ("minecraft:emerald_block", None)}:
            fail("the version 3 schematic's three blocks are not what was placed")
        if "3" not in str(reply["data"].get("format")):
            fail("the version 3 schematic was not read as version 3")

        # ---------------------------------------------------------------- 9
        print("9. look reads any box")
        one = by_id[P[1]]
        x, z = one["chunkX"] * 16, one["chunkZ"] * 16
        reply = ask(con, "execute in %s run lcdev look %d %d %d %d %d %d boxed"
                    % (WORKSHOP, x, BASE, z, x + 31, BASE + 1, z + 15))
        layers = sum(1 for at in want if at[1] < 2)
        print("   box: size %s, blocks %s, expected %d" % (
            reply["data"].get("size"), reply["data"].get("blocks"), layers))
        if reply["data"].get("size") != [32, 2, 16] or reply["data"].get(
                "blocks") != layers:
            fail("a box over the hut's first two layers and the walkway beside it "
                 "did not read as those layers")
        top = reply["data"].get("images", {}).get("top", "")
        if os.path.isfile(top):
            # Two chunks wide, so one chunk line, over the empty walkway.
            w, _, rows = read_png(top)
            s = w // 32
            print("   chunk line: %s beside %s" % (rows[2][16 * s], rows[2][16 * s + 2]))
            if rows[2][16 * s] == rows[2][16 * s + 2]:
                fail("no line marks the chunk edge in a picture two chunks wide")
        if not reply["data"].get("text", "").replace("\\", "/").endswith(
                "views/boxed/blocks.json"):
            fail("the box was not written under the name it was given")

        # --------------------------------------------------------------- 10
        print("10. a pasted plot exports")
        for cmd in ("lcdev plot set namespace schempack",
                    "lcdev plot set worldStyle main",
                    "lcdev plot set packName Schem test"):
            con.command("lcdev at core " + cmd)
        for cmd in ("lcdev plot set name tower", "lcdev plot set citystyles mycity",
                    "lcdev plot set factor 1.0"):
            con.command("lcdev at %s %s" % (P[2], cmd))
        reply = ask(con, "lcdev at %s lcdev export schemcheck plot -f" % P[2])
        data = reply["data"]
        print("   export: ok %s, parts %s, buildings %s, findings %s"
              % (reply["ok"], data.get("parts"), data.get("buildings"),
                 [f.get("message") for f in reply["findings"]][:2]))
        if reply["ok"] is not True or not data.get("parts") or data.get(
                "buildings") != 1:
            fail("the pasted tower did not export as one building: %s" % why(reply))
        else:
            parts = os.path.join(data["folder"], "data", "schempack", "lostcities",
                                 "parts")
            written = sorted(os.listdir(parts)) if os.path.isdir(parts) else []
            print("   parts written: %s" % written)
            if len(written) < 2:
                fail("the tower's two levels are not two part files")
            # Lost Cities draws one part a level, picked from every entry that
            # matches it. Two matching one level means one of them is never built.
            asset = os.path.join(data["folder"], "data", "schempack", "lostcities",
                                 "buildings", "tower.json")
            built = json.load(io.open(asset, encoding="utf-8")) if os.path.isfile(
                asset) else {}
            highest = built.get("maxfloors", -1)
            matches = [sum(1 for r in built.get("parts", [])
                           if r.get("floor") == level
                           or (r.get("top") is True and level == highest))
                       for level in range(highest + 1)]
            print("   parts matching each level: %s" % matches)
            if matches != [1, 1]:
                fail("the exported tower does not have one part for each of its "
                     "two levels: %s" % matches)

        # --------------------------------------------------------------- 11
        print("11. keep, y= and cellars=")
        reply = ask(con, "lcdev at %s lcdev schem place tall.json" % P[7])
        first = reply["data"].get("settings")
        reply = ask(con, "lcdev at %s lcdev schem place tall.json cellars=1" % P[7])
        print("   12 high: %s, with cellars=1: %s" % (first,
                                                      reply["data"].get("settings")))
        if first != {"cellars": 0, "floors": 1}:
            fail("12 blocks did not become a ground floor and one floor above it")
        if reply["data"].get("settings") != {"cellars": 1, "floors": 0}:
            fail("cellars=1 did not make the lower of two levels a cellar")
        reply = ask(con, "lcdev at %s lcdev schem place three.schem corner keep y=3"
                    % P[3])
        _, doc5 = looked(con, P[3])
        got = cells(doc5) if doc5 else {}
        print("   keep y=3: cleared %s, offset %s, %d cells"
              % (reply["data"].get("cleared"), reply["data"].get("offset"), len(got)))
        if reply["data"].get("cleared") != 0 or reply["data"].get("offset") != [0, 3, 0]:
            fail("keep y=3 cleared the plot or did not lift the paste by 3")
        if got != {(0, 0, 0): ("minecraft:gold_block", None),
                   (2, 1, 1): ("minecraft:oak_log[axis=x]", None),
                   (0, 3, 0): ("minecraft:emerald_block", None),
                   (1, 3, 1): ("minecraft:oak_log[axis=z]", None),
                   (1, 3, 2): ("minecraft:emerald_block", None)}:
            fail("keep y=3 did not leave the first paste and add the second above "
                 "it: %r" % got)

        # --------------------------------------------------------------- 12
        print("12. list, and save does not write over a file unasked")
        reply = ask(con, "lcdev schem list")
        names = [f.get("file") for f in reply["data"].get("files", [])]
        print("   list: %s" % names)
        if not {"hut.schem", "tower.json", "small.nbt", "three.schem"} <= set(names):
            fail("schem list does not name the files in the folder")
        reply = ask(con, "lcdev at %s lcdev schem save hut" % P[2])
        if reply["ok"] is not False or "already" not in why(reply):
            fail("schem save wrote over a file without being asked to")
        reply = ask(con, "lcdev at %s lcdev schem save hut replace" % P[2])
        _, root = read_nbt(saved) if os.path.isfile(saved) else ("", {})
        print("   replaced: ok %s, now %s high" % (reply["ok"], root.get("Height")))
        if reply["ok"] is not True or root.get("Height") != 8:
            fail("schem save replace did not write the tower over the hut's file")

        # --------------------------------------------------------------- 13
        print("13. a picture shows a slab and a stair as their shapes")
        reply = ask(con, "lcdev at %s lcdev schem place relief.json corner" % P[3])
        shown, _ = looked(con, P[3])
        south = shown.get("images", {}).get("south", "")
        if reply["ok"] is not True or not os.path.isfile(south):
            fail("the slab, the stair and the block were not placed and drawn: %s"
                 % why(reply))
        else:
            w, h, rows = read_png(south)
            s = w // 16
            sky = rows[0][w - 1]

            def half(col, upper):
                """A pixel in the upper or lower half of a block on the ground."""
                return rows[h - s + (s // 4 if upper else 3 * s // 4)][
                    col * s + s // 2]
            print("   slab %s over %s, stair %s over %s, block %s over %s, sky %s"
                  % (half(0, True), half(0, False), half(2, True), half(2, False),
                     half(4, True), half(4, False), sky))
            if half(0, True) != sky or half(0, False) == sky:
                fail("a bottom slab is not drawn as the lower half of its square")
            if half(2, True) in (sky, half(2, False)) or half(2, False) != half(
                    4, False):
                fail("a stair seen from its low side does not show its step set "
                     "back from its foot")
            if half(4, True) != half(4, False) or half(4, True) == sky:
                fail("a whole block is not one colour over its whole square")
finally:
    try:
        with Rcon(port=25575, password="lcwiki") as con:
            con.command("stop")
    except Exception:
        proc.kill()
    rig.stopped(proc)
    if os.path.exists(dest):
        os.remove(dest)

print("\n" + "=" * 72)
if failures:
    print("FAILED (%d)" % len(failures))
    for f in failures:
        print("  " + f)
    raise SystemExit(1)
print("a script and three file formats build on a plot, look reads it back as "
      "text and pictures, and a pasted plot exports")
print("all checks passed")
