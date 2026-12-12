"""Rotations, skins and connections on scattered units, generated and read back.

    python mod/tools/check-scattered-variants.py          both boots
    python mod/tools/check-scattered-variants.py quick    `variants` on only

Boots the rig over one fixture and one seed with the DevTool's `variants` switch on,
then with it off. `look` names each unit, its turn and its skin from Lost Cities' plan;
every claim is then a block that only the fixture places, counted where the claim says
it must stand. With the switch off, every unit must stand as Lost Cities has it.

The Lost City dimension has no city and no highway, and one unit in every 3 by 3 area:

  1. A building's `rotations` turns it where it is scattered: both floors, `parts2`, a
     stair, a block outside Lost Cities' rotatable tag, and the columns under it.
  2. The scattered file's `rotations: [0]` switches that off.
  3. The scattered file's own `rotations` and `skins`, over a building with neither.
  4. A 2 by 1 multibuilding turned a quarter: grid, footprint and parts agree.
  5. A building's skin, its part's entry of the same name, and the columns under it.
  6. The scattered file's `skins: []` switches all of that off.
  7. `rotatable: true` alone, away from a highway, turns nothing.
  8. Four weighted turns land on more than one.
  9. `connections: keep` on the scattered file places a pane as written, and turned.

The overworld has small cities and highways:

 10. A unit beside a highway takes no turn from `rotations`; the same file listed a
     second time without `nearhighway` does.
 11. A unit Lost Cities turned to face its road, with skins, has every block turned with it.
 12. One with no key is as Lost Cities has it: its stair turned, its terracotta not.
"""
import atexit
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
OVERWORLD = "minecraft:overworld"
WORLD = os.path.join(SERVER, "world")
LC_CONFIG = os.path.join(SERVER, "config", "lostcities")
KEPT_LC = LC_CONFIG + ".kept"
MOD_CONFIG = os.path.join(SERVER, "config", "lostcities_devtool-common.toml")
KEPT_MOD = MOD_CONFIG + ".kept"
NS = "spack"
QUICK = "quick" in sys.argv[1:]

LOW, HIGH = 40, 250    # the Lost City dimension ends at 255, and a unit may stand on a mountain
DEST = 4000           # where a count copies to, kept loaded
BOX = 8               # chunks a side of one look
FIELD = 3             # looks a side over the dimension with no highways
ROADS = 30            # looks at most for units beside a highway
ROAD_UNITS = 12       # and how many are enough

GLAZED = "minecraft:%s_glazed_terracotta"
CORNER = GLAZED % "green"      # (0, 0) of a part, facing north as written
SECOND = GLAZED % "red"        # (0, 15) of a `parts2` part
UNDER = GLAZED % "black"       # (0, 0) of the support part, facing north as written
UNDER_RED = GLAZED % "white"   # what the red skin makes of it
STAIR = "minecraft:oak_stairs"  # (3, 0), facing north as written
PANE = "minecraft:glass_pane"
SIDES = ("north", "east", "south", "west")


def at(q, x, z):
    """Where a cell of a 16 by 16 part stands after q quarter turns."""
    for _ in range(q):
        x, z = 15 - z, x
    return x, z


# ------------------------------------------------------------------ the fixture

def part(marks, palette, **extra):
    rows = [["F" * 16 for _ in range(16)], [[" "] * 16 for _ in range(16)]]
    for (x, z), ch in marks.items():
        rows[1][z][x] = ch
    doc = {"xsize": 16, "zsize": 16,
           "palette": {"palette": [{"char": "F", "block": "minecraft:white_concrete"},
                                   {"char": " ", "block": "minecraft:air"}]
                       + [{"char": c, "block": b} for c, b in palette.items()]},
           "slices": [["".join(r) for r in layer] for layer in rows]}
    doc.update(extra)
    return doc


def building(name, floors=1, **extra):
    doc = {"filler": "F", "minfloors": floors, "maxfloors": floors, "mincellars": 0, "maxcellars": 0,
           "parts": [{"part": NS + ":" + name}]}
    doc.update(extra)
    return doc


FACED = {"Q": CORNER + "[facing=north]", "T": STAIR + "[facing=north,half=bottom]"}
MARKS = {(0, 0): "Q", (3, 0): "T"}
RED = {"name": "red", "map": {"minecraft:lime_wool": "minecraft:red_wool", UNDER: UNDER_RED}}


def write_pack(root):
    base = os.path.join(root, "data", NS, "lostcities")

    def put(folder, name, doc):
        os.makedirs(os.path.join(base, folder), exist_ok=True)
        io.open(os.path.join(base, folder, name + ".json"), "w", encoding="utf-8",
                newline="\n").write(json.dumps(doc, indent=2))

    def unit(name, placed, **extra):
        doc = {"terrainheight": "highest", "terrainfix": "repeatslice", "heightoffset": 12,
               "supportpart": NS + ":p_under"}
        doc.update({"multibuilding": NS + ":" + placed} if placed.startswith("m_")
                   else {"buildings": [NS + ":" + placed]})
        doc.update(extra)
        put("scattered", name, doc)

    def world(name, areasize, entries):
        put("worldstyles", name, {
            "outsidestyle": "outside",
            "citystyles": [{"factor": 1.0, "citystyle": "citystyle_standard"}],
            "scattered": {"areasize": areasize, "chance": 1.0, "weightnone": 0,
                          "list": [dict({"name": NS + ":" + n, "weight": 10}, **more) for n, more in entries]}})

    put("parts", "p_under", {"xsize": 16, "zsize": 16,
                             "palette": {"palette": [{"char": "U", "block": UNDER + "[facing=north]"}]},
                             "slices": [["U" + " " * 15] + [" " * 16] * 15]})
    put("parts", "p_second", {"xsize": 16, "zsize": 16,
                              "palette": {"palette": [{"char": "2", "block": SECOND}]},
                              "slices": [[" " * 16] * 16, [" " * 16] * 15 + ["2" + " " * 15]]})
    put("parts", "p_faced", part(MARKS, FACED))
    put("parts", "p_wool", part({**MARKS, (4, 4): "W", (6, 4): "E"},
                                {**FACED, "W": "minecraft:lime_wool", "E": "minecraft:lime_concrete"},
                                skins=[{"name": "red", "map": {"minecraft:lime_concrete": "minecraft:red_concrete"}}]))
    # As p_wool with no keys. A part's own `skins` count as a key wherever it is laid.
    put("parts", "p_dull", part({**MARKS, (4, 4): "W", (6, 4): "E"},
                                {**FACED, "W": "minecraft:lime_wool", "E": "minecraft:lime_concrete"}))
    put("parts", "p_pane", part({**MARKS, (4, 5): "P"}, {**FACED, "P": PANE + "[east=true,west=true]"}))
    put("parts", "p_left", part({**MARKS, (8, 8): "L"}, {**FACED, "L": GLAZED % "cyan"}))
    put("parts", "p_right", part({**MARKS, (8, 8): "R"}, {**FACED, "R": GLAZED % "purple"}))

    put("buildings", "b_turn", building("p_faced", floors=2, rotations=[90],
                                        parts2=[{"part": NS + ":p_second"}]))
    put("buildings", "b_plain", building("p_wool"))
    put("buildings", "b_dull", building("p_dull"))
    put("buildings", "b_skin", building("p_wool", skins=[RED]))
    put("buildings", "b_any", building("p_faced", rotations={"0": 1, "90": 1, "180": 1, "270": 1}))
    put("buildings", "b_pane", building("p_pane"))
    put("buildings", "b_left", building("p_left"))
    put("buildings", "b_right", building("p_right"))
    put("multibuildings", "m_pair", {"dimx": 2, "dimz": 1, "rotations": [90],
                                     "buildings": [[NS + ":b_left"], [NS + ":b_right"]]})

    unit("s_turn", "b_turn")
    unit("s_off", "b_turn", rotations=[0])
    unit("s_own", "b_plain", rotations=[180], skins=[RED])
    unit("s_multi", "m_pair")
    unit("s_skin", "b_skin")
    unit("s_bare", "b_skin", skins=[])
    unit("s_rotatable", "b_dull", rotatable=True)
    unit("s_any", "b_any")
    unit("s_keep", "b_pane", rotations=[90], connections="keep")
    world("field", 3, [(n, {}) for n in ("s_turn", "s_off", "s_own", "s_multi", "s_skin", "s_bare",
                                         "s_rotatable", "s_any", "s_keep")])
    unit("h_both", "b_turn")
    unit("h_skin", "b_plain", rotatable=True, skins=[RED])
    unit("h_plain", "b_dull", rotatable=True)
    near = {"nearhighway": True}
    world("roads", 3, [("h_both", near), ("h_skin", near), ("h_plain", near),
                       # Found everywhere, where the three above need a road.
                       ("h_both", {"weight": 3})])
    io.open(os.path.join(root, "pack.mcmeta"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"pack": {"pack_format": 15, "description": "scattered variants fixture"}}, indent=2))


def profile(style, cities, lostcity):
    return {"cities": cities,
            "lostcity": dict({"railwaysEnabled": False, "ruinChance": 0.0, "generateLoot": False,
                              "worldStyle": NS + ":" + style}, **lostcity),
            "explosions": {"explosionChance": 0.0, "miniExplosionChance": 0.0}}


PROFILES = {
    "sfield": profile("field", {"cityChance": 0.0}, {"highwayDistanceMask": 0}),
    "sroads": profile("roads", {"cityChance": 0.01, "cityMinRadius": 40, "cityMaxRadius": 60},
                      {"highwayGenerationMode": "LEGACY", "highwayRequiresTwoCities": False,
                       "highwayPerlinFactor": 0.0, "highwayMainPerlinScale": 2.0, "highwaySecondaryPerlinScale": 2.0,
                       # High enough over the ground that few stretches are tunnels.
                       "highwayLevelFromCities": 4, "highwayNetworkLevel": 5}),
}


def install(variants):
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)
    write_pack(os.path.join(WORLD, "datapacks", NS))
    folder = os.path.join(LC_CONFIG, "profiles")
    os.makedirs(folder, exist_ok=True)
    for name, doc in PROFILES.items():
        io.open(os.path.join(folder, name + ".json"), "w", encoding="utf-8",
                newline="\n").write(json.dumps(doc, indent=2))
    io.open(os.path.join(LC_CONFIG, "common.toml"), "w", encoding="utf-8", newline="\n").write(
        '[profiles]\n\tdimensionsWithProfiles = ["%s=sfield", "%s=sroads"]\n' % (CITY, OVERWORLD))
    io.open(MOD_CONFIG, "w", encoding="utf-8", newline="\n").write(
        "[variants]\n\tvariants = %s\n" % ("true" if variants else "false"))


# ------------------------------------------------------------------ reading

def look(con, dim, bx, bz):
    """The scattered units on one box of chunks, generating it: (x, z) to what `look` says."""
    x, z, n = bx * BOX * 16, bz * BOX * 16, BOX * 16 - 1
    raw = con.command("execute in %s run lcdev json lcdev look %d 200 %d %d 200 %d slook"
                      % (dim, x, z, x + n, z + n))
    try:
        plans = json.loads(raw)["data"]["chunkPlans"]
    except (ValueError, KeyError):
        raise SystemExit("look did not answer: " + raw[:400])
    con.command("execute in %s run forceload add %d %d %d %d" % (dim, x, z, x + n, z + n))
    rig.await_loaded(con, dim, x, z, x + n, z + n, timeout=120)
    return {(p["x"], p["z"]): p for p in plans if p.get("scattered")}


class Unit:
    """One chunk of a unit, with its blocks counted on demand in its own column."""

    def __init__(self, con, dim, pos, plan):
        self.con, self.dim, self.pos, self.plan = con, dim, pos, plan
        self.q = plan["rotation"] // 90
        self.name = plan["id"].split(":")[1]

    def count(self, block, cell):
        x, z = self.pos[0] * 16 + cell[0], self.pos[1] * 16 + cell[1]
        reply = self.con.command("execute in %s run clone %d %d %d %d %d %d %d %d %d filtered %s"
                                 % (self.dim, x, LOW, z, x, HIGH, z, DEST, LOW, DEST, block))
        m = re.search(r"([0-9]+) block", reply)
        return int(m.group(1)) if m else 0

    def turn_of(self, block, cell):
        """Which turns the blocks support: position of `block`, written at `cell`."""
        return [q for q in range(4) if self.count(block, at(q, *cell))]

    def faces(self, block, cell, q):
        """Which way `block`, written at `cell`, faces where it stands after q turns."""
        return [s for s in SIDES if self.count("%s[facing=%s]" % (block, s), at(q, *cell))]

    def __repr__(self):
        return "%s at %s" % (self.name, self.pos)


def generate(variants):
    install(variants)
    proc, log = rig.boot()
    try:
        with Rcon(port=25575, password="lcwiki") as con:
            for dim in (CITY, OVERWORLD):
                con.command("execute in %s run forceload add %d %d" % (dim, DEST, DEST))
                rig.await_loaded(con, dim, DEST, DEST, DEST, DEST)
            field, roads = [], []
            for bx in range(FIELD):
                for bz in range(FIELD):
                    field += [Unit(con, CITY, k, p) for k, p in look(con, CITY, bx, bz).items()]
            near = 0
            for i in range(ROADS):
                roads += [Unit(con, OVERWORLD, k, p) for k, p in look(con, OVERWORLD, 2 + i % 6, i // 6).items()]
                near = sum(1 for u in roads if u.plan["nearhighway"])
                kinds = {(u.name, u.plan["nearhighway"]) for u in roads}
                if near >= ROAD_UNITS and len(kinds) == 4 and any(u.q for u in roads if u.name == "h_plain") \
                        and any(u.q for u in roads if u.name == "h_skin"):
                    break
            print("  units: %d away from roads; overworld %d, of which %d beside a highway, after %d looks"
                  % (len(field), len(roads), near, i + 1))
            cases(field, roads, variants)
            for line in log:
                if "DevTool variants:" in line or "Exception" in line:
                    print("  log: " + line[-200:])
    finally:
        try:
            with Rcon(port=25575, password="lcwiki") as con:
                con.command("stop")
        except Exception:
            pass
        rig.stopped(proc)


# ------------------------------------------------------------------ the cases

COLUMNS, BARE = [], []


def of(units, name, **plan):
    found = [u for u in units if u.name == name and all(u.plan.get(k) == v for k, v in plan.items())]
    print("  %s%s: %d chunks" % (name, "".join(" %s=%s" % kv for kv in plan.items()), len(found)))
    if not found:
        fail("no %s %s to look at" % (name, plan or ""))
    return found


def expect(u, what, got, want):
    if got != want:
        fail("%r: %s is %s, wanted %s" % (u, what, got, want))


def stands(u, q, blocks=True):
    """The unit stands turned q quarters: named so, its corner there, and its blocks turned with it."""
    expect(u, "look's turn", u.q, q)
    expect(u, "the corner's turn", u.turn_of(CORNER, (0, 0)), [q])
    expect(u, "the corner's facing", u.faces(CORNER, (0, 0), q), [SIDES[q if blocks else 0]])
    expect(u, "the stair's facing", u.faces(STAIR, (3, 0), q), [SIDES[q]])


def columns(u, q, red):
    """The columns under it: where, which way and in which colour.

    A unit against a slope has none, where the ground at that corner already reaches it.
    """
    block, other = (UNDER_RED, UNDER) if red else (UNDER, UNDER_RED)
    expect(u, "a column of the other colour", u.turn_of(other, (0, 0)), [])
    stood = u.turn_of(block, (0, 0))
    if not stood:
        BARE.append(u)
        return
    COLUMNS.append(u)
    expect(u, "the column's turn", stood, [q])
    expect(u, "the column's facing", u.faces(block, (0, 0), q), [SIDES[q]])


def colour(u, q, red):
    """Its wool from the building's or file's skin, its concrete from the part's entry."""
    expect(u, "look's skin", u.plan.get("skin"), "red" if red else None)
    for cell, kind in (((4, 4), "wool"), ((6, 4), "concrete")):
        got = [c for c in ("red", "lime") if u.count("minecraft:%s_%s" % (c, kind), at(q, *cell))]
        expect(u, "its " + kind, got, ["red" if red else "lime"])


def cases(field, roads, on):
    COLUMNS.clear()
    BARE.clear()
    for u in of(field, "s_turn"):                                                        # 1
        q = 1 if on else 0
        stands(u, q)
        columns(u, q, False)
        expect(u, "both floors", u.count(CORNER, at(q, 0, 0)), 2)
        expect(u, "parts2", u.turn_of(SECOND, (0, 15)), [q])
    for u in of(field, "s_off"):                                                         # 2
        stands(u, 0)
        columns(u, 0, False)
    for u in of(field, "s_own"):                                                         # 3
        stands(u, 2 if on else 0)
        colour(u, 2 if on else 0, on)
        columns(u, 2 if on else 0, on)
    pairs = {}
    for u in of(field, "s_multi"):                                                       # 4
        stands(u, 1 if on else 0)
        side = [n for n, c in (("left", "cyan"), ("right", "purple"))
                if any(u.count(GLAZED % c, at(q, 8, 8)) for q in range(4))]
        expect(u, "one half of the pair", len(side), 1)
        pairs[u.pos] = side[0] if side else None
    whole = 0
    for (x, z), side in pairs.items():
        other = (x, z + 1) if on else (x + 1, z)
        if side == "left" and max(other) < FIELD * BOX:
            whole += 1
            if pairs.get(other) != "right":
                fail("s_multi at %s: no right half at %s" % ((x, z), other))
    print("  whole pairs: %d" % whole)
    if not whole:
        fail("no whole pair to look at")
    for u in of(field, "s_skin"):                                                        # 5
        stands(u, 0)
        colour(u, 0, on)
        columns(u, 0, on)
    for u in of(field, "s_bare") + of(field, "s_rotatable"):                             # 6, 7
        stands(u, 0)
        colour(u, 0, False)
        columns(u, 0, False)
    turns = set()
    for u in of(field, "s_any"):                                                         # 8
        stands(u, u.q)
        turns.add(u.q)
    print("  s_any turns: %s" % sorted(turns))
    if (len(turns) > 1) != on:
        fail("s_any took the turns %s" % sorted(turns))
    for u in of(field, "s_keep"):                                                        # 9
        q = 1 if on else 0
        stands(u, q)
        joined = "[north=true,south=true,east=false,west=false]" if on else "[east=true]"
        expect(u, "a joined pane", u.count(PANE + joined, at(q, 4, 5)), 1 if on else 0)

    print("  columns: %d units on them, %d against a slope" % (len(COLUMNS), len(BARE)))
    if len(BARE) * 4 > len(COLUMNS):
        fail("%d units have no column under them: %s" % (len(BARE), BARE))

    for u in of(roads, "h_both", nearhighway=True):                                      # 10
        stands(u, 0)
    for u in of(roads, "h_both", nearhighway=False):
        stands(u, 1 if on else 0)
    for name in ("h_skin", "h_plain"):                                                   # 11, 12
        seen = set()
        for u in of(roads, name):
            ours = on and name == "h_skin"
            stands(u, u.q, blocks=ours)
            colour(u, u.q, ours)
            seen.add(u.q)
        print("  %s turns: %s" % (name, sorted(seen)))
        if not seen - {0}:
            fail("Lost Cities turned no %s to face a road, so its turn is untested" % name)


# ------------------------------------------------------------------ running

def keep():
    for live, kept in ((LC_CONFIG, KEPT_LC), (MOD_CONFIG, KEPT_MOD)):
        if os.path.isdir(live) and not os.path.isdir(kept):
            shutil.copytree(live, kept)
        elif os.path.isfile(live) and not os.path.isfile(kept):
            shutil.copy(live, kept)


def restore():
    for live, kept in ((LC_CONFIG, KEPT_LC), (MOD_CONFIG, KEPT_MOD)):
        if os.path.isdir(kept):
            shutil.rmtree(live, ignore_errors=True)
            shutil.move(kept, live)
        elif os.path.isfile(kept):
            shutil.move(kept, live)
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD, ignore_errors=True)


keep()
atexit.register(restore)
rig.install(SERVER, JAR)
print("jar: %s" % os.path.basename(JAR))
for switch in ((True,) if QUICK else (True, False)):
    print("variants = %s" % switch)
    started = time.time()
    generate(switch)
    print("  %d seconds" % (time.time() - started))
print("FAILED: %d" % len(failures) if failures else "every case holds")
sys.exit(1 if failures else 0)
