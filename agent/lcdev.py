#!/usr/bin/env python3
"""Drive a Lost Cities DevTool server from a command line.

    python lcdev.py --server <server folder> <verb> ...

    cmd <command ...>          run a command and print its JSON reply
    at <plot> <command ...>    the same, on a named workshop plot
    start | stop | status      the server itself
    install <pack>             put an exported pack where the next start generates it
    uninstall                  take it out again and put the Lost Cities config back
    verify <pack> [radius] [words]         install, restart, and report what generated
    survey <dimension> [radius] [words]    report what generates there as it stands

For a program, not a person: every verb prints one JSON object on standard output
and exits 0 when it worked and 1 when it did not.

It is a module as well: `lcdev.Server(folder, java)` has `start`, `stop`, `run`,
`install` and `uninstall`, each returning the object the verb prints and raising
`lcdev.Refused` where the verb would exit 1 with a reason of its own.

One file and no dependencies, so it can be copied beside a server on its own. The
server needs RCON on (`enable-rcon=true` and a password in `server.properties`),
which is where the port and password are read from.

`--server` can be left off when `LCDEV_SERVER` is set, and `--java` when Java 17
is the `java` on the path or `LCDEV_JAVA` names it. `--port` and `--rcon-port`
(`LCDEV_PORT`, `LCDEV_RCON_PORT`) give the server its ports: `start` writes them
into `server.properties`, so a second server on one machine needs no edit.

Why a restart is a verb here and not a command in the game: Lost Cities reads its
buildings when the server starts and never again, so a pack exported a moment ago
generates nothing until the next start.
"""
import glob
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import time

TEST_DIMENSION = "lostcities:lostcity"
START_SECONDS = 300
STOP_SECONDS = 180


class Refused(Exception):
    """Something this could not do, said in a sentence."""


# ----------------------------------------------------------------------- rcon

class Rcon:
    """A Source RCON client that reads a long reply to its end.

    The server sends a long reply 4096 characters to a packet and marks the last
    one in no way. So after a first packet that is full, a second request is sent
    that the server answers at once, and reading stops at that answer.
    """

    def __init__(self, port, password, timeout=600.0):
        # A login is answered at once. The long wait is for a command that
        # generates chunks, and something on the port that is not RCON would
        # otherwise be waited on for all of it.
        self.sock = socket.create_connection(("127.0.0.1", port), timeout=10)
        self.timeout = timeout
        self.id = 0
        try:
            sent = self.send(3, password)
            while True:
                pid, kind, _ = self.recv()
                if kind == 2 or pid == -1:
                    break
        except (OSError, Refused):
            self.close()
            raise
        if pid != sent:
            self.close()
            raise Refused("the server refused the RCON password")
        self.sock.settimeout(timeout)

    def close(self):
        try:
            self.sock.close()
        except OSError:
            pass

    def send(self, kind, body):
        self.id += 1
        payload = struct.pack("<ii", self.id, kind) + body.encode("utf8") + b"\x00\x00"
        self.sock.sendall(struct.pack("<i", len(payload)) + payload)
        return self.id

    def recv(self):
        (length,) = struct.unpack("<i", self.exactly(4))
        payload = self.exactly(length)
        pid, kind = struct.unpack("<ii", payload[:8])
        return pid, kind, payload[8:-2].decode("utf8", "replace")

    def exactly(self, n):
        out = b""
        while len(out) < n:
            chunk = self.sock.recv(n - len(out))
            if not chunk:
                raise Refused("the server closed the RCON connection")
            out += chunk
        return out

    def command(self, text):
        if len(text.encode("utf8")) > 1400:
            raise Refused("a command over RCON is at most 1400 bytes, and this is %d. "
                          "Put the commands in a file and run it with /lcdev script"
                          % len(text.encode("utf8")))
        self.send(2, text)
        _, _, body = self.recv()
        if len(body.encode("utf-16-le")) // 2 < 4096:
            return body.strip()
        marker = self.send(100, "")
        self.sock.settimeout(10)
        try:
            while True:
                pid, _, chunk = self.recv()
                if pid == marker:
                    break
                body += chunk
        except socket.timeout:
            pass
        finally:
            self.sock.settimeout(self.timeout)
        return body.strip()


# --------------------------------------------------------------------- server

class Server:
    def __init__(self, folder, java, port=None, rcon_port=None):
        self.folder = os.path.abspath(folder)
        self.java = java
        if not os.path.isfile(os.path.join(self.folder, "server.properties")):
            raise Refused("no server.properties in %s. Name the server's folder with "
                          "--server or LCDEV_SERVER" % self.folder)
        self.properties = {}
        for line in open(os.path.join(self.folder, "server.properties"),
                         encoding="utf-8", errors="replace"):
            if "=" in line and not line.startswith("#"):
                key, value = line.rstrip("\n").split("=", 1)
                self.properties[key.strip()] = value.strip()
        if self.properties.get("enable-rcon") != "true" or not self.properties.get(
                "rcon.password"):
            raise Refused("RCON is off. Set enable-rcon=true and rcon.password in "
                          "server.properties, then start the server")
        # A port named by the caller wins over the file, and `start` writes it
        # into the file: two servers on one machine both want 25565 and 25575,
        # and the RCON port has no other way in.
        self.port = int(rcon_port or self.properties.get("rcon.port", "25575"))
        self.game_port = int(port or self.properties.get("server-port", "25565"))
        self.world = os.path.join(self.folder, self.properties.get("level-name",
                                                                    "world"))
        self.config = os.path.join(self.folder, "config")
        self.exports = os.path.join(self.config, "lostcitiesdevtool", "exports")

    def connect(self):
        con = Rcon(self.port, self.properties["rcon.password"])
        # A port and a password are all RCON asks for, and two servers on one
        # machine often share both. The world's lock is what only this one holds,
        # and without it a command, or a stop, goes to somebody else's server.
        if not self.locked():
            con.close()
            raise Refused("a server answers RCON on port %d and does not hold the "
                          "world at %s, so it is another server with this one's "
                          "RCON port and password. Nothing was sent to it. Give "
                          "this server its own rcon.port in server.properties"
                          % (self.port, self.world))
        return con

    def running(self):
        try:
            self.connect().close()
            return True
        except (OSError, Refused):
            return False

    def run(self, command):
        """One command under `lcdev json`, as the object it answers with."""
        con = self.connect()
        try:
            raw = con.command("lcdev json " + command)
        finally:
            con.close()
        try:
            return json.loads(raw)
        except ValueError:
            # Measured: a command that throws an Error inside the server comes back
            # as "Error executing: ... (java.lang.StackOverflowError)".
            raise Refused("the server did not answer in JSON: %s. Either the "
                          "command threw inside the server, or the DevTool on it "
                          "is missing or older than `lcdev json`" % raw[:200])

    def start(self):
        if self.running():
            return {"ok": True, "started": False, "running": True}
        if self.locked():
            raise Refused("a server holds this world and does not answer RCON, so "
                          "it is still starting or stopping. Try again in a moment")
        for name, port in (("game", self.game_port), ("RCON", self.port)):
            held = self.held(port)
            if held:
                raise Refused("port %d, this server's %s port, is held by another "
                              "program (%s), so a server started now could not "
                              "open it. Stop that program, or change the port in "
                              "server.properties" % (port, name, held))
        args = sorted(glob.glob(os.path.join(
            self.folder, "libraries", "net", "minecraftforge", "forge", "*",
            "win_args.txt" if os.name == "nt" else "unix_args.txt")))
        if not args:
            raise Refused("no Forge launch arguments under libraries/ in %s, so this "
                          "is not an installed Forge server" % self.folder)
        self.write_ports()
        os.makedirs(os.path.join(self.folder, "logs"), exist_ok=True)
        console = os.path.join(self.folder, "logs", "lcdev-console.log")
        log = open(console, "w", encoding="utf-8")
        flags = 0
        if os.name == "nt":
            flags = subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.DETACHED_PROCESS
        try:
            proc = subprocess.Popen(
                [self.java, "@user_jvm_args.txt",
                 "@" + os.path.relpath(args[-1], self.folder), "nogui"],
                cwd=self.folder, stdin=subprocess.DEVNULL, stdout=log,
                stderr=subprocess.STDOUT, creationflags=flags)
        except OSError as e:
            raise Refused("could not run %s: %s. Name a Java 17 with --java or "
                          "LCDEV_JAVA" % (self.java, e))
        finally:
            log.close()
        self.proc = proc
        deadline = time.time() + START_SECONDS
        while time.time() < deadline:
            if proc.poll() is not None:
                raise Refused("the server stopped while starting, exit code %s%s. "
                              "Its output is in logs/lcdev-console.log"
                              % (proc.returncode, self.why_stopped(console)))
            said = self.console(console)
            # Only once this server's own output says it opened RCON. While it
            # loads it holds the world and answers nothing, and another server
            # answering on its RCON port in that time would pass for it.
            if "RCON running on" in said and self.running():
                return {"ok": True, "started": True, "running": True,
                        "port": self.game_port, "rconPort": self.port,
                        "seconds": round(START_SECONDS - (deadline - time.time()))}
            if "Unable to initialise RCON" in said:
                # The server is up and nothing can reach it, this included. It is
                # this one's own process, started a moment ago, so it is ended.
                proc.kill()
                proc.wait()
                raise Refused("port %d, this server's RCON port, was taken by "
                              "another program after this looked and before the "
                              "server opened it. The server was started without "
                              "RCON and has been ended. Give it another port with "
                              "--rcon-port or LCDEV_RCON_PORT" % self.port)
            time.sleep(2)
        raise Refused("the server did not answer RCON within %d seconds. Its output "
                      "is in logs/lcdev-console.log" % START_SECONDS)

    @staticmethod
    def console(path):
        try:
            return open(path, encoding="utf-8", errors="replace").read()
        except OSError:
            return ""

    def why_stopped(self, path):
        """What the server's own output says ended it, as the end of a sentence.

        Reported from two servers on one machine: the other one restarted between
        this looking at the port and the server opening it, and the reply was an
        exit code of 0 with the reason three screens up a log.
        """
        text = self.console(path)
        if "FAILED TO BIND TO PORT" in text:
            return (": it could not open port %d, its game port, which another "
                    "program took after this looked. Give it another port with "
                    "--port or LCDEV_PORT" % self.game_port)
        if "session.lock" in text or "already locked" in text:
            return ": another server holds its world"
        for line in reversed(text.splitlines()):
            if "ERROR" in line or "FATAL" in line or "Exception" in line:
                return ": " + line.strip()[:240]
        return ""

    def write_ports(self):
        """Put the ports this was given into server.properties, the others kept."""
        wanted = {"server-port": str(self.game_port), "rcon.port": str(self.port)}
        if all(self.properties.get(k, d) == v for (k, v), d in zip(
                wanted.items(), ("25565", "25575"))):
            return
        path = os.path.join(self.folder, "server.properties")
        lines = open(path, encoding="utf-8", errors="replace").read().split("\n")
        for key, value in wanted.items():
            for i, line in enumerate(lines):
                if line.split("=", 1)[0].strip() == key:
                    lines[i] = "%s=%s" % (key, value)
                    break
            else:
                lines.insert(len(lines) - (lines[-1] == ""), "%s=%s" % (key, value))
            self.properties[key] = value
        with open(path, "w", encoding="utf-8", newline="\n") as out:
            out.write("\n".join(lines))

    def stop(self):
        if not self.running():
            return {"ok": True, "stopped": False, "running": False}
        con = self.connect()
        try:
            time.sleep(5)   # a stop during a chunk load can hang the shutdown
            con.send(2, "stop")
        finally:
            con.close()
        deadline = time.time() + STOP_SECONDS
        while time.time() < deadline:
            if not self.running() and not self.locked():
                return {"ok": True, "stopped": True, "running": False}
            time.sleep(2)
        raise Refused("the server did not stop within %d seconds" % STOP_SECONDS)

    @staticmethod
    def held(port):
        """Why a port cannot be opened, or None when it can.

        A server whose game port is taken dies at startup with nothing but an exit
        code, 14 seconds in when measured. One whose RCON port is taken starts and
        can never be reached. Opening the port first finds either out at once.
        Measured on Windows against a running Forge server: the attempt fails with
        error 10013 on both the game port and the RCON port.
        """
        probe = socket.socket()
        try:
            if os.name != "nt":
                # Without this a port just let go counts as held for a minute.
                probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            probe.bind(("0.0.0.0", port))
            return None
        except OSError as e:
            return e.strerror or str(e)
        finally:
            probe.close()

    def locked(self):
        """Whether a server still holds the world.

        RCON stops answering well before a server has finished saving and exited,
        and a second server started in that gap finds the world locked and dies.
        The lock the game itself takes on `session.lock` is the one sign that is
        true until the process is gone, so this tries to take it and lets go.
        """
        lock = os.path.join(self.world, "session.lock")
        if not os.path.isfile(lock):
            return False
        try:
            with open(lock, "r+b") as held:
                if os.name == "nt":
                    import msvcrt
                    msvcrt.locking(held.fileno(), msvcrt.LK_NBLCK, 1)
                    msvcrt.locking(held.fileno(), msvcrt.LK_UNLCK, 1)
                else:
                    import fcntl
                    fcntl.lockf(held, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    fcntl.lockf(held, fcntl.LOCK_UN)
            return False
        except OSError:
            return True

    # ----------------------------------------------------------- install a pack

    def install(self, pack):
        """Make the next start generate `pack` in the test dimension.

        Three things, each of which Lost Cities needs and none of which a running
        server can be given: the pack among the world's datapacks, its profile
        among the profiles, and the test dimension pointed at that profile. The
        test city generated before is moved aside, since chunks that already exist
        are never generated again.
        """
        if self.running() or self.locked():
            raise Refused("the server is running. Stop it first: a pack is read "
                          "when the server starts")
        source = os.path.join(self.exports, pack)
        profile = os.path.join(source, "profile", pack + ".json")
        if not os.path.isdir(os.path.join(source, "data")):
            raise Refused("no exported pack at %s. /lcdev export %s writes one"
                          % (source, pack))
        if not os.path.isfile(profile):
            raise Refused("the pack has no profile at %s. A pack exported with "
                          "`plot` is a fragment and generates nothing alone"
                          % profile)
        target = os.path.join(self.world, "datapacks", pack)
        if os.path.isdir(target):
            shutil.rmtree(target)
        os.makedirs(target)
        shutil.copytree(os.path.join(source, "data"), os.path.join(target, "data"))
        shutil.copy(os.path.join(source, "pack.mcmeta"), target)

        lost = os.path.join(self.config, "lostcities")
        os.makedirs(os.path.join(lost, "profiles"), exist_ok=True)
        shutil.copy(profile, os.path.join(lost, "profiles"))
        toml = os.path.join(lost, "common.toml")
        kept = toml + ".lcdev-backup"
        if not os.path.exists(kept):
            if os.path.isfile(toml):
                shutil.copy(toml, kept)
            else:
                open(kept, "w").close()
        write_mapping(toml, '%s=%s' % (TEST_DIMENSION, pack))

        moved = None
        city = os.path.join(self.world, "dimensions", *TEST_DIMENSION.split(":"))
        if os.path.isdir(city):
            moved = city + ".lcdev-old"
            if os.path.isdir(moved):
                shutil.rmtree(moved)
            os.rename(city, moved)
        namespaces = sorted(n for n in os.listdir(os.path.join(source, "data"))
                            if os.path.isdir(os.path.join(source, "data", n,
                                                          "lostcities")))
        return {"ok": True, "pack": pack, "datapack": target,
                "dimension": TEST_DIMENSION, "namespaces": namespaces,
                "oldCityMovedTo": moved}

    def uninstall(self):
        if self.running() or self.locked():
            raise Refused("the server is running. Stop it first")
        lost = os.path.join(self.config, "lostcities")
        toml = os.path.join(lost, "common.toml")
        kept = toml + ".lcdev-backup"
        if not os.path.exists(kept):
            return {"ok": True, "restored": False}
        if os.path.getsize(kept) == 0:
            if os.path.isfile(toml):
                os.remove(toml)
        else:
            shutil.copy(kept, toml)
        os.remove(kept)
        return {"ok": True, "restored": True}


def write_mapping(toml, mapping):
    """Set `dimensionsWithProfiles` under `[profiles]`, leaving every other line."""
    line = '\tdimensionsWithProfiles = ["%s"]' % mapping
    lines = open(toml, encoding="utf-8").read().split("\n") if os.path.isfile(
        toml) else []
    for i, existing in enumerate(lines):
        if existing.strip().startswith("dimensionsWithProfiles"):
            lines[i] = line
            break
    else:
        for i, existing in enumerate(lines):
            if existing.strip() == "[profiles]":
                lines.insert(i + 1, line)
                break
        else:
            lines += ["[profiles]", line]
    with open(toml, "w", encoding="utf-8", newline="\n") as out:
        out.write("\n".join(lines).rstrip("\n") + "\n")


# ----------------------------------------------------------------------- verbs

def main(argv):
    args = list(argv)
    server = os.environ.get("LCDEV_SERVER")
    java = os.environ.get("LCDEV_JAVA", "java")
    ports = {"--port": os.environ.get("LCDEV_PORT"),
             "--rcon-port": os.environ.get("LCDEV_RCON_PORT")}
    while args and args[0] in ("--server", "--java", "--port", "--rcon-port"):
        if len(args) < 2:
            raise Refused("%s takes a value" % args[0])
        if args[0] == "--server":
            server = args[1]
        elif args[0] == "--java":
            java = args[1]
        else:
            ports[args[0]] = args[1]
        args = args[2:]
    for name, value in ports.items():
        if value is not None and not (value.isdigit() and 0 < int(value) < 65536):
            raise Refused("%s takes a port number, and was given %s" % (name, value))
    if not args:
        raise Refused("no verb. One of: cmd, at, start, stop, status, install, "
                      "uninstall, verify, survey")
    if not server:
        raise Refused("no server. Name its folder with --server or LCDEV_SERVER")
    verb, rest = args[0], args[1:]
    s = Server(server, java, ports["--port"], ports["--rcon-port"])

    if verb == "cmd" and rest:
        return s.run(" ".join(rest))
    if verb == "at" and len(rest) >= 2:
        return s.run("lcdev at %s %s" % (rest[0], " ".join(rest[1:])))
    if verb == "status":
        return {"ok": True, "running": s.running()}
    if verb == "start":
        return s.start()
    if verb == "stop":
        return s.stop()
    if verb == "install" and len(rest) == 1:
        return s.install(rest[0])
    if verb == "uninstall":
        return s.uninstall()
    if verb == "verify" and rest:
        s.stop()
        installed = s.install(rest[0])
        s.start()
        radius = rest[1] if len(rest) > 1 else "8"
        reply = s.run("execute in %s run lcdev verify %s %s" % (
            TEST_DIMENSION, radius, " ".join(installed["namespaces"] + rest[2:])))
        reply["installed"] = installed
        return reply
    if verb == "survey" and rest:
        # A pack this did not install: written by another program, or in a
        # dimension of its own. Nothing is stopped, copied or restarted.
        radius = rest[1] if len(rest) > 1 else "8"
        return s.run("execute in %s run lcdev verify %s %s" % (
            rest[0], radius, " ".join(rest[2:])))
    raise Refused("`%s` with %d arguments is not a verb this has. Run it with no "
                  "arguments for the list" % (verb, len(rest)))


if __name__ == "__main__":
    try:
        answer = main(sys.argv[1:])
    except Refused as e:
        answer = {"ok": False, "failures": [{"subject": str(e)}]}
    except OSError as e:
        answer = {"ok": False, "failures": [{"subject": "%s: %s" % (
            type(e).__name__, e)}]}
    sys.stdout.write(json.dumps(answer) + "\n")
    raise SystemExit(0 if answer.get("ok") else 1)
