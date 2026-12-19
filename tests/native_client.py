"""Client control for the 1.21.1 demo fixtures, using BootstrapLauncher from the verified installer."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import zipfile

import server


def stage(source,target):
    target.parent.mkdir(parents=True,exist_ok=True)
    if target.exists():
        raise FileExistsError(target)
    shutil.copyfile(source,target)
    if server.sha(source)!=server.sha(target):
        raise ValueError(f"Native fixture copy changed {target}")


def command(lab,cache,native,vanilla,request):
    """Use only the original API image, official launcher arguments, vanilla libraries and test mods."""
    resources=server.ROOT/"src/main/resources"
    recipe=json.loads((resources/"neo-tools-1.21.1.json").read_bytes())
    profile=cache/"profiles/neo-21.1.268-client"
    installer=profile/"installer.jar"
    pinned,=[x for x in recipe["dependencies"] if x["file"]=="installer.jar"]
    if server.sha(installer)!=pinned["sha256"]:
        raise ValueError("Unexpected NeoForge distribution")
    with zipfile.ZipFile(installer) as jar:
        meta=json.loads(jar.read("version.json"))
    if meta["mainClass"]!="cpw.mods.bootstraplauncher.BootstrapLauncher" or meta["id"]!="neoforge-21.1.268":
        raise ValueError("Unexpected launch profile")
    libs=lab/"libraries"
    cp=[]
    taken=set()
    for entry in meta["libraries"]:
        art=entry["downloads"]["artifact"]
        source=native/"libraries"/art["path"]
        if not source.is_file() or source.stat().st_size!=art["size"] or \
                hashlib.sha1(source.read_bytes()).hexdigest()!=art["sha1"]:
            raise ValueError("Missing or unverified native dependency "+str(source))
        file=libs/art["path"]
        stage(source,file)
        cp.append(file)
        taken.add(":".join(entry["name"].split(":")[:2]))
    lock=json.loads((resources/"neo-api-1.21.1.json").read_bytes())
    lock.update(json.loads((resources/"neo-client-1.21.1.json").read_bytes())["overrides"])
    for key in ("api","resources","mapped","patch"):
        entry=lock[key]
        source=profile/entry["file"]
        if server.sha(source)!=entry["sha256"]:
            raise ValueError("Unexpected game image "+key)
        stage(source,lab/entry["file"])
    for path in vanilla[1:]:
        rel=path.relative_to(cache/"client-libs")
        coord=".".join(rel.parts[:-3])+":"+rel.parts[-3]
        if coord not in taken:
            cp.append(path)
    config=lab/"config"
    config.mkdir(exist_ok=True)
    (config/"fml.toml").write_text("earlyWindowControl=false\n",encoding="ascii")
    jvm=[arg.replace("$"+"{library_directory}",str(libs)).replace("$"+"{version_name}",meta["id"])
         .replace("$"+"{classpath_separator}",os.pathsep) for arg in meta["arguments"]["jvm"]]
    if any("$"+"{" in arg for arg in jvm):
        raise ValueError("Unresolved launcher argument")
    prefix=[arg for arg in request[:request.index("-cp")]
            if not arg.startswith(("-Dlayerport.cache=","-Dlayerport.offline="))]
    opts=request[request.index("--gameDir"):]
    return [*prefix,*jvm,"-cp",os.pathsep.join(map(str,cp)),meta["mainClass"],
            *meta["arguments"]["game"],*opts]
