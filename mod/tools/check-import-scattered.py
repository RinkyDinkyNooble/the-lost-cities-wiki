"""An import reaches the units a world style scatters outside its cities.

    python mod/tools/check-import-scattered.py

`Importer` walked the world style's city styles and their selectors, so a building
or multibuilding that only a `scattered` entry names got no plot, and a touch-up of
a scattered unit could not go the way a city building's does (ABZA96, 2026-11-20).

One boot. A pack whose city selects one building, `tower`, and whose world style
scatters two units: `station`, which names the building `kiosk`, and `marina`, which
names the 2 by 1 multibuilding `marina`. Nothing else names either.

  1. The import gives `kiosk` a plot.
  2. The import gives `marina` a plot.
  3. The city's own building still has one (the walk added, and took nothing away).
  4. A scattered entry naming a unit that is not loaded is said, not thrown.
"""
import io
import json
import os
import shutil
import sys

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from rcon import Rcon  # noqa: E402
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
WORLD = os.path.join(SERVER, "world")
SETTINGS = os.path.join(WORLD, "lostcitiesdevtool", "plots")
EXPORTS = os.path.join(SERVER, "config", "lostcitiesdevtool", "exports")
NS = "scat"


def write_pack(root):
    data = os.path.join(root, "data", NS, "lostcities")
    layer = ["#" * 16 for _ in range(16)]

    def building(part):
        return {"refpalette": NS + ":main", "filler": "#",
                "minfloors": 0, "maxfloors": 0, "mincellars": 0, "maxcellars": 0,
                "overrideFloors": True, "parts": [{"part": NS + ":" + part, "floor": 0}]}

    assets = {
        "worldstyles/main": {
            "outsidestyle": NS + ":outside",
            "citystyles": [{"factor": 1.0, "citystyle": NS + ":city"}],
            "scattered": {"areasize": 10, "chance": 0.5, "weightnone": 1, "list": [
                {"name": NS + ":station", "weight": 1},
                {"name": NS + ":marina", "weight": 1},
                {"name": NS + ":missing", "weight": 1}]},
        },
        "citystyles/city": {
            "style": NS + ":main",
            "streetblocks": {"border": "y", "wall": "w", "street": "S",
                             "streetbase": "b", "streetvariant": "B", "width": 8},
            "selectors": {"buildings": [{"factor": 1.0, "value": NS + ":tower"}]},
        },
        "styles/main": {"randompalettes": [[{"factor": 1.0, "palette": NS + ":main"}]]},
        "styles/outside": {"randompalettes": [[{"factor": 1.0, "palette": NS + ":main"}]]},
        "palettes/main": {"palette": [{"char": "#", "block": "minecraft:gold_block"},
                                      {"char": "k", "block": "minecraft:emerald_block"}]},
        "buildings/tower": building("floor"),
        "buildings/kiosk": building("kioskfloor"),
        "multibuildings/marina": {"dimx": 2, "dimz": 1,
                                  "buildings": [[NS + ":kiosk"], [NS + ":kiosk"]]},
        "scattered/station": {"buildings": [NS + ":kiosk"], "terrainheight": "lowest",
                              "terrainfix": "none"},
        "scattered/marina": {"multibuilding": NS + ":marina", "terrainheight": "lowest",
                             "terrainfix": "none"},
        "parts/floor": {"xsize": 16, "zsize": 16, "refpalette": NS + ":main",
                        "slices": [layer for _ in range(6)]},
        "parts/kioskfloor": {"xsize": 16, "zsize": 16, "refpalette": NS + ":main",
                             "slices": [["k" * 16 for _ in range(16)] for _ in range(6)]},
    }
    for name, body in assets.items():
        path = os.path.join(data, *name.split("/")) + ".json"
        os.makedirs(os.path.dirname(path), exist_ok=True)
        io.open(path, "w", encoding="utf-8", newline="\n").write(json.dumps(body, indent=2) + "\n")
    io.open(os.path.join(root, "pack.mcmeta"), "w", encoding="utf-8", newline="\n").write(
        json.dumps({"pack": {"pack_format": 15, "description": "scattered"}}, indent=2))


def named():
    """The asset name each plot's settings carry."""
    out = []
    for base, _, files in os.walk(SETTINGS):
        for f in files:
            if f.endswith(".json5"):
                text = io.open(os.path.join(base, f), encoding="utf-8").read()
                for word in ("tower", "kiosk", "marina"):
                    if '"%s"' % word in text or "'%s'" % word in text:
                        out.append(word)
    return out


for path in (WORLD, EXPORTS):
    if os.path.isdir(path):
        shutil.rmtree(path)
rig.install(SERVER, JAR)
write_pack(os.path.join(WORLD, "datapacks", "scatpack"))
proc, _ = rig.boot()
try:
    with Rcon(port=25575, password="lcwiki") as con:
        con.command("lcdev workshop build")
        said = con.command("lcdev import %s:main" % NS)
        print(said.rstrip()[-500:])
        have = named()
        print("\n  plots named: %s" % sorted(have))
        if "kiosk" not in have:
            fail("1 the building only a scattered entry names got no plot")
        if "marina" not in have:
            fail("2 the multibuilding only a scattered entry names got no plot")
        if "tower" not in have:
            fail("3 the city's own building lost its plot")
        if "missing" not in said:
            fail("4 a scattered entry naming nothing loaded was not said")
        con.command("stop")
finally:
    rig.stopped(proc)
    if os.path.isdir(WORLD):
        shutil.rmtree(WORLD)

if failures:
    print("\n%d FAILED" % len(failures))
    sys.exit(1)
print("\nall cases pass")
