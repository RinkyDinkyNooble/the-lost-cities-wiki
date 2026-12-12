"""The variant keys' own rules, checked. No server, no world, under a second.

    python mod/tools/check-variant-keys.py

`VariantKeys` reads the DevTool's own asset keys (rotations, skins, connections,
groups, selection modes, city skin rules) and does the arithmetic the variants
need without the game: rolls, grid turns and command geometry. It imports nothing
but Gson, so it runs in a plain JVM against `VariantProbe.java` beside it. Block
state turning needs the game's registry and is checked by check-variants.py.
"""
import glob
import os
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.join(REPO, "testrig"))
import rig  # noqa: E402
TOOLS = os.path.join(REPO, "mod", "tools")
SRC = os.path.join(REPO, "mod", "src", "main", "java")
OUT = os.path.join(REPO, "mod", "build", "variant-probe")

SOURCES = [
    os.path.join(SRC, "com", "rinkynooble", "lostcitiesdevtool", "core",
                 "VariantKeys.java"),
    os.path.join(SRC, "com", "rinkynooble", "lostcitiesdevtool", "core",
                 "AssetText.java"),
    os.path.join(SRC, "com", "rinkynooble", "lostcitiesdevtool", "core",
                 "CrossChecks.java"),
    os.path.join(SRC, "com", "rinkynooble", "lostcitiesdevtool", "core",
                 "Json.java"),
    os.path.join(SRC, "com", "rinkynooble", "lostcitiesdevtool", "core",
                 "Finding.java"),
    os.path.join(TOOLS, "VariantProbe.java"),
]


def jar(*fragments):
    """One dependency out of the Gradle cache, by path fragment."""
    cache = os.path.join(os.path.expanduser("~"), ".gradle", "caches",
                         "modules-2", "files-2.1")
    pattern = os.path.join(cache, *fragments)
    found = [p for p in glob.glob(pattern) if "sources" not in p]
    if not found:
        raise SystemExit("could not find %s in the Gradle cache. Build the mod "
                         "once first: cd mod && ./gradlew build" % pattern)
    return sorted(found)[-1]


classpath = os.pathsep.join([
    jar("com.google.code.gson", "gson", "*", "*", "gson-*.jar"),
    jar("com.google.code.findbugs", "jsr305", "*", "*", "jsr305-*.jar"),
])

os.makedirs(OUT, exist_ok=True)
compiled = subprocess.run([rig.jdk("javac"), "-nowarn", "-cp", classpath,
                           "-d", OUT] + SOURCES,
                          capture_output=True, text=True)
if compiled.returncode != 0:
    print(compiled.stdout + compiled.stderr)
    raise SystemExit("the variant keys did not compile")

run = subprocess.run([rig.jdk("java"), "-cp", OUT + os.pathsep + classpath,
                      "VariantProbe"],
                     capture_output=True, text=True, encoding="utf-8",
                     errors="replace")
print(run.stdout + run.stderr, end="")

if run.returncode != 0:
    raise SystemExit("\nFAILURES: see above")
print("\nall checks passed")
