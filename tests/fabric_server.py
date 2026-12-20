"""Prepare the pinned 26.1.2 Fabric server control without installing a game or accepting the EULA."""
import argparse
import hashlib
import json
import os
from pathlib import Path
from urllib.request import urlopen

import server

LOCK = json.loads(Path(__file__).with_name("fabric-2612.lock.json").read_bytes())


def native_args(profile, cache, *, fetch=False):
    libs = profile / "libraries"
    game = LOCK["game"]
    game_jar = cache / "game" / game / "server.jar"
    if server.sha(game_jar) != server.GAMES[game]["files"]["server.jar"]["sha256"]:
        raise ValueError("Incorrect Minecraft server JAR")
    entries = []
    if fetch:
        libs.mkdir(exist_ok=True, parents=True)
    for coordinate, digest in LOCK["libraries"].items():
        group, artifact, version = coordinate.split(":")
        jar = libs / f"{artifact}-{version}.jar"
        if fetch and not jar.exists():
            path = "/".join((group.replace(".", "/"), artifact, version, jar.name))
            with urlopen("https://maven.fabricmc.net/" + path, timeout=60) as source:
                body = source.read(16*1024*1024 + 1)
            if hashlib.sha256(body).hexdigest() != digest:
                raise ValueError("Unexpected Fabric download for " + coordinate)
            with jar.open("xb") as out:
                out.write(body)
        if server.sha(jar) != digest:
            raise ValueError("Incorrect Fabric library " + coordinate)
        entries.append(jar)
    entries.append(game_jar)
    return ["-cp", os.pathsep.join(str(j.resolve()) for j in entries), LOCK["mainClass"]]


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--cache", required=True, type=Path)
    cli.add_argument("--native", required=True, type=Path)
    cli.add_argument("--offline", action="store_true")
    args = cli.parse_args()
    result = native_args(args.native / "fabric612", args.cache, fetch=not args.offline)
    print("Verified Fabric control", LOCK["game"], len(LOCK["libraries"]), result[-1])
