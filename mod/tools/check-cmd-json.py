#!/usr/bin/env python3
"""The two commands a program drives the workshop with: `json` and `at`.

    python mod/tools/check-cmd-json.py

Needs the wiki's test rig, the same way the other server checks do.

Everything here is asked over RCON, with no player, because that is the caller these
commands exist for. What it asserts:

  1. **`json` answers with one line of JSON and nothing else**, and the lines a
     person would have read are inside it unchanged. The plain command still answers
     in chat text, so nothing a person sees has moved.

  2. **`data.rows` is the catalogue**, every row of it, and each row's plot count is
     the one `plots.json` lays out.

  3. **A value chat cuts short arrives whole.** `plot file` prints a path too long
     for the chat box; the plain reply carries it cut, the JSON one carries a path
     that exists on disk.

  4. **`at` runs a plot command on a named plot** from the console's position, and
     `here` under it describes that plot: its origin is the corner `plots.json`
     gives, and its height is 0 while it is empty.

  5. **`at` makes relative coordinates plot coordinates, and loads the plot first.**
     A vanilla `fill ~ ~ ~ ~15 ~ ~15` lands one layer of 256 blocks on the plot, on
     chunks a plain `execute ... run fill` was just refused for not being loaded.

  6. **A failure is JSON too**: a plot that does not exist, a command that does not
     parse, and a vanilla command that throws each answer `ok: false` on one line,
     with the reason inside it.

  7. **`export` reports what it wrote**, with the folder it names existing, and an
     export that is refused carries the reason as a finding.

  8. **`findings` returns the load check's findings with file and line**, for a pack
     installed before the server started.

  9. **A reply of any length arrives whole.** One of 4050 characters, where a client
     guessing the end of a reply from its size waits for ever, is read by the rig's
     client; and one exactly a packet long does not leave a client that reads until
     a short packet waiting, because the reply is never exactly that long.

 10. **`import` reports what it placed** as numbers, and they are the numbers its
     own lines give.
"""
import io
import json
import os
import shutil
import socket
import sys
import time

sys.path.insert(0, "testrig")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from rcon import Rcon  # noqa: E402
import rig  # noqa: E402
from rig import fail, failures  # noqa: E402

SERVER = rig.SERVER
JAR = rig.jar()
WORKSHOP = "lostcitiesdevtool:workshop"
WORLD = os.path.join(SERVER, "world")
PLOTS = os.path.join(WORLD, "lostcitiesdevtool", "plots.json")
CATALOGUE = "mod/src/main/resources/data/lostcitiesdevtool/catalogue.json"
BASE = -63
PLOT = "building/1x1/0"
TWIN = "building/1x1/1"
FAR = "building/1x1/7"


def write_warned(root):
    """One palette whose `char` is two characters: loads, and the check warns."""
    data = os.path.join(root, "data", "warned", "lostcities", "palettes")
    os.makedirs(data, exist_ok=True)
    io.open(os.path.join(data, "twochar.json"), "w", encoding="utf-8",
            newline="\n").write(json.dumps(
                {"palette": [{"char": "ab", "block": "minecraft:stone"}]},
                indent=2) + "\n")
    io.open(os.path.join(root, "pack.mcmeta"), "w", encoding="utf-8",
            newline="\n").write(json.dumps(
                {"pack": {"pack_format": 15, "description": "warned"}}))


def ask(con, command):
    """Run a command under `json` and return (reply, raw). A reply that is not one
    line of JSON is a failure here, once, rather than at every case below."""
    raw = con.command("lcdev json " + command)
    if "\n" in raw:
        fail("`json %s` answered on more than one line" % command)
    try:
        return json.loads(raw), raw
    except ValueError:
        fail("`json %s` did not answer with JSON: %r" % (command, raw[:200]))
        return {"ok": None, "data": {}, "text": [], "failures": [], "facts": [],
                "findings": [], "warnings": []}, raw


if os.path.isdir(WORLD):
    shutil.rmtree(WORLD)
dest = rig.install(SERVER, JAR)
write_warned(os.path.join(WORLD, "datapacks", "warnedpack"))
print("fresh world, jar installed: %s\n" % os.path.basename(JAR))

proc, _ = rig.boot()
print("server up\n")
try:
    with Rcon(port=25575, password="lcwiki") as con:
        con.command("lcdev workshop build")
        # One row longer than the catalogue starts it, so a reply that counted the
        # catalogue's plots rather than the ones laid out is caught below.
        con.command("lcdev workshop grow building/1x1 9")
        plots = json.load(io.open(PLOTS, encoding="utf-8"))["plots"]
        by_id = {p["id"]: p for p in plots}
        catalogue = json.load(io.open(CATALOGUE, encoding="utf-8"))
        rows = catalogue["rows"] if isinstance(catalogue, dict) else catalogue

        # ---------------------------------------------------------------- 1
        print("1. json answers in JSON, and chat is what it was")
        registered = con.command("lcdev json")
        if "Unknown" not in registered and "Incomplete" not in registered:
            print("   bare `lcdev json` said: %r" % registered[:80])
        plain = con.command("lcdev workshop rows")
        reply, raw = ask(con, "lcdev workshop rows")
        print("   plain %d characters, json %d characters, %d text lines"
              % (len(plain), len(raw), len(reply["text"])))
        if plain.lstrip().startswith("{"):
            fail("the plain `workshop rows` answered in JSON")
        if "Catalogue" not in plain:
            fail("the plain `workshop rows` lost its heading")
        if reply["ok"] is not True:
            fail("`json lcdev workshop rows` was not ok")
        # The console puts each message on its own line, and the reply keeps each
        # message as one entry, so joined the same way they are the same text.
        inside = "\n".join(reply["text"]).strip()
        if inside != plain:
            at = next((i for i, (a, b) in enumerate(zip(inside, plain)) if a != b),
                      min(len(inside), len(plain)))
            fail("the text inside the JSON reply is not what the plain command "
                 "prints, from character %d: %r against %r"
                 % (at, inside[at:at + 40], plain[at:at + 40]))

        # ---------------------------------------------------------------- 2
        print("2. data.rows is the catalogue")
        got = reply["data"].get("rows", [])
        print("   %d rows in the reply, %d in catalogue.json" % (len(got), len(rows)))
        if len(got) != len(rows) or not rows:
            fail("data.rows holds %d rows and the catalogue %d"
                 % (len(got), len(rows)))
        laid = {}
        for p in plots:
            if "/" in p["id"]:
                row = p["id"].rsplit("/", 1)[0]
                laid[row] = laid.get(row, 0) + 1
        wrong = [r["id"] for r in got if r.get("plots") != laid.get(r["id"], 0)]
        print("   %d rows laid out, %d with a count that disagrees"
              % (len(laid), len(wrong)))
        if wrong:
            fail("data.rows disagrees with plots.json about %s" % wrong[:3])
        if laid.get("building/1x1") != 9:
            fail("the fixture is wrong: building/1x1 was not grown to 9 plots")
        known = {r["id"]: r for r in rows}
        drift = [r["id"] for r in got if r["id"] not in known
                 or r.get("class") != known[r["id"]]["class"]
                 or r.get("compilesInto") != known[r["id"]]["owner"]
                 or [r.get("chunksX"), r.get("chunksZ")] != known[r["id"]]["size"]]
        print("   %d rows whose class, owner or size is not the catalogue's"
              % len(drift))
        if drift:
            fail("data.rows describes %s differently from catalogue.json" % drift[:3])

        # ---------------------------------------------------------------- 4
        # Before 3, which needs a plot with settings, and `at` is how it gets them.
        print("4. at runs a plot command on a named plot")
        said = con.command("lcdev at %s lcdev plot set name tower" % PLOT)
        if "not standing" in said or "not in the workshop" in said:
            fail("`at` did not put the command on the plot: %r" % said[:120])
        reply, _ = ask(con, "lcdev at %s lcdev workshop here" % PLOT)
        plot = reply["data"].get("plot", {})
        want = by_id[PLOT]
        origin = plot.get("origin", {})
        print("   here: id %s, origin %s, height %s, %d levels"
              % (plot.get("id"), origin, plot.get("height"),
                 len(plot.get("levels", []))))
        if plot.get("id") != PLOT:
            fail("`here` under `at %s` described %r" % (PLOT, plot.get("id")))
        if (origin.get("x"), origin.get("y"), origin.get("z")) != (
                want["chunkX"] * 16, BASE, want["chunkZ"] * 16):
            fail("the origin `here` reports is not the plot's corner")
        if plot.get("height") != 0:
            fail("an empty plot reports height %r" % plot.get("height"))
        if [l.get("y") for l in plot.get("levels", [])][:2] != [0, 6]:
            fail("the levels of a one-floor plot do not start 0, 6")

        # ---------------------------------------------------------------- 3
        print("3. a value chat cuts short arrives whole")
        plain = con.command("lcdev at %s lcdev plot file" % PLOT)
        reply, _ = ask(con, "lcdev at %s lcdev plot file" % PLOT)
        paths = [f["path"] for f in reply["facts"] if "path" in f]
        print("   plain: %r" % plain[:90])
        print("   json paths: %r" % paths)
        if "..." not in plain:
            fail("the fixture is wrong: the plain `plot file` was not cut short, "
                 "so nothing here shows the JSON reply carries more")
        if not paths or paths[0].startswith("..."):
            fail("`plot file` gave no whole path in its facts")
        elif not os.path.exists(paths[0] if os.path.isabs(paths[0])
                                else os.path.join(SERVER, paths[0])):
            fail("the path in the JSON reply does not exist: %s" % paths[0])

        # ---------------------------------------------------------------- 5
        print("5. at loads the plot and makes ~ a plot coordinate")
        far = by_id[FAR]
        fx, fz = far["chunkX"] * 16, far["chunkZ"] * 16
        refused = None
        for _ in range(60):
            refused = con.command(
                "execute in %s positioned %d %d %d run fill ~ ~ ~ ~15 ~ ~15 "
                "minecraft:emerald_block" % (WORKSHOP, fx, BASE, fz))
            if "not loaded" in refused:
                break
            # It landed, on chunks `build` had not let go of yet. Take it back off
            # and ask again once they have unloaded.
            con.command("execute in %s positioned %d %d %d run fill ~ ~ ~ ~15 ~ ~15 "
                        "minecraft:air" % (WORKSHOP, fx, BASE, fz))
            time.sleep(2)
        print("   plain fill said: %r" % refused[:70])
        if "not loaded" not in refused:
            fail("the fixture is wrong: the far plot never unloaded, so nothing "
                 "here shows `at` loads it")
        reply, _ = ask(con, "lcdev at %s fill ~ ~ ~ ~15 ~ ~15 minecraft:gold_block"
                       % FAR)
        print("   at fill said: %r, result %s" % ("".join(reply["text"])[:70],
                                                 reply.get("result")))
        if reply["ok"] is not True or reply.get("result") != 256:
            fail("`at %s fill` of one 16x16 layer did not place 256 blocks" % FAR)
        reply, _ = ask(con, "lcdev at %s lcdev workshop here" % FAR)
        height = reply["data"].get("plot", {}).get("height")
        print("   height of that plot afterwards: %s" % height)
        if height != 1:
            fail("one layer on the plot's first block level reads as height %r"
                 % height)
        con.command("execute in %s run forceload add %d %d" % (WORKSHOP, fx, fz))
        for dx, dz in ((0, 0), (15, 15)):
            there = con.command("execute in %s if block %d %d %d minecraft:gold_block"
                                % (WORKSHOP, fx + dx, BASE, fz + dz))
            if "passed" not in there:
                fail("the block at %d,%d of the plot is not the one `at` filled"
                     % (dx, dz))
        outside = con.command("execute in %s if block %d %d %d minecraft:gold_block"
                              % (WORKSHOP, fx + 16, BASE, fz))
        if "passed" in outside:
            fail("the fill ran past the plot's edge")

        # ---------------------------------------------------------------- 6
        print("6. a failure is JSON too")
        reply, _ = ask(con, "lcdev at building/1x1/99999 lcdev plot get")
        print("   no such plot: ok %s, %d failures" % (reply["ok"],
                                                       len(reply["failures"])))
        if reply["ok"] is not False or not reply["failures"]:
            fail("a plot that does not exist was not reported as a failure")
        elif not reply["failures"][0].get("fix"):
            fail("the failure for a missing plot carries no fix")
        reply, _ = ask(con, "lcdev nonsense")
        print("   does not parse: ok %s, text %r" % (reply["ok"],
                                                     "".join(reply["text"])[:60]))
        if reply["ok"] is not False or not reply["text"]:
            fail("a command that does not parse was not answered inside the JSON")
        reply, _ = ask(con, "fill 0 0 0 0 0 0 minecraft:no_such_block")
        print("   vanilla refusal: ok %s, text %r" % (reply["ok"],
                                                      "".join(reply["text"])[:60]))
        if reply["ok"] is not False or not reply["text"]:
            fail("a vanilla command that fails was not answered inside the JSON")
        # The game's own refusals are text and nothing else. A caller reads
        # `failures`, so the text has to be there too. The radius stops at 32.
        reply, _ = ask(con, "lcdev verify 33")
        said = " ".join(f.get("subject") or "" for f in reply["failures"])
        print("   past a limit: ok %s, failures say %r" % (reply["ok"], said[:70]))
        if reply["ok"] is not False or "32" not in said:
            fail("a number past an argument's limit was refused with no reason in "
                 "`failures`: %r" % reply["failures"])
        reply, _ = ask(con, "lcdev json lcdev workshop rows")
        if reply["ok"] is not False:
            fail("json inside json was not refused")

        # ---------------------------------------------------------------- 7
        print("7. export reports what it wrote, and why it refused")
        for cmd in ("lcdev plot set namespace jsonpack",
                    "lcdev plot set worldStyle main",
                    "lcdev plot set packName Json test"):
            con.command("lcdev at core " + cmd)
        con.command("lcdev at %s fill ~ ~ ~ ~15 ~5 ~15 minecraft:gold_block hollow"
                    % PLOT)
        for cmd in ("lcdev plot set floors 1", "lcdev plot set cellars 0",
                    "lcdev plot set citystyles mycity", "lcdev plot set factor 1.0"):
            con.command("lcdev at %s %s" % (PLOT, cmd))
        reply, _ = ask(con, "lcdev export jsoncheck -f")
        data = reply["data"]
        print("   export: ok %s, written %s, plots %s, parts %s, buildings %s"
              % (reply["ok"], data.get("written"), data.get("plots"),
                 data.get("parts"), data.get("buildings")))
        if reply["ok"] is not True or data.get("written") is not True:
            fail("an export of one built plot was not reported as written: %s"
                 % reply["failures"][:1])
        elif not data.get("parts") or not data.get("buildings"):
            fail("the export reply counts no parts or no buildings")
        elif not os.path.isdir(data.get("folder", "") if os.path.isabs(
                data.get("folder", "")) else os.path.join(SERVER,
                                                         data.get("folder", ""))):
            fail("the folder the export names does not exist: %s"
                 % data.get("folder"))

        # Two plots compiling to one file is refused, and says which file.
        con.command("lcdev at %s fill ~ ~ ~ ~15 ~5 ~15 minecraft:gold_block hollow"
                    % TWIN)
        for cmd in ("lcdev plot set name tower", "lcdev plot set floors 1",
                    "lcdev plot set cellars 0", "lcdev plot set citystyles mycity",
                    "lcdev plot set factor 1.0"):
            con.command("lcdev at %s %s" % (TWIN, cmd))
        reply, _ = ask(con, "lcdev export jsoncheck -f")
        errors = [f for f in reply["findings"] if f.get("severity") == "error"]
        print("   refused export: ok %s, written %s, %d error findings: %r"
              % (reply["ok"], reply["data"].get("written"), len(errors),
                 [f.get("message") for f in errors][:1]))
        if reply["ok"] is not False or reply["data"].get("written") is not False:
            fail("two plots with one name exported without a refusal")
        if not errors or not errors[0].get("file") or not errors[0].get("fix"):
            fail("the refused export carries no finding with a file and a fix")

        # ---------------------------------------------------------------- 8
        print("8. findings returns the load check's findings")
        reply, _ = ask(con, "lcdev findings")
        data = reply["data"]
        ours = [f for f in reply["findings"] if "twochar" in f.get("file", "")]
        print("   checked %s, %s files, %d findings, %d for the fixture: %r"
              % (data.get("checked"), data.get("files"), len(reply["findings"]),
                 len(ours), ours[:1]))
        if data.get("checked") is not True or not data.get("files"):
            fail("`findings` does not say the load check ran over any files")
        if not ours:
            fail("`findings` does not carry the warning for the two-character "
                 "palette entry")
        elif ours[0].get("severity") != "warn" or not ours[0].get("line", 0) > 1:
            fail("the finding for the fixture has no line or the wrong severity: %r"
                 % ours[0])
        elif ours[0].get("namespace") != "warned":
            fail("the finding does not say whose file it is: %r" % ours[0])
        # A caller with its own pack asks for its own. Lost Cities' files have a
        # finding of their own, which is what makes the second half a test.
        everyone = len(reply["findings"])
        mine, _ = ask(con, "lcdev findings warned")
        none, _ = ask(con, "lcdev findings nosuchpack")
        print("   %d in all, %d for `warned`, %d for a pack that is not there"
              % (everyone, len(mine["findings"]), len(none["findings"])))
        if not mine["findings"] or any(f.get("namespace") != "warned"
                                       for f in mine["findings"]):
            fail("`findings warned` is not the findings of that namespace alone")
        if none["findings"] or everyone <= len(mine["findings"]):
            fail("a namespace did not narrow the findings: %d in all, %d for a "
                 "pack that is not there" % (everyone, len(none["findings"])))

        # ---------------------------------------------------------------- 9
        print("9. a reply of any length arrives whole")
        # The reply to a plot that does not exist repeats the name three times and
        # the inner command once, so both lengths below can be hit exactly.
        def sized(names, tail):
            return "lcdev json lcdev at %s %s" % ("a" * names, "x" * tail)

        one = len(con.command(sized(1, 1)))

        def aimed(length):
            names = (length - one) // 3
            return sized(1 + names, 1 + (length - one) - 3 * names)

        # One character under a full packet's worth of 4096, the length at which a
        # client guessing the end of a reply from its size waits for more.
        try:
            with Rcon(port=25575, password="lcwiki", timeout=30) as quick:
                raw = quick.command(aimed(4050))
            print("   aimed at 4050 characters, got %d" % len(raw))
            if len(raw) != 4050:
                fail("the fixture is wrong: the reply meant to be 4050 characters "
                     "is %d" % len(raw))
            elif json.loads(raw)["ok"] is not False:
                fail("the 4050 character reply did not parse as the refusal it is")
        except (socket.timeout, OSError, ValueError) as e:
            fail("a reply of 4050 characters did not arrive whole: %r" % e)

        # Exactly a packet long once sent. The server has nothing to follow a full
        # packet with, so a client reading until a packet comes up short needs the
        # reply itself not to end there. Two lengths, because Forge ends each line
        # with a newline and a vanilla server does not, and either may be the one
        # that fills the packet.
        for length in (4095, 4096):
            with Rcon(port=25575, password="lcwiki") as bare:
                bare._send(2, aimed(length))
                bare.sock.settimeout(8)
                body, packets = "", 0
                try:
                    while True:
                        _, _, chunk = bare._recv()
                        body += chunk
                        packets += 1
                        if len(chunk) < 4096:
                            break
                except socket.timeout:
                    body = None
            if body is None:
                fail("a reply of %d characters filled its last packet and left a "
                     "client waiting for more" % length)
                continue
            print("   aimed at %d characters, got %d and %d sent, in %d packets"
                  % (length, len(body.strip()), len(body), packets))
            if len(body.strip()) != length:
                fail("the fixture is wrong: the reply meant to be %d characters "
                     "is %d" % (length, len(body.strip())))
            elif json.loads(body)["ok"] is not False:
                fail("the %d character reply did not parse as the refusal it is"
                     % length)

        # --------------------------------------------------------------- 10
        print("10. import reports what it placed")
        reply, _ = ask(con, "lcdev import lostcities:standard")
        data = reply["data"]
        said = {f["key"]: f.get("value") for f in reply["facts"] if "value" in f}
        print("   import: ok %s, world style %s, %s assets, %s plots, %s blocks, "
              "%d rows grown" % (reply["ok"], data.get("worldStyle"),
                                 data.get("assets"), data.get("plots"),
                                 data.get("blocks"), len(data.get("rowsGrown", {}))))
        if reply["ok"] is not True or data.get("worldStyle") != "lostcities:standard":
            fail("the import of the mod's own world style was not reported as done")
        elif not data.get("plots") or not data.get("blocks"):
            fail("the import reply counts no plots or no blocks")
        elif (str(data["plots"]) != said.get("plots filled")
              or str(data["blocks"]) != said.get("blocks placed")):
            fail("the import's numbers are not the ones its own lines give: %r"
                 % said)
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
print("json answers as data with nothing lost, at reaches a plot by name and "
      "loads it, and failures, exports, imports and load findings arrive as fields")
print("all checks passed")
