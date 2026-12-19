"""Hidden-window graphics verification for a previously prepared 1.21.1 API image. Needs JDK 21+ and OpenGL 3.2."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import zipfile

import client
import matrix
import server


def game_api(cache):
    profile = cache/"profiles/neo-21.1.268-client"
    lock = json.loads((server.ROOT / "src/main/resources/neo-api-1.21.1.json").read_bytes())
    lock.update(json.loads((server.ROOT/"src/main/resources/neo-client-1.21.1.json").read_bytes())["overrides"])
    libs=[]
    for item in lock.values():
        path=profile/item["file"]
        if not path.is_file() or server.sha(path)!=item["sha256"]:
            raise ValueError(f"Prepare the API via tests/matrix.py run create-client first, missing {path}")
        libs.append(path)
    return libs


def check(lab, cache, artifact, mods, offline=False):
    lab.mkdir(parents=True,exist_ok=False)
    cp = client.prepare("1.21.1",cache,offline=offline)
    libs=game_api(cache)
    classes=lab/"probe-classes"
    classes.mkdir()
    source=server.ROOT/"tests/graphics/src"
    subprocess.run(["javac","--release","21","-proc:none","-encoding","UTF-8","-cp",os.pathsep.join(map(str,libs+cp[1:])),
                    "-d",str(classes),*map(str,sorted(source.rglob("*.java")))],check=True)
    helper=lab/"probe.jar"
    with zipfile.ZipFile(helper,"w") as jar:
        for path in sorted(classes.rglob("*.class")):
            jar.writestr(zipfile.ZipInfo(path.relative_to(classes).as_posix()),path.read_bytes())
    result=client.verify("1.21.1",cache,artifact,lab/"graphics",mods,cp=cp+[helper],neo_api=True,
                         content=True,probe="org.layerport.tests.CreateGraphics",offline=offline)
    result["kind"]="client-hidden-window"
    events=result["events"]
    if (result["status"]=="verified-registries" and "RESULT exact" in events and
            all(sum(row.startswith(token+" ") for row in events)==5 for token in ("TEXTURE","MODEL","BAKED"))):
        result["status"]="verified-graphics-probe"
    elif result["status"]=="verified-registries":
        result["status"]="inspect"
    (lab/"trial.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print(result["status"],result["events"],flush=True)
    return result


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--lab",required=True,type=Path)
    cli.add_argument("--loader",type=Path,default=server.LOADER)
    cli.add_argument("--mods",type=Path,default=server.ROOT/".build/originals")
    cli.add_argument("--cache",type=Path,default=server.ROOT/".build/game-cache")
    cli.add_argument("--case",default="create-client",choices=("create-client","factory-client","factory-client-24"))
    cli.add_argument("--offline",action="store_true")
    a=cli.parse_args()
    a.mods.mkdir(parents=True,exist_ok=True)
    inputs=[matrix.download(key,a.mods.resolve(),a.offline) for key in matrix.CASES[a.case]["mods"]]
    result=check(a.lab.resolve(),a.cache.resolve(),a.loader.resolve(),inputs,offline=a.offline)
    raise SystemExit(0 if result["status"]=="verified-graphics-probe" else 1)
