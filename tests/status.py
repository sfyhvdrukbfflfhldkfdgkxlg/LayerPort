"""Vanilla server-list status and ping against a loopback test instance. No login or account data."""
import json
import socket
import struct
import time


def varint(value):
    out = bytearray()
    while value > 127:
        out.append(128 | (value & 127))
        value >>= 7
    out.append(value)
    return bytes(out)


def read_v(stream):
    n = 0
    for bit in range(0, 35, 7):
        raw = stream.read(1)
        if not raw:
            raise ConnectionError("Server closed the local status connection")
        n |= (raw[0] & 127) << bit
        if raw[0] < 128:
            return n
    raise ValueError("Invalid VarInt")


def status(port):
    host = b"127.0.0.1"
    with socket.create_connection((host.decode(), port), timeout=5) as sock, sock.makefile("rb") as stream:
        packet = b"\x00" + varint(767) + varint(len(host)) + host + struct.pack(">H", port) + b"\x01"
        sock.sendall(varint(len(packet)) + packet + b"\x01\x00")
        size = read_v(stream)
        if size > 1_048_576 or read_v(stream) != 0:
            raise ValueError("Invalid server status packet")
        length = read_v(stream)
        if length >= size:
            raise ValueError("Invalid server status length")
        data = json.loads(stream.read(length).decode("utf-8"))
        stamp = struct.pack(">q", time.monotonic_ns())
        start = time.perf_counter_ns()
        sock.sendall(b"\x09\x01" + stamp)
        if read_v(stream) != 9 or read_v(stream) != 1 or stream.read(8) != stamp:
            raise ValueError("Ping payload mismatch")
        ms = round((time.perf_counter_ns() - start) / 1e6, 3)
        return {"version": data["version"], "players": data["players"]["online"], "ping_ms": ms}


def probe(s, version, boot):
    import server
    server.write_marker(s, version, boot)
    check(s, version, boot)


def check(s, version, boot):
    props = dict(row.split("=", 1) for row in (s.path / "server.properties").read_text(
        encoding="latin-1").splitlines() if "=" in row and not row.startswith("#"))
    data = status(int(props["server-port"]))
    if data["players"] != 0 or version not in data["version"]["name"]:
        raise AssertionError(data)
    s.command("say LP_LOOPBACK_" + str(data["version"]["protocol"]), r"\[Server\].*LP_LOOPBACK_")
    (s.path / f"status-{boot}.json").write_text(json.dumps(data, indent=2))
