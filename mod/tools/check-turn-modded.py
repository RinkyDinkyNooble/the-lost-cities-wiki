"""A modded block whose own rotate() does nothing, laid in a turned building.

    python mod/tools/check-turn-modded.py

FastPaintings' painting names a `facing` and never implements turning, so the game's
`BlockState.rotate` gives it back as written. The DevTool turns such a block by its
property names. Without that, a two-wide painting kept facing west in a building
turned 270 has its second block standing behind its first, and Lost Cities'
neighbour correction takes the first for a painting off its wall: the block is air.

Needs FastPaintings and Moonlight in testrig/downloads (any 1.20 Forge builds):
copied into the rig's mods for this boot and taken out again after.

One boot, variants on, over a city where every chunk is one of four buildings, each
always turned 0, 90, 180 or 270. Each holds one painting two blocks wide, written
facing west at (5, 4) and (5, 5) against a wall at x 6, and a marker at its middle,
which no turn moves. Asked of every chunk: both painting blocks stand where the
turn puts them, facing the turned way, each with its own `x_offset`. The unturned
building is the control: a fault there is the fixture, not the turn.
"""
import atexit
import glob
import io
import json
import os
import re
import shutil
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
WORLD = os.path.join(SERVER, "world")
MODS = os.path.join(SERVER, "mods")
LC_CONFIG = os.path.join(SERVER, "config", "lostcities")
KEPT_LC = LC_CONFIG + ".kept"
MOD_CONFIG = os.path.join(SERVER, "config", "lostcities_devtool-common.toml")
KEPT_MOD = MOD_CONFIG + ".kept"
NS = "tpack"
LOW, HIGH = 40, 167
SQUARE = range(0, 8)
DEST = 992
PAINTING = "fastpaintings:painting"
TURNS = {"r0": 0, "r90": 1, "r180": 2, "r270": 3}
MARKS = {"r0": "minecraft:orange_glazed_terracotta", "r90": "minecraft:magenta_glazed_terracotta",
         "r180": "minecraft:light_blue_glazed_terracotta", "r270": "minecraft:yellow_glazed_terracotta"}
SIDES = ["north", "east", "south", "west"]
# As written: x_offset 0 at (5, 4), x_offset 1 south of it, the wall behind them at x 6.
WRITTEN = {(5, 4): 0, (5, 5): 1}


def extra_jars():
    found = []
    for pattern in ("fastpaintings-*.jar", "moonlight-*.jar"):
        hits = sorted(glob.glob(os.path.join("testrig", "downloads", pattern)))
        if not hits:
            raise SystemExit("needs %s in testrig/downloads (a 1.20.1 Forge build)" % pattern)
        found.append(hits[-1])
    return found


def turn_cell(q, x, z):
    for _ in range(q):
        x, z = 15 - z, x
    return x, z


def write_pack(root):
    base = os.path.join(root, "data", NS, "lostcities")

    def put(folder, name, doc):
        os.makedirs(os.path.join(base, folder), exist_ok=True)
        io.open(os.path.join(base, folder, name + ".json"), "w", encoding="utf-8",
                newline="\n").write(json.dumps(doc, indent=2))

    put("worldstyles", "main", {
        "outsidestyle": "outside",
        "citystyles": [{"factor": 1.0, "citystyle": NS + ":tcity"}],
        "multisettings": {"areasize": 4, "minimum": 0, "maximum": 0, "attempts": 1},
    })
    put("citystyles", "tcity", {
        "inherit": "citystyle_common",
        "style": "standard",
        "selectors": {"buildings": [{"factor": 1.0, "value": NS + ":" + b} for b in TURNS]},
    })
    floor = ["F" * 16] * 16
    marks = [[" "] * 16 for _ in range(16)]
    for x, z in ((7, 7), (8, 7), (7, 8), (8, 8)):
        marks[z][x] = "I"
    for z in range(2, 8):
        marks[z][6] = "W"
    marks[4][5] = "0"
    marks[5][5] = "1"
    layer = ["".join(row) for row in marks]
    for name, q in TURNS.items():
        put("parts", "p_" + name, {
            "xsize": 16, "zsize": 16,
            "palette": {"palette": [
                {"char": "F", "block": "minecraft:white_concrete"},
                {"char": " ", "block": "minecraft:air"},
                {"char": "I", "block": MARKS[name]},
                {"char": "W", "block": "minecraft:stone_bricks"},
                {"char": "0", "block": PAINTING + "[facing=west,waterlogged=false,x_offset=0,y_offset=0]",
                 "tag": {"variant": "minecraft:sea"}},
                {"char": "1", "block": PAINTING + "[facing=west,waterlogged=false,x_offset=1,y_offset=0]"},
            ]},
            "slices": [floor, layer],
        })
        put("buildings", name, {
            "filler": "F", "minfloors": 1, "maxfloors": 1, "overrideFloors": True,
            "mincellars": 0, "maxcellars": 0,
            "palette": {"palette": [{"char": "F", "block": "minecraft:white_concrete"}]},
            "parts": [{"part": NS + ":p_" + name}],
            "rotations": [q * 90],
        })
    io.open(os.path.join(root, "pack.mcmeta"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"pack": {"pack_format": 15, "description": "turned modded block fixture"}}, indent=2))


PROFILE = {
    "cities": {"cityChance": 1.0},
    "lostcity": {"buildingChance": 1.0, "highwayDistanceMask": 0, "railwaysEnabled": False,
                 "ruinChance": 0.0, "generateLoot": False, "worldStyle": NS + ":main"},
    "explosions": {"explosionChance": 0.0, "miniExplosionChance": 0.0},
}


def count(con, block, x1, z1, x2=None, z2=None):
    x2 = x1 if x2 is None else x2
    z2 = z1 if z2 is None else z2
    reply = con.command("execute in %s run clone %d %d %d %d %d %d %d %d %d filtered %s"
                        % (CITY, x1, LOW, z1, x2, HIGH, z2, DEST, LOW, DEST, block))
    m = re.search(r"([0-9]+) block", reply)
    return int(m.group(1)) if m else 0


# ------------------------------------------------------------------ the rig's own

for live, kept in ((LC_CONFIG, KEPT_LC), (MOD_CONFIG, KEPT_MOD)):
    if os.path.exists(kept):
        shutil.rmtree(kept) if os.path.isdir(kept) else os.remove(kept)
    if os.path.isdir(live):
        shutil.copytree(live, kept)
    elif os.path.isfile(live):
        shutil.copy(live, kept)
EXTRA = [os.path.join(MODS, os.path.basename(j)) for j in extra_jars()]


def restore():
    # The two mods' jars, and the config files they write on their first boot.
    for path in EXTRA + [os.path.join(SERVER, "config", n) for n in ("fastpaintings-common.toml",
                                                                    "moonlight-common.toml")]:
        if os.path.isfile(path):
            os.remove(path)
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
for j in extra_jars():
    shutil.copy(j, MODS)
print("jar: %s, with %s" % (os.path.basename(JAR), ", ".join(os.path.basename(e) for e in EXTRA)))

if os.path.isdir(WORLD):
    shutil.rmtree(WORLD)
write_pack(os.path.join(WORLD, "datapacks", NS))
os.makedirs(os.path.join(LC_CONFIG, "profiles"), exist_ok=True)
io.open(os.path.join(LC_CONFIG, "profiles", NS + ".json"), "w", encoding="utf-8", newline="\n").write(
    json.dumps(PROFILE, indent=2))
io.open(os.path.join(LC_CONFIG, "common.toml"), "w", encoding="utf-8", newline="\n").write(
    '[profiles]\n\tdimensionsWithProfiles = ["%s=%s"]\n' % (CITY, NS))
io.open(MOD_CONFIG, "w", encoding="utf-8", newline="\n").write("[variants]\n\tvariants = true\n")

proc, log = rig.boot()
seen = {}
try:
    with Rcon(port=25575, password="lcwiki") as con:
        n = SQUARE[-1] * 16 + 15
        con.command("execute in %s run forceload add -16 -16 %d %d" % (CITY, n + 16, n + 16))
        con.command("execute in %s run forceload add %d %d %d %d" % (CITY, DEST, DEST, DEST + 31, DEST + 31))
        deadline = time.time() + 300
        while time.time() < deadline:
            if count(con, "minecraft:white_concrete", n - 8, n - 8) > 0 and \
                    count(con, "minecraft:white_concrete", 8, 8) > 0:
                break
            time.sleep(5)
        time.sleep(5)
        for cx in SQUARE:
            for cz in SQUARE:
                bx, bz = cx * 16, cz * 16
                name = next((k for k, b in MARKS.items() if count(con, b, bx + 7, bz + 7) > 0), None)
                if name is None:
                    continue
                q = TURNS[name]
                facing = SIDES[(SIDES.index("west") + q) % 4]
                cell = {"paintings": count(con, PAINTING, bx, bz, bx + 15, bz + 15), "right": 0, "air": 0,
                        "facing": set()}
                for (x, z), offset in WRITTEN.items():
                    tx, tz = turn_cell(q, x, z)
                    if count(con, "%s[facing=%s,x_offset=%d]" % (PAINTING, facing, offset), bx + tx, bz + tz):
                        cell["right"] += 1
                    elif count(con, PAINTING, bx + tx, bz + tz) == 0:
                        cell["air"] += 1
                    for side in SIDES:
                        if count(con, "%s[facing=%s]" % (PAINTING, side), bx + tx, bz + tz):
                            cell["facing"].add(side)
                seen.setdefault(name, []).append(cell)
finally:
    try:
        with Rcon(port=25575, password="lcwiki") as con:
            con.command("stop")
    except Exception:
        pass
    rig.stopped(proc)

for name, q in TURNS.items():
    cells = seen.get(name, [])
    right = sum(1 for c in cells if c["right"] == 2)
    air = sum(c["air"] for c in cells)
    facings = sorted(set().union(*[c["facing"] for c in cells])) if cells else []
    want = SIDES[(SIDES.index("west") + q) % 4]
    print("   %-4s %d chunks: both blocks right in %d, blocks missing %d, facings seen %s (want %s), "
          "paintings per chunk %s" % (name, len(cells), right, air, facings, want,
                                      sorted({c["paintings"] for c in cells})))
    if not cells:
        fail("%s: no chunk of it in the square" % name)
    elif right != len(cells):
        fail("%s: the painting is not both blocks, turned %d and facing %s, in %d of %d chunks"
             % (name, q * 90, want, len(cells) - right, len(cells)))

if failures:
    print("\n%d FAILED" % len(failures))
    sys.exit(1)
print("\nall turns pass")
