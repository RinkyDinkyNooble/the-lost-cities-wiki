"""Rotations, skins, connected blocks and selection, generated and read back.

    python mod/tools/check-variants.py

Boots the rig twice over one fixture and one seed: once with the DevTool's
`variants` switch on and once with it off. Every claim is a block that only the
fixture places, counted where the claim says it must stand, and each is asserted
in both directions, so a case cannot pass because nothing ran.

The fixture is a city where every chunk is a building (cityChance 1, buildingChance
1, no highways or railways) of one of ours. Each building carries a 2 by 2 marker at
its middle, which no turn moves, so a chunk is told apart by that. The census
(`lcdev census ... cells`) names each chunk's building from Lost Cities' plan; the
blocks are then checked independently of it.

  1. `rotations: [90]` turns the whole part: a corner block, a stair's facing, a
     block outside Lost Cities' rotatable tag, and a command block's command (its `~`
     offset and its block state). A block tagged `lostcities_devtool:keep_facing`
     keeps its facing. `look` over the chunk names the turn.
  2. `rotations: [0, 90, 180, 270]` lands on all four corners over the square.
  3. Skins: one roll per instance, the building's map and the part's entry of the
     same name agree, a kept character keeps its block.
  4. `connections: keep` places a pane's authored state, which Lost Cities would
     have unjoined.
  5. `connections: settle` joins a pane at the chunk's edge to the next chunk.
  6. A multibuilding turned 90 lays its grid north to south, its parts turned.
  7. A multibuilding turned 180 keeps the authored (0, 0) building's floor count.
  8. City skin rules: by building, by floor, and a biome rule that never matches here.
  9. `selection: norepeat`: no two side-by-side chunks hold the same group.
 10. `multiselection: deck`: no area holds one multibuilding twice.
 11. The overworld is a city too, so the server plans the multibuildings round its
     spawn before it has finished starting. A strip just outside the spawn area,
     generated afterwards from those plans, still lays mbx turned 90 and mby turned
     180, and the census names them by their own ids with their turns.
"""
import atexit
import gzip
import io
import json
import os
import re
import shutil
import struct
import sys
import time

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from rcon import Rcon  # noqa: E402
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
CITY = "lostcities:lostcity"
OVERWORLD = "minecraft:overworld"
WORLD = os.path.join(SERVER, "world")
LC_CONFIG = os.path.join(SERVER, "config", "lostcities")
KEPT_LC = LC_CONFIG + ".kept"
MOD_CONFIG = os.path.join(SERVER, "config", "lostcities_devtool-common.toml")
KEPT_MOD = MOD_CONFIG + ".kept"
NS = "vpack"
PACK = "vpack"

LOW = 40
HIGH = 167
# The square looked at, in chunks. Areas are 4 by 4, so this is nine whole areas.
SQUARE = range(0, 12)
CENTRE = (6, 6)
# Where a count copies to: far from the square, and kept loaded.
DEST = 992

# ------------------------------------------------------------------ the fixture

# Every building's middle marker, which no quarter turn moves. Glazed terracotta,
# because nothing generates it: the first run used ore and moss blocks, and raw iron,
# raw copper, amethyst and moss all come out of the terrain under a city.
IDS = {
    "turn90": "minecraft:orange_glazed_terracotta",
    "turnall": "minecraft:magenta_glazed_terracotta",
    "skinned": "minecraft:light_blue_glazed_terracotta",
    "kept": "minecraft:yellow_glazed_terracotta",
    "settled": "minecraft:lime_glazed_terracotta",
    "plain": "minecraft:pink_glazed_terracotta",
    "ruled": "minecraft:gray_glazed_terracotta",
    "mbxa": "minecraft:cyan_glazed_terracotta",
    "mbxb": "minecraft:purple_glazed_terracotta",
    "mbya": "minecraft:blue_glazed_terracotta",
    "mbyb": "minecraft:brown_glazed_terracotta",
}
CORNER = "minecraft:green_glazed_terracotta"
# A solid block on the west edge of the parts that do not turn, for a settled pane
# on the next chunk's east edge to join.
SOLID = "minecraft:red_glazed_terracotta"
# Tagged lostcities_devtool:keep_facing by the fixture.
KEPT_FACING = "minecraft:black_glazed_terracotta"


def empty_layer():
    return [[" "] * 16 for _ in range(16)]


def layers(marks, height=2):
    """A part `height` layers tall: a white concrete floor, then `marks` on layer 1.

    `marks` maps (x, z) to a palette character. A row runs east (x), rows run
    south (z), which is how Lost Cities reads a slice.
    """
    out = []
    floor = [["F"] * 16 for _ in range(16)]
    out.append(floor)
    for _ in range(1, height):
        out.append(empty_layer())
    for (x, z), ch in marks.items():
        out[1][z][x] = ch
    return [["".join(row) for row in layer] for layer in out]


def middle(ch):
    return {(7, 7): ch, (8, 7): ch, (7, 8): ch, (8, 8): ch}


def part(marks, palette, **extra):
    doc = {
        "xsize": 16,
        "zsize": 16,
        "palette": {"palette": [{"char": "F", "block": "minecraft:white_concrete"},
                                {"char": " ", "block": "minecraft:air"}] + palette},
        "slices": layers(marks),
    }
    doc.update(extra)
    return doc


def building(part_name, floors=1, **extra):
    doc = {
        "filler": "F",
        "minfloors": floors, "maxfloors": floors, "overrideFloors": True,
        "mincellars": 0, "maxcellars": 0,
        "palette": {"palette": [{"char": "F", "block": "minecraft:white_concrete"}]},
        "parts": [{"part": NS + ":" + part_name}],
    }
    doc.update(extra)
    return doc


COMMAND = "setblock ~1 ~ ~ minecraft:birch_stairs[facing=north,half=bottom]"


def write_pack(root):
    base = os.path.join(root, "data", NS, "lostcities")

    def put(folder, name, doc):
        os.makedirs(os.path.join(base, folder), exist_ok=True)
        io.open(os.path.join(base, folder, name + ".json"), "w", encoding="utf-8",
                newline="\n").write(json.dumps(doc, indent=2))

    put("worldstyles", "main", {
        "outsidestyle": "outside",
        "citystyles": [{"factor": 1.0, "citystyle": NS + ":vcity"}],
        "multisettings": {"areasize": 4, "minimum": 2, "maximum": 2,
                          "correctstylefactor": 0.5, "attempts": 60},
    })
    singles = ["turn90", "turnall", "skinned", "kept", "settled", "plain", "ruled"]
    put("citystyles", "vcity", {
        "inherit": "citystyle_common",
        "style": "standard",
        "selectors": {
            "buildings": [{"factor": 1000.0, "value": NS + ":" + b} for b in singles],
            "multibuildings": [{"factor": 1000.0, "value": NS + ":mbx"},
                               {"factor": 1000.0, "value": NS + ":mby"}],
        },
        "selection": "norepeat",
        "multiselection": "deck",
        "skinrules": [
            # Never in the overworld: the biome condition is read and refuses.
            {"match": ["minecraft:white_concrete"], "to": "minecraft:black_concrete",
             "when": {"biomes": {"if_any": ["#minecraft:is_end"]}}},
            {"match": ["minecraft:white_concrete"], "to": [{"block": "minecraft:light_blue_concrete", "factor": 1}],
             "when": {"buildings": [NS + ":ruled"], "minfloor": 1}},
        ],
    })

    # 1. Turned a quarter, always.
    put("parts", "p_turn90", part(
        {**middle("I"), (0, 0): "Q", (3, 0): "T", (2, 2): "C", (5, 0): "H"},
        [{"char": "I", "block": IDS["turn90"]}, {"char": "Q", "block": CORNER + "[facing=north]"},
         {"char": "H", "block": KEPT_FACING + "[facing=north]"},
         {"char": "T", "block": "minecraft:oak_stairs[facing=north,half=bottom]"},
         {"char": "C", "block": "minecraft:command_block[facing=up]", "tag": {"Command": COMMAND}}]))
    put("buildings", "turn90", building("p_turn90", rotations=[90]))
    # 2. Any of four.
    put("parts", "p_turnall", part({**middle("I"), (0, 0): "Q"},
                                   [{"char": "I", "block": IDS["turnall"]}, {"char": "Q", "block": CORNER}]))
    put("buildings", "turnall", building("p_turnall", rotations=[0, 90, 180, 270]))
    # 3. Skins: the building maps wool, the part's entry of the same name maps terracotta.
    put("parts", "p_skinned", part(
        {**middle("I"), (4, 4): "W", (4, 6): "K", (6, 4): "E", (0, 5): "S"},
        [{"char": "I", "block": IDS["skinned"]}, {"char": "W", "block": "minecraft:lime_wool"},
         {"char": "K", "block": "minecraft:lime_wool"}, {"char": "E", "block": "minecraft:lime_concrete_powder"},
         {"char": "S", "block": SOLID}],
        skins=[{"name": "red", "map": {"minecraft:lime_concrete_powder": "minecraft:red_concrete_powder"}}]))
    put("buildings", "skinned", building("p_skinned", skins=[
        {"name": "base", "factor": 1},
        {"name": "red", "factor": 1, "map": {"minecraft:lime_wool": "minecraft:red_wool"}, "keep": ["K"]}]))
    # 4. A pane written joined east and west, with nothing beside it.
    put("parts", "p_kept", part({**middle("I"), (4, 5): "P", (0, 5): "S"},
                                [{"char": "I", "block": IDS["kept"]}, {"char": "S", "block": SOLID},
                                 {"char": "P", "block": "minecraft:glass_pane[east=true,west=true]"}]))
    put("buildings", "kept", building("p_kept", connections="keep"))
    # 5. A pane on the east edge, and a solid block on the west edge for the next one to join.
    edge = {**middle("I"), (15, 5): "P", (0, 5): "S"}
    pal5 = [{"char": "P", "block": "minecraft:glass_pane"}, {"char": "S", "block": SOLID}]
    put("parts", "p_settled", part(edge, [{"char": "I", "block": IDS["settled"]}] + pal5))
    put("buildings", "settled", building("p_settled", connections="settle"))
    put("parts", "p_plain", part(edge, [{"char": "I", "block": IDS["plain"]}] + pal5))
    put("buildings", "plain", building("p_plain"))
    # 8. Ruled by the city style.
    put("parts", "p_ruled", part({**middle("I"), (0, 5): "S"},
                                 [{"char": "I", "block": IDS["ruled"]}, {"char": "S", "block": SOLID}]))
    put("buildings", "ruled", building("p_ruled"))
    # 6. A 2 by 1 multibuilding, a west of b as written, always turned a quarter.
    put("parts", "p_mbxa", part({**middle("I"), (0, 0): "Q"},
                                [{"char": "I", "block": IDS["mbxa"]}, {"char": "Q", "block": CORNER}]))
    put("parts", "p_mbxb", part(middle("I"), [{"char": "I", "block": IDS["mbxb"]}]))
    put("buildings", "mbxa", building("p_mbxa"))
    put("buildings", "mbxb", building("p_mbxb"))
    put("multibuildings", "mbx", {"dimx": 2, "dimz": 1,
                                  "buildings": [[NS + ":mbxa"], [NS + ":mbxb"]], "rotations": [90]})
    # 7. Turned a half: the world's top-left chunk is b, whose own floor count is 3.
    put("parts", "p_mbya", part(middle("I"), [{"char": "I", "block": IDS["mbya"]}]))
    put("parts", "p_mbyb", part(middle("I"), [{"char": "I", "block": IDS["mbyb"]}]))
    put("buildings", "mbya", building("p_mbya", floors=1))
    put("buildings", "mbyb", building("p_mbyb", floors=3))
    put("multibuildings", "mby", {"dimx": 2, "dimz": 1,
                                  "buildings": [[NS + ":mbya"], [NS + ":mbyb"]], "rotations": [180]})
    tags = os.path.join(root, "data", "lostcities_devtool", "tags", "blocks")
    os.makedirs(tags, exist_ok=True)
    io.open(os.path.join(tags, "keep_facing.json"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"values": [KEPT_FACING]}))
    io.open(os.path.join(root, "pack.mcmeta"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"pack": {"pack_format": 15, "description": "variants fixture"}}, indent=2))


PROFILE = {
    "cities": {"cityChance": 1.0},
    "lostcity": {
        "buildingChance": 1.0,
        "highwayDistanceMask": 0,
        "railwaysEnabled": False,
        "ruinChance": 0.0,
        "generateLoot": False,
        "worldStyle": NS + ":main",
    },
    "explosions": {"explosionChance": 0.0, "miniExplosionChance": 0.0},
}


def install():
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)
    write_pack(os.path.join(WORLD, "datapacks", PACK))
    profiles = os.path.join(LC_CONFIG, "profiles")
    os.makedirs(profiles, exist_ok=True)
    io.open(os.path.join(profiles, PACK + ".json"), "w", encoding="utf-8",
            newline="\n").write(json.dumps(PROFILE, indent=2))
    io.open(os.path.join(LC_CONFIG, "common.toml"), "w", encoding="utf-8", newline="\n").write(
        '[profiles]\n\tdimensionsWithProfiles = ["%s=%s", "%s=%s"]\n' % (CITY, PACK, OVERWORLD, PACK))


def write_config(variants):
    io.open(MOD_CONFIG, "w", encoding="utf-8", newline="\n").write(
        "[variants]\n\tvariants = %s\n" % ("true" if variants else "false"))


# ------------------------------------------------------------------ reading

def count(con, block, x1, z1, x2=None, z2=None, dim=CITY):
    """How many of `block` (a block predicate) stand in a column or box, LOW to HIGH."""
    x2 = x1 if x2 is None else x2
    z2 = z1 if z2 is None else z2
    reply = con.command("execute in %s run clone %d %d %d %d %d %d %d %d %d filtered %s"
                        % (dim, x1, LOW, z1, x2, HIGH, z2, DEST, LOW, DEST, block))
    m = re.search(r"([0-9]+) block", reply)
    return int(m.group(1)) if m else 0


def first_y(con, block, x, z):
    """The lowest y of `block` in a column, by halving, or None."""
    lo, hi = LOW, HIGH
    if count(con, block, x, z) == 0:
        return None
    while lo < hi:
        mid = (lo + hi) // 2
        r = con.command("execute in %s run clone %d %d %d %d %d %d %d %d %d filtered %s"
                        % (CITY, x, lo, z, x, mid, z, DEST, lo, DEST, block))
        m = re.search(r"([0-9]+) block", r)
        if m and int(m.group(1)) > 0:
            hi = mid
        else:
            lo = mid + 1
    return lo


def census(con):
    raw = con.command("execute in %s positioned %d 80 %d run lcdev json lcdev census 6 cells"
                      % (CITY, CENTRE[0] * 16 + 8, CENTRE[1] * 16 + 8))
    try:
        return json.loads(raw)
    except ValueError:
        raw = con.command("lcdev json execute in %s positioned %d 80 %d run lcdev census 6 cells"
                          % (CITY, CENTRE[0] * 16 + 8, CENTRE[1] * 16 + 8))
        return json.loads(raw)


def which(con, cx, cz, dim=CITY):
    """The fixture building whose middle marker stands in a chunk, or None."""
    for name, block in IDS.items():
        if count(con, block, cx * 16 + 7, cz * 16 + 7, cx * 16 + 8, cz * 16 + 8, dim) > 0:
            return name
    return None


def spawn_chunk():
    """The overworld spawn's chunk, from level.dat."""
    raw = gzip.open(os.path.join(WORLD, "level.dat")).read()
    out = []
    for name in (b"SpawnX", b"SpawnZ"):
        i = raw.find(b"\x03" + struct.pack(">H", len(name)) + name)
        if i < 0:
            return None
        out.append(struct.unpack(">i", raw[i + 3 + len(name):i + 7 + len(name)])[0] >> 4)
    return tuple(out)


def overworld(con):
    """Case 11: multibuildings the server planned before it started, generated after."""
    con.command("save-all flush")
    spawn = spawn_chunk()
    if spawn is None:
        return {"spawn": None}
    sx, sz = spawn
    # The server lays the 23 by 23 chunks round spawn before ServerStartingEvent, and Lost
    # Cities plans further out than that for their neighbours. The strip starts one past.
    xs, zs = range(sx + 12, sx + 20), range(sz - 8, sz + 8)
    # First, while the plans made during start-up are still in Lost Cities' caches.
    raw = con.command("execute in %s run lcdev json lcdev census 12 centre=%d,%d cells" % (OVERWORLD, sx + 8, sz))
    try:
        plan = json.loads(raw)
    except ValueError:
        plan = {"raw": raw[:300]}
    con.command("execute in %s run forceload add %d %d %d %d" % (OVERWORLD, DEST, DEST, DEST + 31, DEST + 31))
    con.command("execute in %s run forceload add %d %d %d %d"
                % (OVERWORLD, xs[0] * 16, zs[0] * 16, xs[-1] * 16 + 15, zs[-1] * 16 + 15))
    deadline = time.time() + 300
    while time.time() < deadline:
        if count(con, "minecraft:white_concrete", xs[-1] * 16 + 8, zs[-1] * 16 + 8, dim=OVERWORLD) > 0 and \
                count(con, "minecraft:white_concrete", xs[0] * 16 + 8, zs[0] * 16 + 8, dim=OVERWORLD) > 0:
            break
        time.sleep(5)
    grid, corners, mby = {}, {}, []
    for cx in xs:
        for cz in zs:
            name = which(con, cx, cz, OVERWORLD)
            grid[(cx, cz)] = name
            bx, bz = cx * 16, cz * 16
            if name == "mbxa":
                corners[(cx, cz)] = [count(con, CORNER, bx + x, bz + z, dim=OVERWORLD) for x, z in
                                     ((0, 0), (15, 0), (15, 15), (0, 15))]
            if name == "mbyb":
                mby.append(count(con, IDS[name], bx + 7, bz + 7, dim=OVERWORLD))
    return {"spawn": spawn, "plan": plan, "grid": grid, "corners": corners, "mby": mby}


def generate(variants):
    """Boot over a fresh world, wait for the square, and read every chunk's building."""
    install()
    write_config(variants)
    proc, log = rig.boot()
    try:
        with Rcon(port=25575, password="lcwiki") as con:
            n = SQUARE[-1] * 16 + 15
            con.command("execute in %s run forceload add 0 0 %d %d" % (CITY, n, n))
            # One chunk past the square on every side, so the edge chunks' neighbours exist.
            con.command("execute in %s run forceload add -16 -16 %d %d" % (CITY, n + 16, n + 16))
            con.command("execute in %s run forceload add %d %d %d %d" % (CITY, DEST, DEST, DEST + 31, DEST + 31))
            deadline = time.time() + 300
            while time.time() < deadline:
                if count(con, "minecraft:white_concrete", n - 8, n - 8) > 0 and \
                        count(con, "minecraft:white_concrete", 8, 8) > 0:
                    break
                time.sleep(5)
            time.sleep(10)   # the settle queue runs on server ticks after the chunks are full
            plan = census(con)
            grid = {}
            for cx in SQUARE:
                for cz in SQUARE:
                    grid[(cx, cz)] = which(con, cx, cz)
            result = {"plan": plan, "grid": grid, "con": None}
            result["blocks"] = read_blocks(con, grid)
            turned = sorted(k for k, v in grid.items() if v == "turn90")
            result["look"] = None
            if turned:
                cx, cz = turned[0]
                raw = con.command("execute in %s run lcdev json lcdev look %d 60 %d %d 100 %d vlook"
                                  % (CITY, cx * 16, cz * 16, cx * 16 + 15, cz * 16 + 15))
                try:
                    plans = json.loads(raw).get("data", {}).get("chunkPlans", [])
                    result["look"] = [p for p in plans if (p["x"], p["z"]) == (cx, cz)]
                except ValueError:
                    result["look"] = raw[:200]
            result["overworld"] = overworld(con)
            return result
    finally:
        try:
            with Rcon(port=25575, password="lcwiki") as con:
                con.command("stop")
        except Exception:
            pass
        rig.stopped(proc)


def read_blocks(con, grid):
    """Everything the cases ask of the blocks, read while the server is up."""
    out = {"corners": {}, "turn90": [], "skinned": [], "kept": [], "edge": [], "mby": [], "ruled": []}
    for (cx, cz), name in grid.items():
        bx, bz = cx * 16, cz * 16
        if name in ("turn90", "turnall", "mbxa"):
            out["corners"][(cx, cz)] = [count(con, CORNER, bx + x, bz + z) for x, z in
                                        ((0, 0), (15, 0), (15, 15), (0, 15))]
        if name == "turn90":
            stair_east = count(con, "minecraft:oak_stairs[facing=east]", bx + 15, bz + 3)
            # Glazed terracotta is not in Lost Cities' rotatable tag, so only a whole turn faces it east.
            glazed_east = count(con, CORNER + "[facing=east]", bx + 15, bz)
            kept_north = count(con, KEPT_FACING + "[facing=north]", bx + 15, bz + 5)
            stair_north = count(con, "minecraft:oak_stairs[facing=north]", bx, bz, bx + 15, bz + 15)
            y = first_y(con, "minecraft:command_block", bx + 13, bz + 2)
            command = None
            if y is not None:
                r = con.command("execute in %s run data get block %d %d %d Command" % (CITY, bx + 13, y, bz + 2))
                m = re.search(r'"(.*)"', r)
                command = m.group(1) if m else r
            out["turn90"].append({"chunk": (cx, cz), "stairEast": stair_east, "stairNorth": stair_north,
                                  "glazedEast": glazed_east, "keptNorth": kept_north,
                                  "command": command})
        if name == "skinned":
            out["skinned"].append({"chunk": (cx, cz),
                                   "redWool": count(con, "minecraft:red_wool", bx, bz, bx + 15, bz + 15),
                                   "whiteWool": count(con, "minecraft:lime_wool", bx, bz, bx + 15, bz + 15),
                                   "redTerracotta": count(con, "minecraft:red_concrete_powder", bx, bz, bx + 15, bz + 15),
                                   "whiteTerracotta": count(con, "minecraft:lime_concrete_powder", bx, bz, bx + 15, bz + 15)})
        if name == "kept":
            out["kept"].append({"chunk": (cx, cz), "joined": count(
                con, "minecraft:glass_pane[east=true,west=true]", bx + 4, bz + 5),
                "panes": count(con, "minecraft:glass_pane", bx + 4, bz + 5)})
        if name in ("settled", "plain"):
            y = first_y(con, "minecraft:glass_pane", bx + 15, bz + 5)
            if y is not None:
                def at(block):
                    r = con.command("execute in %s if block %d %d %d %s" % (CITY, bx + 16, y, bz + 5, block))
                    return "passed" in r.lower()
                beside = "solid" if at(SOLID) else "air" if at("minecraft:air") else "other"
                r = con.command("execute in %s if block %d %d %d minecraft:glass_pane[east=true]"
                                % (CITY, bx + 15, y, bz + 5))
                out["edge"].append({"chunk": (cx, cz), "kind": name, "beside": beside,
                                    "joined": "passed" in r.lower()})
        if name in ("mbya", "mbyb"):
            out["mby"].append({"chunk": (cx, cz), "kind": name,
                               "markers": count(con, IDS[name], bx + 7, bz + 7),
                               "floor": count(con, "minecraft:white_concrete", bx + 3, bz + 3)})
        if name == "ruled":
            out["ruled"].append({"chunk": (cx, cz),
                                 "white": count(con, "minecraft:white_concrete", bx + 3, bz + 3),
                                 "blue": count(con, "minecraft:light_blue_concrete", bx + 3, bz + 3),
                                 "black": count(con, "minecraft:black_concrete", bx, bz, bx + 15, bz + 15)})
    return out


# ------------------------------------------------------------------ the rig's own

for live, kept in ((LC_CONFIG, KEPT_LC), (MOD_CONFIG, KEPT_MOD)):
    if os.path.exists(kept):
        shutil.rmtree(kept) if os.path.isdir(kept) else os.remove(kept)
    if os.path.isdir(live):
        shutil.copytree(live, kept)
    elif os.path.isfile(live):
        shutil.copy(live, kept)


def restore():
    for live, kept in ((LC_CONFIG, KEPT_LC), (MOD_CONFIG, KEPT_MOD)):
        if os.path.isdir(live):
            shutil.rmtree(live)
        elif os.path.isfile(live):
            os.remove(live)
        if os.path.isdir(kept):
            shutil.copytree(kept, live)
            shutil.rmtree(kept)
        elif os.path.isfile(kept):
            shutil.copy(kept, live)
            os.remove(kept)
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)


atexit.register(restore)
rig.install(SERVER, JAR)
print("jar: %s" % os.path.basename(JAR))


def neighbours_same(grid):
    pairs = same = 0
    mb = {"mbxa", "mbxb", "mbya", "mbyb"}
    for (cx, cz), name in grid.items():
        if name is None or name in mb:
            continue
        for n in ((cx + 1, cz), (cx, cz + 1)):
            other = grid.get(n)
            if other is None or other in mb:
                continue
            pairs += 1
            same += other == name
    return pairs, same


def cases(r, on):
    grid = r["grid"]
    b = r["blocks"]
    seen = {}
    for name in grid.values():
        seen[name] = seen.get(name, 0) + 1
    print("   buildings seen: %s" % {k: v for k, v in seen.items()})
    tag = "on" if on else "off"

    # 1. turned a quarter
    t90 = [v for k, v in b["corners"].items() if grid[k] == "turn90"]
    at_turned = sum(1 for c in t90 if c[1] > 0 and c[0] == 0)
    at_authored = sum(1 for c in t90 if c[0] > 0)
    print("   1 turn90: %d chunks, corner at x15 in %d, at x0 in %d" % (len(t90), at_turned, at_authored))
    if not t90:
        fail("1 (%s) no turn90 chunk in the square" % tag)
    elif on and at_turned != len(t90):
        fail("1 (on) a turn90 chunk with its corner not turned: %d of %d" % (at_turned, len(t90)))
    elif not on and at_authored != len(t90):
        fail("1 (off) a turn90 chunk turned with the variants off: %d of %d at x0" % (at_authored, len(t90)))
    for t in b["turn90"]:
        want_cmd = "setblock ~ ~ ~1 minecraft:birch_stairs[facing=east,half=bottom]" if on else COMMAND
        if on and (t["stairEast"] == 0 or t["stairNorth"] > 0):
            fail("1 (on) turn90 %s: stair not turned east (east %d, north %d)"
                 % (t["chunk"], t["stairEast"], t["stairNorth"]))
        if on and t["keptNorth"] == 0:
            fail("1 (on) turn90 %s: a block tagged keep_facing was turned" % (t["chunk"],))
        if on and t["glazedEast"] == 0:
            fail("1 (on) turn90 %s: a block outside Lost Cities' rotatable tag kept its facing" % (t["chunk"],))
        if on and t["command"] != want_cmd:
            fail("1 (on) turn90 %s: command %r, wanted %r" % (t["chunk"], t["command"], want_cmd))
    if b["turn90"]:
        print("   1 command read back: %r" % b["turn90"][0]["command"])
    print("   1 look over a turn90 chunk: %s" % (r["look"],))
    want_turn = 90 if on else 0
    if not isinstance(r["look"], list) or len(r["look"]) != 1 or r["look"][0].get("rotation") != want_turn \
            or r["look"][0].get("id") != NS + ":turn90":
        fail("1 (%s) look did not name the chunk's building turned %d: %s" % (tag, want_turn, r["look"]))

    # 2. any of four: the corner where the census's turn puts it, every chunk
    cells = {(c["x"], c["z"]): c for c in r["plan"].get("data", {}).get("cells", [])}
    ta = [(k, v) for k, v in b["corners"].items() if grid[k] == "turnall"]
    corners = [sum(1 for _, c in ta if c[i] > 0) for i in range(4)]
    wrong = [k for k, c in ta if k in cells and c[cells[k]["rotation"] // 90] == 0]
    turns = sorted({cells[k]["rotation"] for k, _ in ta if k in cells})
    print("   2 turnall: %d chunks, corners NW/NE/SE/SW %s, census turns %s, corner not where the turn puts it %d"
          % (len(ta), corners, turns, len(wrong)))
    if on and (len(turns) < 3 or wrong):
        fail("2 (on) turnall: turns %s, %d chunks with the corner elsewhere" % (turns, len(wrong)))
    if not on and (corners[0] != len(ta) or turns not in ([0], [])):
        fail("2 (off) turnall turned with the variants off: %s, census %s" % (corners, turns))
    # The census's per-chunk turn agrees with the blocks for every turned building.
    for k, c in b["corners"].items():
        if k in cells and c[cells[k]["rotation"] // 90] == 0:
            fail("2 (%s) %s at %s: the census says %d, the corner is elsewhere %s"
                 % (tag, grid[k], k, cells[k]["rotation"], c))

    # 3. skins
    sk = b["skinned"]
    red = sum(1 for s in sk if s["redWool"] > 0)
    agree = all((s["redWool"] > 0) == (s["redTerracotta"] > 0) for s in sk)
    kept_white = all(s["whiteWool"] > 0 for s in sk)
    print("   3 skinned: %d chunks, %d red; wool and terracotta agree %s; kept char white %s"
          % (len(sk), red, agree, kept_white))
    if on:
        if len(sk) < 4 or red == 0 or red == len(sk):
            fail("3 (on) skins did not split over %d chunks: %d red" % (len(sk), red))
        if not agree:
            fail("3 (on) a part's skin of the instance's name disagreed with the building's")
        if not kept_white:
            fail("3 (on) a kept character was mapped")
    elif red:
        fail("3 (off) a skin applied with the variants off")

    # 4. keep
    kp = b["kept"]
    joined = sum(1 for k in kp if k["joined"] > 0)
    print("   4 kept: %d chunks, authored pane state in %d" % (len(kp), joined))
    if not kp:
        fail("4 (%s) no kept chunk" % tag)
    elif on and joined != len(kp):
        fail("4 (on) a kept pane lost its written state: %d of %d" % (joined, len(kp)))
    elif not on and joined:
        fail("4 (off) the written state survived with the variants off, so Lost Cities is not "
             "reshaping it and the case proves nothing")

    # 5. settle: an east-edge pane joins exactly when the next chunk has a solid block there
    def right(e):
        return e["joined"] == (e["beside"] == "solid")
    judged = [e for e in b["edge"] if e["beside"] in ("solid", "air")]
    st = [e for e in judged if e["kind"] == "settled"]
    pl = [e for e in judged if e["kind"] == "plain"]
    s_right = sum(1 for e in st if right(e))
    p_right = sum(1 for e in pl if right(e))
    s_solid = sum(1 for e in st if e["beside"] == "solid")
    print("   5 east-edge panes: settled %d of %d right (%d beside a solid block), plain %d of %d right"
          % (s_right, len(st), s_solid, p_right, len(pl)))
    if on:
        if not st or s_solid == 0 or s_solid == len(st):
            fail("5 (on) the settled panes do not cover both a solid and an empty neighbour: %d of %d solid"
                 % (s_solid, len(st)))
        elif s_right != len(st):
            fail("5 (on) a settled pane disagrees with its neighbour: %d of %d right" % (s_right, len(st)))
    elif len(st) + len(pl) and s_right + p_right == len(st) + len(pl):
        fail("5 (off) every edge pane was right without settling, so the case proves nothing")

    # 6. multibuilding turned 90
    xa = [k for k, v in grid.items() if v == "mbxa"]
    south = sum(1 for (cx, cz) in xa if grid.get((cx, cz + 1)) == "mbxb")
    east = sum(1 for (cx, cz) in xa if grid.get((cx + 1, cz)) == "mbxb")
    turned = sum(1 for k in xa if b["corners"].get(k, [0, 0])[1] > 0)
    print("   6 mbx: %d instances, b south of a %d, b east of a %d, a's corner turned %d" % (len(xa), south, east, turned))
    if not xa:
        fail("6 (%s) no mbx in the square" % tag)
    elif on and (south != len(xa) or turned != len(xa)):
        fail("6 (on) mbx not laid turned: south %d, corner %d of %d" % (south, turned, len(xa)))
    elif not on and east != len(xa):
        fail("6 (off) mbx not laid as written: east %d of %d" % (east, len(xa)))

    # 7. anchor
    yb = [m for m in b["mby"] if m["kind"] == "mbyb"]
    heights = sorted(set(m["markers"] for m in yb))
    for m in yb:
        if m["markers"] != 2:
            print("     mbyb %s: %d markers, %d floor blocks" % (m["chunk"], m["markers"], m["floor"]))
    print("   7 mby: %d b chunks, marker layers per chunk %s (2 is one floor and the roof)" % (len(yb), heights))
    if not yb:
        fail("7 (%s) no mby in the square" % tag)
    elif heights != [2]:
        fail("7 (%s) mby took a floor count other than its authored (0, 0) building's: %s" % (tag, heights))

    # 8. rules
    ru = b["ruled"]
    both = sum(1 for x in ru if x["white"] > 0 and x["blue"] > 0)
    black = sum(x["black"] for x in ru)
    print("   8 ruled: %d chunks, ground white and upper blue in %d, black %d" % (len(ru), both, black))
    if on and (not ru or both != len(ru)):
        fail("8 (on) the floor rule did not split the building by floor: %d of %d" % (both, len(ru)))
    if not on and any(x["blue"] for x in ru):
        fail("8 (off) a city skin rule applied with the variants off")
    if black:
        fail("8 (%s) the biome rule applied outside its biome" % tag)

    # 9. norepeat
    pairs, same = neighbours_same(grid)
    print("   9 side-by-side pairs of one-chunk buildings: %d, same %d" % (pairs, same))
    plan = r["plan"]
    print("     census: %d building chunks, %s of %s pairs same, %d groups"
          % (plan.get("data", {}).get("buildingChunks", -1), plan.get("data", {}).get("samePairs"),
             plan.get("data", {}).get("pairs"), len(plan.get("data", {}).get("groups", []))))
    if on and same:
        fail("9 (on) %d same-group pairs under norepeat" % same)
    if not on and same == 0:
        fail("9 (off) no same-group pairs without norepeat, so the case cannot tell")

    # 10. deck
    dup = 0
    areas = 0
    for ax in range(0, 3):
        for az in range(0, 3):
            names = [grid.get((ax * 4 + i, az * 4 + j)) for i in range(4) for j in range(4)]
            xs, ys = names.count("mbxa"), names.count("mbya")
            if xs + ys:
                areas += 1
            dup += xs > 1 or ys > 1
    print("   10 areas with a multibuilding %d, holding one twice %d" % (areas, dup))
    if on and dup:
        fail("10 (on) %d areas drew one multibuilding twice under deck" % dup)

    # 11. planned while the server started, generated after
    ow = r["overworld"]
    if ow.get("spawn") is None:
        fail("11 (%s) no overworld spawn read from level.dat" % tag)
        return same, dup
    data = ow["plan"].get("data", {})
    want = {NS + ":mbx": 90, NS + ":mby": 180} if on else {NS + ":mbx": 0, NS + ":mby": 0}
    multi = [c for c in data.get("cells", []) if c.get("multi")]
    misnamed = [c for c in multi if c["id"] not in want]
    misturned = [c for c in multi if c["id"] in want and c["rotation"] != want[c["id"]]]
    turned_groups = [g["group"] for g in data.get("groups", []) if ".r" in g["group"]]
    print("   11 overworld spawn chunk %s: census %d multibuilding chunks, named by a turned id %d, "
          "turned wrong %d, groups of a turned id %s"
          % (ow["spawn"], len(multi), len(misnamed), len(misturned), turned_groups))
    if not multi:
        fail("11 (%s) no multibuilding in the overworld census: %s" % (tag, str(ow["plan"])[:200]))
    if misnamed or misturned or turned_groups:
        fail("11 (%s) the census lost a multibuilding's turn: %d named %s, %d turned wrong, e.g. %s"
             % (tag, len(misnamed), sorted({c["id"] for c in misnamed}), len(misturned),
                (misnamed + misturned)[:2]))
    xa = ow["corners"]
    at = 1 if on else 0
    right = sum(1 for c in xa.values() if c[at] > 0)
    print("   11 strip: %d mbx a chunks, corner where the turn puts it %d; %d mby b chunks, marker layers %s"
          % (len(xa), right, len(ow["mby"]), sorted(set(ow["mby"]))))
    if not xa or not ow["mby"]:
        fail("11 (%s) the strip holds no mbx or no mby, so it tests nothing" % tag)
    elif right != len(xa):
        fail("11 (%s) mbx generated after start laid with the wrong turn: %d of %d" % (tag, right, len(xa)))
    if ow["mby"] and sorted(set(ow["mby"])) != [2]:
        fail("11 (%s) mby generated after start took another floor count: %s" % (tag, sorted(set(ow["mby"]))))
    return same, dup


print("\nboot 1: variants on")
on = generate(True)
same_on, dup_on = cases(on, True)
print("\nboot 2: variants off, same fixture and seed")
off = generate(False)
same_off, dup_off = cases(off, False)
print("\n   10 (off) areas holding one twice: %d (deck's control, not asserted)" % dup_off)

if failures:
    print("\n%d FAILED" % len(failures))
    sys.exit(1)
print("\nall cases pass")
