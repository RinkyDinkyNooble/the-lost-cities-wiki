"""Minimal Source RCON client. No dependencies.

Minecraft answers a command with the same text a console operator would see, so
this is a synchronous request/response channel into a running server.
"""
import os
import socket
import struct
import time

SERVERDATA_AUTH = 3
SERVERDATA_EXECCOMMAND = 2
SERVERDATA_RESPONSE_VALUE = 0
# Not a request type the server knows, which is the point: it answers "Unknown
# request" immediately, in order, and that answer ends the reply before it.
SERVERDATA_MARKER = 100
# What the server puts in one packet of a long reply, in characters.
FRAGMENT = 4096
# How long the marker's answer gets. It is local and immediate when it comes at all.
MARKER_SECONDS = 10

# How long a chunk load gets to finish before a stop. On NeoForge 21.0.167 and 21.1.253,
# with no mods at all, a stop while a chunk is being re-forced as it unloads never returns:
# vanilla's shutdown loop waits on a generation count that nothing will release. 21.11.45
# does not.
STOP_SETTLE_SECONDS = 5


class RconError(Exception):
    pass


class Rcon:
    def __init__(self, host="127.0.0.1", port=25575, password="lcwiki", timeout=600.0):
        # LCRIG_RCON_PORT moves every check at once, for a rig whose usual port is taken.
        port = int(os.environ.get("LCRIG_RCON_PORT", port))
        self.addr = (host, port)
        self.password = password
        self.timeout = timeout
        self.sock = None
        self._id = 0

    def __enter__(self):
        self.connect()
        return self

    def __exit__(self, *_):
        self.close()

    def connect(self) -> None:
        self.sock = socket.create_connection(self.addr, timeout=self.timeout)
        self.sock.settimeout(self.timeout)
        rid = self._send(SERVERDATA_AUTH, self.password)
        # The server replies to an auth packet twice; the id is -1 on failure.
        while True:
            pid, ptype, _ = self._recv()
            if ptype == 2 or pid == -1:
                break
        if pid == -1:
            raise RconError("rcon auth rejected")
        assert pid == rid

    def close(self) -> None:
        if self.sock:
            try:
                self.sock.close()
            finally:
                self.sock = None

    def command(self, text: str) -> str:
        """Run one command and return the server's reply as plain text."""
        if text.strip() == "stop":
            time.sleep(STOP_SETTLE_SECONDS)
        self._send(SERVERDATA_EXECCOMMAND, text)
        _, _, body = self._recv()
        # Counted as the server counts, in UTF-16 units, or a packet holding a
        # character outside the basic plane reads as short and the rest is lost.
        if text.strip() == "stop" or len(body.encode("utf-16-le")) // 2 < FRAGMENT:
            return body.strip()
        # A long reply arrives 4096 characters to a packet and nothing marks the
        # last one. Guessing from its length waits for ever on a reply whose last
        # packet happens to be nearly full, so ask a second question the server
        # answers at once and read until that answer arrives.
        #
        # Sent only now, after the first packet of the reply: the server reads one
        # request per read of its socket and drops the connection if two arrive
        # together.
        marker = self._send(SERVERDATA_MARKER, "")
        self.sock.settimeout(MARKER_SECONDS)
        try:
            while True:
                pid, _, chunk = self._recv()
                if pid == marker:
                    break
                body += chunk
        except socket.timeout:
            # A server that does not answer the marker has still sent the reply.
            pass
        finally:
            self.sock.settimeout(self.timeout)
        return body.strip()

    def _send(self, ptype: int, body: str) -> int:
        self._id += 1
        payload = struct.pack("<ii", self._id, ptype) + body.encode("utf8") + b"\x00\x00"
        self.sock.sendall(struct.pack("<i", len(payload)) + payload)
        return self._id

    def _recv(self):
        raw = self._read_exact(4)
        (length,) = struct.unpack("<i", raw)
        payload = self._read_exact(length)
        pid, ptype = struct.unpack("<ii", payload[:8])
        return pid, ptype, payload[8:-2].decode("utf8", "replace")

    def _read_exact(self, n: int) -> bytes:
        buf = b""
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise RconError("rcon connection closed")
            buf += chunk
        return buf
