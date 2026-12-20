"""Repeatable local-only integration runner. Supply --accept-eula only after accepting the Minecraft EULA."""
import argparse
import hashlib
import gzip
import struct
import json
import os
from pathlib import Path
import queue
import re
import shutil
import socket
import subprocess
import threading
import time

ROOT = Path(__file__).resolve().parents[1]
VERSION = (ROOT/"VERSION").read_text(encoding="ascii").strip()
LOADER = ROOT/"dist"/f"layerport-{VERSION}.jar"
GAMES = json.loads((ROOT / "src/main/resources/games.json").read_bytes())


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def vm(v):
    major = GAMES[v]["java"]
    home = os.getenv("JAVA" + str(major) + "_HOME")
    return str(Path(home) / "bin/java") if home else "java"


def java_runtime(version,executable=None):
    """Check the executable actually selected, including the PATH fallback."""
    executable = executable or vm(version)
    expected = GAMES[version]["java"]
    info = subprocess.run([executable, "-Duser.language=en", "-XshowSettings:properties", "-version"],
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30, check=True)
    match = re.search(rb"(?m)^\s*java\.version = ([^\s]+)", info.stdout)
    if not match:
        raise ValueError(f"Unable to identify Java for {version} using {executable}")
    release = match[1].decode("ascii")
    major = re.match(r"(?:1\.)?(\d+)", release)
    if not major or int(major[1]) != expected:
        raise ValueError(f"{version} needs Java {expected} for this test, found {release}. Set JAVA{expected}_HOME")
    return release


def make_world(path, version, mods, accept, natural=False):
    if not accept:
        raise ValueError("Read https://www.minecraft.net/eula before explicitly authorizing --accept-eula")
    path.mkdir(parents=True, exist_ok=False)
    (path / "mods").mkdir()
    (path / "eula.txt").write_text("eula=true\n", encoding="ascii")
    if version == "1.7.10":
        for file in ("whitelist", "ops", "banned-ips", "banned-players"):
            (path / (file + ".json")).write_text("[]", encoding="ascii")
    port = free_port()
    props = ["server-ip=127.0.0.1", f"server-port={port}", "online-mode=true",
             "enable-query=false", "enable-rcon=false", "enable-status=true",
             "motd=LayerPort integration", "level-name=world", "level-seed=314159265",
             "view-distance=3", "simulation-distance=3", "spawn-protection=0", "max-players=2",
             "max-tick-time=120000", "level-type=" + ("minecraft:flat" if version in ("1.19.2","1.20.1","1.21.1","26.1.2","26.4") else "flat")]
    if natural:
        props.pop()
    elif version in ("1.16.5", "1.18.2"):
        props[-1] = "level-type=default"
    elif version not in ("1.7.10", "1.12.2"):
        settings = {"biome": "minecraft:plains", "features": False, "lakes": False,
                    "layers": [{"block": "minecraft:bedrock", "height": 1},
                               {"block": "minecraft:dirt", "height": 2},
                               {"block": "minecraft:grass_block", "height": 1}]}
        props.append("generator-settings=" + json.dumps(settings, separators=(",", ":")))
    # 26.4 pauses game logic after 60s without players by default. These
    # loopback-only simulation worlds deliberately run without logged-in users.
    if version in ("26.1.2","26.4"):
        props.append("pause-when-empty-seconds=-1")
    if os.name=="nt" and version in ("26.1.2","26.4"):
        props.append("use-native-transport=false")
    (path / "server.properties").write_text("\n".join(props) + "\n", encoding="ascii")
    for jar in mods:
        shutil.copyfile(jar, path / "mods" / jar.name)
    return port


class Server:
    def __init__(self, path, command, name, timeout):
        self.path = path
        self.name = name
        self.events = queue.Queue()
        self.start = time.monotonic()
        self.timeout = timeout
        self.lines = []
        self.ready = None
        self.process = subprocess.Popen(command, cwd=path, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, bufsize=0)
        self.thread = threading.Thread(target=self.collect, daemon=True)
        self.thread.start()

    def collect(self):
        with (self.path / f"{self.name}.log").open("w", encoding="utf-8") as log:
            for data in iter(self.process.stdout.readline, b""):
                line = data.decode("utf-8", errors="replace").rstrip()
                self.lines.append(line)
                log.write(line + "\n")
                log.flush()
                self.events.put(line)
        self.events.put(None)

    def await_line(self, regex, timeout=None):
        deadline = time.monotonic() + (timeout or self.timeout)
        while True:
            try:
                line = self.events.get(timeout=max(0.01, deadline - time.monotonic()))
            except queue.Empty:
                raise TimeoutError(f"{self.name}: missing {regex} | " + "\n".join(self.lines[-8:]))
            if line is None:
                raise RuntimeError(f"{self.name}: unexpected exit before {regex} | " + "\n".join(self.lines[-10:]))
            if "This crash report has been saved to:" in line:
                raise RuntimeError(f"{self.name}: crash report saved during {regex}")
            if line.startswith("net.minecraft.ReportedException: Exception generating new chunk"):
                raise RuntimeError(f"{self.name}: generation worker failed during {regex}")
            if re.search(regex, line, re.I):
                return line
            if "An unexpected error occurred trying to execute that command" in line:
                raise RuntimeError(f"{self.name}: command failed before {regex} | " + "\n".join(self.lines[-8:]))
            if time.monotonic() >= deadline:
                raise TimeoutError(f"{self.name}: missing {regex}")

    def command(self, cmd, regex=None, timeout=None):
        # A full region flush can exceed the short command timeout on slow
        # storage. Still require the completion message before issuing work.
        if timeout is None:
            timeout = 150 if cmd in ("save-all", "save-all flush") else 20
        self.process.stdin.write((cmd + "\n").encode("utf-8"))
        self.process.stdin.flush()
        if regex:
            return self.await_line(regex, timeout)

    def __enter__(self):
        try:
            self.await_line(r"Done \([^)]*\)!|Done \[[^]]*\]!")
            self.ready = round(time.monotonic() - self.start, 3)
            return self
        except BaseException:
            self.close()
            raise

    def close(self):
        if self.process.poll() is None:
            try:
                self.command("stop")
            except OSError:
                # Windows can close the stdin pipe just before process termination.
                self.process.wait(timeout=10)
            try:
                self.process.wait(timeout=150)
            except subprocess.TimeoutExpired:
                self.process.terminate()
                self.process.wait(timeout=10)
                raise
        self.thread.join(timeout=5)
        self.process.stdout.close()
        self.process.stdin.close()

    def __exit__(self, exc, val, tb):
        self.close()
        if exc is None:
            if self.process.returncode != 0:
                raise RuntimeError(f"Exit {self.process.returncode}")
            if not any("Stopping server" in line for line in self.lines):
                raise AssertionError("Missing server shutdown marker")
            if not (self.path / "world/level.dat").is_file():
                raise AssertionError("Missing world/level.dat")


def launch(version, jar, cache, extra=()):
    cmd = [vm(version), "-Xms256m", "-Xmx1300m", "-XX:ActiveProcessorCount=2",
           "-Duser.language=en", "-Duser.country=US", "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true",
           "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
           f"-Dlayerport.cache={cache}", *extra, "-jar", str(jar), "server", "--target", version, "--", "nogui"]
    return cmd


def write_marker(server, version, boot, *, loaded=False):
    if version in ("1.7.10", "1.12.2"):
        # Flat legacy worlds use a 0..255 build range.
        server.command("save-all", "Saved the (game|world)")
        data = gzip.decompress((server.path / "world/level.dat").read_bytes())
        x, z = (struct.unpack_from(">i", data, data.index(b"\x03\x00\x06Spawn"+axis)+9)[0] for axis in (b"X", b"Z"))
        if not boot:
            server.command(f"setblock {x} 70 {z} minecraft:gold_block", r"Block placed|successfully placed|block.*changed")
        server.command(f"testforblock {x} 70 {z} minecraft:gold_block", r"successfully found|is at|matches|found the block")
    else:
        if not boot:
            if not loaded:
                server.command("forceload add 0 0", "Marked|forced|force loaded|already.*loaded",90)
                time.sleep(1)
            server.command("setblock 0 70 0 minecraft:gold_block", r"Changed the block|Successfully filled")
        server.command("execute if block 0 70 0 minecraft:gold_block run say LP_PERSISTED", r"\[Server\].*LP_PERSISTED")
    server.command("save-all" if version in ("1.7.10", "1.12.2") else "save-all flush", "Saved the (game|world)")


def trial(path, version, loader, cache, mods, accept, boots=2, timeout=180, probe=write_marker, natural=False,
          neo_api=False, offline=False, native=None):
    if boots < 1 or (neo_api and version != "1.21.1"):
        raise ValueError("Invalid trial configuration")
    release = java_runtime(version)
    if native is None:
        port = make_world(path, version, mods, accept, natural)
        command = launch(version, loader, cache)
        if probe.__module__ in ("gearwork","inferno") or (probe.__module__=="crafter_grid" and len(mods)>10) or (version in ("26.1.2","26.4") and (len(mods)>=9 or
                any("AdditionalStructures" in p.name for p in mods))):
            command[command.index("-Xmx1300m")]="-Xmx2150m"
        if probe.__module__=="endurance" and probe.__name__ in ("pack","transfer"):
            command[command.index("-Xmx1300m")]="-Xmx2400m"
        if neo_api:
            command[command.index("--"):command.index("--")] = ["--neo-api","auto"]
        if offline:
            command.insert(command.index("--"),"--offline")
        runtime = "layerport121" if "--neo-api" in command else "layerport"
    else:
        import benchmark
        if version not in ("1.20.1","1.21.1","26.4") or neo_api:
            raise ValueError("Native comparator needs a matching Forge or NeoForge installation")
        runtime = {"1.20.1":"forge","1.21.1":"neo","26.4":"neo26"}[version]
        port,command = benchmark.prepare(path,version,native,runtime,loader,cache,mods,accept,natural)
    if probe.__module__=="towns" and probe.__name__=="changed":
        import towns
        towns.configure(path)
    record = {"target": version, "java": GAMES[version]["java"], "java_release":release, "runtime":runtime,
              "mods": {p.name: sha(p) for p in mods}, "port": port, "runs": [],
              "probe": probe.__module__+"."+probe.__name__, "natural": natural}
    if native is None:
        record["loader_sha256"]=sha(loader)
    try:
        for i in range(boots):
            if native is None and sha(loader)!=record["loader_sha256"]:
                raise ValueError("Loader changed during the trial")
            argv = command.copy()
            if probe.__module__=="rail_motion":
                argv.insert(1, "-Dlayerport.testRailMotion=true")
            if probe.__module__ == "mending":
                argv.insert(1, "-Dlayerport.isolatedMending=true")
            if probe.__module__=="extrusion" and probe.__name__=="packets":
                argv.insert(1,"-Dlayerport.isolatedExtrusion=true")
                if any(p.name=="create_power_loader-2.0.3-mc1.20.1.jar" for p in mods):
                    argv.insert(1,"-Dlayerport.testPowerRecipes=true")
                if any(p.name=="createaddition-1.20.1-1.3.3.jar" for p in mods):
                    argv.insert(1,"-Dlayerport.testElectricalRecipes=true")
                if any(p.name.startswith("createendertransmission-2.1.1-1.20.1") for p in mods):
                    argv.insert(1,"-Dlayerport.testTransmitterRecipes="+("false" if i else "true"))
                    if i:
                        cfg=path/"config/createendertransmission-server.toml"
                        data=cfg.read_text(encoding="utf-8")
                        if data.count("chunkLoader = true")!=1:
                            raise AssertionError("Unexpected chunk loader config")
                        cfg.write_text(data.replace("chunkLoader = true","chunkLoader = false"),encoding="utf-8")
            if version == "1.21.1" and probe.__module__ == "endurance":
                argv.insert(1, f"-Xlog:gc=info:file=gc-{i}.log:uptime,level,tags:filecount=1,filesize=32M")
            with Server(path, argv, f"boot-{i}", timeout) as server:
                probe(server, version, i)
            if version=="1.21.1" and probe.__module__=="chunky" and len(mods)==1:
                if any("Could not clear Chunky job" in line or "Interrupted clearing Chunky job" in line
                       for line in server.lines):
                    raise AssertionError("Chunky job left its temporary directory")
                if i and (not any(re.search(r"Chunky shutdown loadTicks=\d+ acquired=([1-9]\d*) released=\1\b",line)
                                  for line in server.lines) or
                          any(line.startswith("java.util.concurrent.ExecutionException:") for line in server.lines)):
                    raise AssertionError("Chunky shutdown with pending work failed")
            if probe.__module__=="editor" and version in ("1.7.10","1.12.2"):
                import editor
                editor.after_stop(path,i)
            if probe.__module__=="extrusion" and probe.__name__!="packets":
                import extrusion
                extrusion.stored(path,version,i)
            if probe.__module__=="drive":
                import drive
                drive.stored(path,version,i)
            if probe.__module__=="feedback":
                import feedback
                feedback.stored(path,version,i)
            if probe.__module__=="connected":
                import connected
                connected.stored(path,version,i)
            if probe.__module__=="rail_motion":
                import rail_motion
                rail_motion.stored(path,version,i)
            if probe.__module__=="power_loader":
                import power_loader
                power_loader.stored(path,version,i)
            if probe.__module__=="burner":
                import burner
                burner.stored(path,version,i)
            if probe.__module__=="electrical":
                import electrical
                electrical.stored(path,version,i)
            if probe.__module__=="loader_grid":
                import loader_grid
                loader_grid.stored(path,version,i)
            if probe.__module__=="crafter_grid":
                import crafter_grid
                crafter_grid.stored(path,version,i)
            if probe.__module__=="crafts":
                import crafts
                crafts.stored(path,version,i)
            observation = path/f"orbs-{i}.json"
            if observation.is_file() and version not in ("1.7.10","1.12.2","1.16.5"):
                import orbs
                live=json.loads(observation.read_bytes())
                live["disk"]=orbs.saved(path,live["modded"])
                if live["values"]!=live["disk"]["values"]:
                    raise AssertionError("Live and saved experience differ")
                observation.write_text(json.dumps(live,indent=2),encoding="ascii")
            if version in ("1.20.1","1.21.1"):
                if (probe.__module__=="transmission" and probe.__name__!="chunks") or (probe.__module__=="gearwork" and probe.__name__=="probe") or \
                        probe.__module__=="fabric_rules" and probe.__name__=="coupled":
                    import transmission
                    output=path/f"transmission-{i}.json"
                    observed=json.loads(output.read_bytes())
                    observed["disk"]=transmission.stored(path,i,version)
                    output.write_text(json.dumps(observed,indent=2),encoding="ascii")
            if version == "1.21.1":
                import persistence
                stored = persistence.check(path,i)
                if stored is not None:
                    (path/f"storage-{i}.json").write_text(json.dumps(stored,indent=2),encoding="utf-8")
            record["runs"].append({"ready_s": server.ready, "total_s": round(time.monotonic()-server.start, 3),
                                   "exit": server.process.returncode,
                                   "errors": [s for s in server.lines if re.search(r'/(?:ERROR|FATAL)\]|^\d{4}-\d\d-\d\d .* ERROR |^Exception in thread "|An unexpected error occurred trying to execute|Failed to reload', s)],
                                   "level_sha256": sha(path / "world/level.dat")})
        record["status"] = "passed" if not any(run["errors"] for run in record["runs"]) else "inspect"
    except Exception as e:
        record.update(status="failed", reason=str(e))
    (path / "trial.json").write_text(json.dumps(record, indent=2), encoding="utf-8")
    print(version, path.name, record["status"], [r["ready_s"] for r in record["runs"]],
          record.get("reason", "")[:600], flush=True)
    return record


def cli():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--accept-eula", action="store_true", required=True)
    parser.add_argument("--cache", type=Path, default=ROOT / ".build/game-cache")
    parser.add_argument("--lab", required=True, type=Path)
    parser.add_argument("--loader", type=Path, default=LOADER)
    parser.add_argument("--mod", type=Path, action="append", default=[])
    parser.add_argument("--boots", type=int, default=2)
    parser.add_argument("versions", nargs="+", choices=list(GAMES))
    a = parser.parse_args()
    if a.boots < 1:
        parser.error("--boots must be positive")
    a.lab.mkdir(parents=True, exist_ok=True)
    results = [trial(a.lab.resolve() / v, v, a.loader.resolve(), a.cache.resolve(), a.mod, a.accept_eula, a.boots)
               for v in a.versions]
    raise SystemExit(0 if all(r["status"] == "passed" for r in results) else 1)


if __name__ == "__main__":
    cli()
