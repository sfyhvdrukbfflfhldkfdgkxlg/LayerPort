"""Verify client class linking and real Mixin transformations without a login, assets or gameplay."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import time
import urllib.request
from urllib.parse import urlparse
import zipfile

import server


def sha1(data):
    return hashlib.sha1(data).hexdigest()


def acquire(url, expected, target, offline=False):
    if target.is_file() and sha1(target.read_bytes()) == expected:
        return target
    if offline:
        raise FileNotFoundError(f"Missing or corrupt client file while offline: {target}")
    if urlparse(url).scheme != "https" or not expected or not re.fullmatch("[0-9a-f]{40}", expected):
        raise ValueError(url)
    target.parent.mkdir(parents=True, exist_ok=True)
    for attempt in range(4):
        try:
            request = urllib.request.Request(url, headers={"User-Agent":"LayerPort-ClientVerification/0.1"})
            with urllib.request.urlopen(request, timeout=60) as response:
                data = response.read(150 << 20)
            if sha1(data) != expected:
                raise ValueError("Unexpected content " + url)
            target.write_bytes(data)
            return target
        except (OSError,ValueError):
            if attempt == 3:
                raise
            time.sleep(2**attempt)


def allowed(entry):
    if "rules" not in entry:
        return True
    system = {"Darwin":"osx", "Windows":"windows", "Linux":"linux"}[platform.system()]
    yes = False
    for rule in entry["rules"]:
        if "os" in rule:
            os_rule = rule["os"]
            if os_rule.get("name",system) != system:
                continue
            if "arch" in os_rule and not re.fullmatch(os_rule["arch"],platform.machine(),re.I):
                continue
            if "version" in os_rule and not re.search(os_rule["version"],platform.version()):
                continue
        yes = rule["action"] == "allow"
    return yes


def native_suffix():
    system = {"Darwin": "macos", "Windows": "windows", "Linux": "linux"}[platform.system()]
    machine = platform.machine().lower()
    arch = {"amd64": "", "x86_64": "", "arm64": "-arm64", "aarch64": "-arm64",
            "i386": "-x86", "i686": "-x86", "x86": "-x86"}[machine]
    return ":natives-" + system + arch


def prepare(version, cache, workers=4, offline=False):
    base = cache / "game" / version
    url = server.GAMES[version]["manifest"]
    info = json.loads(acquire(url, url.split("/")[-2],base/"version.json",offline).read_bytes())
    client = info["downloads"]["client"]
    path = acquire(client["url"],client["sha1"],base/"client.jar",offline)
    if server.sha(path) != server.GAMES[version]["files"]["client.jar"]["sha256"]:
        raise ValueError("Unexpected client jar")
    cp = [path]
    libraries = []
    for lib in info["libraries"]:
        art = lib.get("downloads",{}).get("artifact")
        if not art or not allowed(lib):
            continue
        if ":natives-" in lib["name"] and not lib["name"].endswith(native_suffix()):
            continue
        target = (cache / "client-libs" / art["path"]).resolve()
        target.relative_to((cache / "client-libs").resolve())
        libraries.append((art["url"], art["sha1"],target))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        cp.extend(pool.map(lambda row: acquire(*row,offline), libraries))
    return cp


def verify(version, cache, jar, path, mods, cp=None, neo_api=False, content=False, probe=None,offline=False):
    if cp is None:
        cp = prepare(version, cache,offline=offline)
    path.mkdir(exist_ok=False, parents=True)
    (path/"mods").mkdir()
    for mod in mods:
        shutil.copyfile(mod,path/"mods"/mod.name)
    release=server.java_runtime(version)
    command = [server.vm(version), "-Xmx1300m", "-Xverify:all", "-XX:ActiveProcessorCount=2", "-Dfile.encoding=UTF-8",
               "-Djava.awt.headless=true", "-Duser.language=en", "-Dstderr.encoding=UTF-8",
               f"-Dorg.lwjgl.system.SharedLibraryExtractPath={path / 'natives'}",
               f"-Dlayerport.cache={cache}", "-jar", str(jar), "verify-client", "--target", version,
               "--classpath", os.pathsep.join(map(str,cp))]
    if neo_api:
        command.extend(["--neo-api","auto"])
    if offline:
        command.append("--offline")
    if content:
        command.append("--verify-content")
    if probe:
        command.extend(["--client-probe",probe])
    with (path / "verify.log").open("wb") as log:
        proc = subprocess.run(command, cwd=path, stdout=log, stderr=subprocess.STDOUT,
                              timeout=1500 if neo_api and not offline else 300)
    s = (path/"verify.log").read_text(encoding="utf-8",errors="replace")
    classes = re.findall(r"^\[LayerPort\] verified type (\S+)",s,re.M)
    errors = re.findall(r"^.*(?:/ERROR\]|/FATAL\]|FAILED |^Exception in thread).*$",s,re.M)
    report = {"target":version,"java_release":release,"kind":"client-registry-check" if content else "client-class-verification-only","loader_sha256":server.sha(jar),
              "runtime":"layerport121" if neo_api else "layerport",
              "mods":{p.name:server.sha(p) for p in mods},"verified":classes,"exit":proc.returncode,
              "status":"failed" if proc.returncode else "inspect" if errors or not classes else "verified-types",
              "errors":errors[:8]}
    if content:
        report["registries"] = dict(re.findall(r"^\[LayerPort\] client registry ([A-Z_]+) \{([^}]*)\}$",s,re.M))
        if report["status"]=="verified-types":
            good = set(report["registries"]) == {"BLOCK","ITEM","BLOCK_ENTITY_TYPE","ENTITY_TYPE","MENU","RECIPE_TYPE"}
            if any(mod.name.startswith("create-1.21.1-") for mod in mods):
                good &= all(re.search(r"\bcreate=[1-9]\d*",row) is not None for row in report["registries"].values())
            if any(mod.name.startswith("Mekanism-") for mod in mods):
                good &= all("mekanism=" in report["registries"].get(key,"") for key in ["BLOCK","ITEM","MENU"])
            if any(mod.name.startswith("appliedenergistics2-") for mod in mods):
                good &= all("ae2=" in report["registries"].get(key,"") for key in ["BLOCK","ITEM","MENU"])
            report["status"]="verified-registries" if good and "verified client registries" in s else "inspect"
    if probe:
        report["probe"]=probe
        report["events"]=re.findall(r"LP_GPU_([A-Z]+ .+)",s)
        if proc.returncode==0 and "client test returned "+probe not in s:
            report["status"]="inspect"
    (path/"trial.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
    print(version,path.name,report["status"],len(classes),flush=True)
    return report


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--target",required=True,choices=server.GAMES)
    p.add_argument("--cache",required=True,type=Path)
    p.add_argument("--lab",required=True,type=Path)
    p.add_argument("--loader",type=Path,default=server.LOADER)
    p.add_argument("--mod",action="append",default=[],type=Path)
    p.add_argument("--offline",action="store_true")
    a = p.parse_args()
    result = verify(a.target,a.cache.resolve(),a.loader.resolve(),a.lab.resolve(),a.mod,offline=a.offline)
    raise SystemExit(0 if result["status"]=="verified-types" else 1)
