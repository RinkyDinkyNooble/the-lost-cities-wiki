"""Every Lost Cities 8.x and 9.x jar has what the NeoForge jars expect of it. No server.

    python mod/tools/check-neoforge-sweep.py

`check-mixin-targets.py` does this job for the Forge line, where every version has one
shape. Here a jar spans versions with several shapes, so this asks each version which
shape it has and fails only on one no mixin handles.

Two questions, for every jar `testrig/versions.json` gives a `devtool_build`:

  **Does each injection land exactly once?** A mixin names both homes of a piece of
  code, so `require = 1` only says it landed somewhere. Counted here per version, a
  version that grew a second call or moved the code a third way goes red.

  **Does every Lost Cities class, method and field the built jar refers to exist?** A
  green compile against one version says nothing about the other thirty. Read from the
  built jar's bytecode by exact descriptor, since a changed return type compiles fine
  and fails at runtime with NoSuchMethodError.

The table it prints is the coverage table in `neoforge/README.md`.
"""
import glob
import io
import json
import os
import re
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
DOWNLOADS = os.path.join(REPO, "testrig", "downloads")
MANIFEST = json.load(io.open(os.path.join(REPO, "testrig", "versions.json"), encoding="utf-8"))

WG = "mcjty/lostcities/worldgen/"
PLACE = ("place", "(Lnet/minecraft/world/level/levelgen/feature/FeaturePlaceContext;)Z")
FEATURE_LAMBDA = ("lambda$place$0",
                  "(Lnet/minecraft/server/level/WorldGenRegion;L" + WG + "IDimensionInfo;)Z")
SPHERE_LAMBDA = ("lambda$place$0",
                 "(Lnet/minecraft/server/level/WorldGenRegion;"
                 "Lnet/minecraft/world/level/WorldGenLevel;L" + WG + "IDimensionInfo;)Z")
STATIC_SPHERES = "Spheres.generateSpheres:"
OLD_SPHERES = "LostCityTerrainFeature.generateSpheres:"

# Mixins MixinPlugin can skip. Their references to Lost Cities are not required.
GATED = ("ConditionContextAccessor", "ConditionContextMixin")

failures = []


def fail(msg):
    failures.append(msg)


def find_javap():
    exe = "javap" + (".exe" if os.name == "nt" else "")
    home = os.environ.get("JAVA_HOME")
    if home and os.path.isfile(os.path.join(home, "bin", exe)):
        return os.path.join(home, "bin", exe)
    return os.environ.get("LCRIG_JAVAP") or "javap"


JAVAP = find_javap()


def javap(jar, *classes, flags=("-p", "-c", "-s")):
    return subprocess.run([JAVAP, *flags, "-cp", jar, *classes], capture_output=True,
                          text=True, encoding="utf-8", errors="replace").stdout


def split_classes(text):
    """javap output for several classes into {internal name: its text}."""
    out = {}
    name, buf = None, []
    for line in text.splitlines():
        m = re.match(r"^(?:[a-z]+ )*(?:class|interface|enum) (\S+?)(?:<.*?>)?(?: extends .*| implements .*)? \{$", line)
        if m:
            if name:
                out[name] = "\n".join(buf)
            name, buf = m.group(1).replace(".", "/"), []
            buf.append(line)
            continue
        if name:
            buf.append(line)
    if name:
        out[name] = "\n".join(buf)
    return out


SIG = re.compile(r"^  \S.*[;{]\s*$")


def members(text):
    """[(name, descriptor, bytecode)] for a class's javap -p -c -s output."""
    out = []
    head, desc, buf = None, None, []
    for line in text.splitlines():
        if SIG.match(line):
            if head is not None:
                out.append((head, desc, "\n".join(buf)))
            decl = line.strip()
            before = decl.split("(")[0].split(" throws")[0].rstrip(";").split("=")[0].strip()
            head, desc, buf = before.split()[-1].split(".")[-1] if before.split() else before, None, []
            continue
        stripped = line.strip()
        if stripped.startswith("descriptor: ") and desc is None:
            desc = stripped[len("descriptor: "):]
            continue
        buf.append(line)
    if head is not None:
        out.append((head, desc, "\n".join(buf)))
    return out


def body(ms, spec):
    hits = [m[2] for m in ms if m[0] == spec[0] and m[1] == spec[1]]
    return hits[0] if hits else ""


def shape_of(jar, version):
    """One version's answer to each row. Records a failure for an unhandled shape."""
    row = {}
    cc = "mcjty.lostcities.worldgen.lost.cityassets.ConditionContext"

    feature = members(javap(jar, "mcjty.lostcities.worldgen.LostCityFeature"))
    a, b = body(feature, PLACE), body(feature, FEATURE_LAMBDA)
    home = [n for n, t in (("place", a), ("lambda", b)) if "ErrorLogger.logChunkInfo:" in t]
    if len(home) != 1 or (a + b).count("ErrorLogger.logChunkInfo:") != 1:
        fail("%s: the fault report site is in %s, expected exactly one home" % (version, home))
    row["fault report"] = "/".join(home)
    text = a if home == ["place"] else b
    if "printStackTrace:()V" in text:
        row["fault capture"] = "printStackTrace"
    elif "Exception.getMessage:" in text:
        row["fault capture"] = "getMessage"
    else:
        fail("%s: no call in the catch can capture the exception" % version)
        row["fault capture"] = "NONE"

    sphere = members(javap(jar, "mcjty.lostcities.worldgen.LostCitySphereFeature"))
    a, b = body(sphere, PLACE), body(sphere, SPHERE_LAMBDA)
    all_text = a + b
    new, old = all_text.count(STATIC_SPHERES), all_text.count(OLD_SPHERES)
    if new + old != 1:
        fail("%s: the sphere call appears %d times, expected 1" % (version, new + old))
    row["sphere guard"] = ("lambda" if STATIC_SPHERES in b or OLD_SPHERES in b else "place") + (
        "/static" if new else "/method")

    info = members(javap(jar, "mcjty.lostcities.worldgen.lost.BuildingInfo"))
    init = body(info, ("BuildingInfo", "(Lmcjty/lostcities/varia/ChunkCoord;L" + WG + "IDimensionInfo;)V"))
    if init.count('java/lang/RuntimeException."<init>":(Ljava/lang/String;)V') != 1:
        fail("%s: BuildingInfo's constructor should throw exactly once" % version)
    rolls = init.count("java/util/Random.nextInt:(II)I")

    terrain = members(javap(jar, "mcjty.lostcities.worldgen.LostCityTerrainFeature"))
    street = body(terrain, ("generateStreet", "(L" + WG + "lost/BuildingInfo;L" + WG + "ChunkHeightmap;)V"))
    if not street:
        fail("%s: generateStreet is gone" % version)
    street_rolls = street.count("java/util/Random.nextInt:(II)I")
    if rolls > 1 or street_rolls > 1 or rolls != street_rolls:
        fail("%s: the bounded street roll appears %d and %d times" % (version, rolls, street_rolls))
    row["fixFullStreetShape"] = "repairs" if rolls else "no bug"

    cond = members(javap(jar, cc))
    below = any(m[0] == "belowPart" and m[1] == "Ljava/lang/String;" for m in cond)
    lam = body(cond, ("lambda$parseTest$7", "(Ljava/util/Set;L" + cc.replace(".", "/") + ";)Z"))
    if below and lam.count("Method getPart:()Ljava/lang/String;") != 1:
        fail("%s: has belowPart but the lambda the repair redirects is not there" % version)
    row["fixBelowPart"] = "repairs" if below else "no field"

    setup = members(javap(jar, "mcjty.lostcities.gui.LostCitySetup"))
    if not body(setup, ("customize", "()V")) or not any(m[0] == "profiles" for m in setup):
        fail("%s: LostCitySetup.customize or its profiles field is gone" % version)
    gui = members(javap(jar, "mcjty.lostcities.gui.GuiLCConfig"))
    if not body(gui, ("updateValues", "()V")) or not any(m[0] == "profileButton" for m in gui):
        fail("%s: GuiLCConfig.updateValues or profileButton is gone" % version)
    prof = members(javap(jar, "mcjty.lostcities.config.ProfileSetup"))
    read = body(prof, ("readProfiles", "(Ljava/nio/file/Path;)V"))
    if (read.count("java/io/File.listFiles:(Ljava/io/FilenameFilter;)[Ljava/io/File;") != 1
            or read.count("FileUtils.readFileToString:") != 1):
        fail("%s: ProfileSetup.readProfiles changed shape" % version)
    return row


REF = re.compile(r"// (Method|InterfaceMethod|Field) (mcjty/[\w/$]+)\.(\"?[\w$<>]+\"?):(\S+)")
CLASSREF = re.compile(r"// class \"?(\[*L?mcjty/[\w/$]+)")


def references(devtool_jar):
    """What the built jar needs of Lost Cities, as {owner: {(name, descriptor)}}.

    The skippable mixins are left out, since a version without their target never loads them.
    """
    import zipfile
    with zipfile.ZipFile(devtool_jar) as z:
        classes = [n[:-6].replace("/", ".") for n in z.namelist()
                   if n.endswith(".class") and not any(g in n for g in GATED)]
    need = {}
    for start in range(0, len(classes), 40):
        text = javap(devtool_jar, *classes[start:start + 40], flags=("-p", "-c"))
        for line in text.splitlines():
            m = REF.search(line)
            if m:
                need.setdefault(m.group(2), set()).add((m.group(3).strip('"'), m.group(4)))
                continue
            m = CLASSREF.search(line)
            if m:
                need.setdefault(m.group(1).lstrip("[L"), set())
    return need


def missing_links(need, lc_jar):
    text = javap(lc_jar, *[o.replace("/", ".") for o in need], flags=("-p", "-s"))
    found = split_classes(text)
    absent = []

    def has(owner, name, desc, seen=()):
        cls = found.get(owner)
        if cls is None:
            return False
        # A constructor prints under its class's name, and a nested one after its `$`.
        wanted = owner.split("/")[-1].split("$")[-1] if name == "<init>" else name
        for m in members(cls):
            shown = m[0].split("$")[-1] if name == "<init>" else m[0]
            if shown == wanted and m[1] == desc:
                return True
        # Inherited, from a parent inside Lost Cities or outside it.
        head = cls.splitlines()[0]
        parents = re.findall(r"(?:extends|implements) ([^{]+)", head)
        names = [re.sub(r"<.*?>", "", p).strip() for chunk in parents for p in chunk.split(",")]
        if not names:
            return False
        for p in names:
            p = p.replace(".", "/").strip()
            if p in seen:
                continue
            if not p.startswith("mcjty/"):
                return True      # A Minecraft or JDK parent; the compile covers those.
            if p not in found:
                found.update(split_classes(javap(lc_jar, p.replace("/", "."), flags=("-p", "-s"))))
            if has(p, name, desc, seen + (p,)):
                return True
        return False

    for owner, wanted in need.items():
        if owner not in found:
            absent.append("class " + owner)
            continue
        for name, desc in sorted(wanted):
            if not has(owner, name, desc):
                absent.append("%s.%s %s" % (owner.split("/")[-1], name, desc))
    return absent


def compress(versions, order):
    runs, run = [], []
    for v in order:
        if v in versions:
            run.append(v)
        elif run:
            runs.append(run)
            run = []
    if run:
        runs.append(run)
    return ", ".join(r[0] if len(r) == 1 else r[0] + " to " + r[-1] for r in runs)


def main():
    versions = {k: v for k, v in MANIFEST["versions"].items() if "devtool_build" in v}
    order = sorted(versions, key=lambda s: [int(x) for x in s.split(".")])
    shapes = {}
    needs = {}
    links = {}
    for version in order:
        v = versions[version]
        lc = os.path.join(DOWNLOADS, v["mod_jar"])
        if not os.path.isfile(lc):
            raise SystemExit("no %s. Every version is needed; see testrig/README.md" % lc)
        build = sorted(glob.glob(os.path.join(REPO, v["devtool_build"], "lostcities_devtool-*.jar")))
        if not build:
            raise SystemExit("no build in %s. Run: cd neoforge && ./gradlew build" % v["devtool_build"])
        shapes[version] = shape_of(lc, version)
        if build[-1] not in needs:
            needs[build[-1]] = references(build[-1])
            print("%s needs %d Lost Cities classes and %d members" % (
                os.path.basename(build[-1]), len(needs[build[-1]]),
                sum(len(x) for x in needs[build[-1]].values())))
        absent = missing_links(needs[build[-1]], lc)
        links[version] = absent
        for item in absent:
            fail("%s: the built jar needs %s" % (version, item))

    rows = sorted({k for s in shapes.values() for k in s})
    print()
    for row in rows:
        print(row)
        groups = {}
        for version in order:
            groups.setdefault(shapes[version][row], []).append(version)
        for answer, members_ in groups.items():
            print("  %-22s %s" % (answer, compress(set(members_), order)))

    print()
    if failures:
        print("FAILED (%d)" % len(failures))
        for line in failures[:60]:
            print("  FAIL " + line)
        return 1
    print("%d Lost Cities versions hold: every injection lands once, every link resolves"
          % len(order))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
