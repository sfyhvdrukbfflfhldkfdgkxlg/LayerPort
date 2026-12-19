#!/usr/bin/env python3
"""Reproducible, locked JDK-only build. No Gradle daemon or game installation required."""
import argparse
import concurrent.futures
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent
os.chdir(ROOT)
VERSION = (ROOT/"VERSION").read_text(encoding="ascii").strip()
BUILD = Path(".build")
LIBS = BUILD / "lib"
CLASSES = BUILD / "classes"
DIST = Path("dist")
LOCK = json.loads(Path("libraries.lock.json").read_text(encoding="utf-8"))


def digest(b):
    return hashlib.sha256(b).hexdigest()


def acquire(item):
    url, expected = item["url"], item["sha256"]
    path = LIBS / url.rsplit("/", 1)[1]
    if path.exists() and digest(path.read_bytes()) == expected:
        return path
    if options.offline:
        sys.exit(f"Missing or corrupt locked dependency {path}")
    for attempt in range(3):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "LayerPortBuild/" + VERSION})
            with urllib.request.urlopen(request, timeout=60) as response:
                data = response.read(16 * 1024 * 1024)
            if digest(data) != expected:
                raise ValueError(f"Digest mismatch {url}")
            path.write_bytes(data)
            return path
        except OSError:
            if attempt == 2:
                raise
            time.sleep(2**attempt)


def compile_java(src, dest, cp, release="8", extra=()):
    if dest.exists():
        shutil.rmtree(dest)
    dest.mkdir(parents=True)
    sources = sorted(str(f) for f in [*Path(src).rglob("*.java"), *extra])
    args = ["javac", "-J-Duser.language=en", "-J-Dfile.encoding=UTF-8", "--release", release,
            "-encoding", "UTF-8", "-g", "-proc:none", "-Xlint:unchecked", "-d", str(dest),
            "-classpath", os.pathsep.join(map(str, cp))]
    file_list = BUILD / (dest.name + ".args")
    file_list.write_text("\n".join('"' + x.replace("\\", "/") + '"' for x in sources) + "\n", encoding="utf-8")
    subprocess.run(args + ["@" + str(file_list)], check=True)


def tree(root):
    root = Path(root)
    return {f.relative_to(root).as_posix(): f.read_bytes() for f in sorted(root.rglob("*")) if f.is_file()}


def portable_text(data):
    """Canonicalize text resources after a Windows checkout. Never touch third-party archives."""
    data.decode("utf-8")
    return data.replace(b"\r\n",b"\n")


def jar(entries):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive:
        for name, body in sorted(entries.items(), key=lambda pair: (pair[0] != "META-INF/MANIFEST.MF", pair[0])):
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, body, zipfile.ZIP_STORED if name.endswith(".jar") else zipfile.ZIP_DEFLATED)
    return data.getvalue()


def build_api121(root, libs):
    profile = json.loads(Path("src/main/resources/neo-api-1.21.1.json").read_bytes())
    paths = [root / item["file"] for item in profile.values()]
    for path, meta in zip(paths, profile.values()):
        if digest(path.read_bytes()) != meta["sha256"]:
            raise ValueError(f"Incorrect API artifact {path.name}")
    dest = BUILD / "api121"
    compile_java("src/api121/java", dest, [CLASSES, *paths, *libs], "21")
    return jar(tree(dest))


def game_paths(root, version):
    """Resolve the pinned Mojang bundler and verify its member hashes."""
    meta = json.loads(Path("src/main/resources/games.json").read_bytes())[version]["files"]["server.jar"]
    server = root / "game" / version / "server.jar"
    if digest(server.read_bytes()) != meta["sha256"]:
        raise ValueError(f"Unexpected {version} server artifact")
    paths = []
    with zipfile.ZipFile(server) as archive:
        for kind in ("versions","libraries"):
            for record in archive.read("META-INF/"+kind+".list").decode().splitlines():
                checksum,_,rel = record.split("\t")
                path = root / "bundler" / kind / rel
                if digest(path.read_bytes()) != checksum:
                    raise ValueError(f"Unexpected game dependency {path.name}")
                paths.append(path)
    return paths


def game26_paths(root):
    return game_paths(root,"26.4")


def build_api26(root, libs):
    paths = game26_paths(root)
    dest = BUILD / "api26"
    # Share algorithms, never dependencies on NeoForge or a second game.
    shared = Path("src/api121/java/org/layerport/v121")
    names = ("LegacyJigsaw", "LegacyStructure", "StructureSelector", "TemplateUpgrade")
    compile_java("src/api26/java",dest,[CLASSES, *paths, *libs],"25",[shared/(n+".java") for n in names])
    return jar(tree(dest))


def build_api2612(root,libs):
    dest=BUILD/"api2612"
    shared=Path("src/api121/java/org/layerport/v121")
    named=Path("src/api26/java/org/layerport/v26")
    extra=[shared/(n+".java") for n in ("LegacyJigsaw","LegacyStructure","StructureSelector","TemplateUpgrade")]
    extra.extend(named/(n+".java") for n in ("ArchivePacks","UnavailableCommand"))
    compile_java("src/api2612/java",dest,[CLASSES,*game_paths(root,"26.1.2"),*libs],"25",extra)
    return jar(tree(dest))


def build(libs):
    compile_java("src/main/java", CLASSES, [p for p in libs if not p.name.startswith("sponge-mixin-0.16.")])
    resources = {name: portable_text(body) if name.endswith(".json") or name.startswith("META-INF/services/")
                 else body for name, body in tree("src/main/resources").items()}
    core = {**tree(CLASSES), **resources}
    outer = {name: core.pop(name) for name in list(core) if name.startswith("io/layerport/boot/")}
    core["layerport.version"] = VERSION.encode("ascii")
    if options.neo_api:
        core["layerport-api121.jar"] = build_api121(options.neo_api, libs)
    if options.game26:
        core["layerport-api26.jar"] = build_api26(options.game26, libs)
    if options.game2612:
        core["layerport-api2612.jar"] = build_api2612(options.game2612,libs)
    outer["META-INF/MANIFEST.MF"] = (
        "Manifest-Version: 1.0\r\nMain-Class: io.layerport.boot.Boot\r\n"
        f"Implementation-Version: {VERSION}\r\n\r\n").encode("ascii")
    for name in ("LICENSE", "THIRD-PARTY-NOTICES.md", "libraries.lock.json"):
        outer[name] = portable_text(Path(name).read_bytes())
    for path in sorted(Path("licenses").glob("*")):
        if path.is_file():
            outer["licenses/" + path.name] = portable_text(path.read_bytes())
    service = "META-INF/services/org.spongepowered.asm.service.IMixinService"
    spi = jar({service: core.pop(service)})
    spi121 = BUILD / "spi121"
    compile_java("src/spi121/java", spi121, [CLASSES, *libs])
    named_spi = jar({**tree(spi121),service:b"io.layerport.NamedMixinService\n"})
    nested = {"layerport-core.jar": jar(core), "layerport-spi-121.jar": named_spi,
              "layerport-spi-standard.jar": spi, **{p.name: p.read_bytes() for p in libs}}
    outer["lib/index"] = "".join(f"{digest(v)} {k}\n" for k, v in nested.items()).encode("ascii")
    outer.update({"lib/" + k: v for k, v in nested.items()})
    DIST.mkdir(exist_ok=True)
    artifact = DIST / f"layerport-{VERSION}.jar"
    artifact.write_bytes(jar(outer))
    sha = digest(artifact.read_bytes())
    artifact.with_suffix(".jar.sha256").write_text(f"{sha}  {artifact.name}\n", encoding="ascii", newline="\n")
    print(f"{artifact}  {sha}", flush=True)
    return artifact


def test(libs, artifact):
    dest = BUILD / "test-classes"
    libs = [p for p in libs if not p.name.startswith("sponge-mixin-0.16.")]
    if Path("src/test/java").exists():
        compile_java("src/test/java", dest, [CLASSES, *libs])
        cp = os.pathsep.join(map(str, [dest, CLASSES, "src/main/resources", *libs]))
        subprocess.run(["java", "-ea", "-cp", cp, "io.layerport.Suite"], check=True)
    if options.game26:
        target = BUILD / "test-26"
        paths = [BUILD/"api26",*game26_paths(options.game26)]
        compile_java("src/test26/java",target,paths,"25")
        cp = os.pathsep.join(map(str,[target,*paths]))
        subprocess.run(["java","-ea","-cp",cp,"org.layerport.v26.MaskTest"],check=True)
    if options.game2612:
        target = BUILD / "test-2612"
        paths = [BUILD/"api2612",*game_paths(options.game2612,"26.1.2")]
        compile_java("src/test2612/java",target,paths,"25")
        cp = os.pathsep.join(map(str,[target,*paths]))
        subprocess.run(["java","-ea","-cp",cp,"org.layerport.v26.PhaseTest"],check=True)
    subprocess.run(["java", "-jar", str(artifact), "versions"], check=True)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--offline", action="store_true")
    cli.add_argument("--test", action="store_true")
    cli.add_argument("--neo-api", type=Path, help="Local NeoForge 21.1.268 server library root for the optional 1.21.1 adapter")
    cli.add_argument("--game26", type=Path, help="LayerPort cache with a verified 26.4 server for the optional worldgen adapter")
    cli.add_argument("--game2612",type=Path,help="LayerPort cache containing a verified 26.1.2 server")
    options = cli.parse_args()
    LIBS.mkdir(parents=True, exist_ok=True)
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        dependencies = list(pool.map(acquire, LOCK.values()))
    binary = build(dependencies)
    if options.test:
        test(dependencies, binary)
