"""Pickup after a real restart, via a test-only hook using an unregistered server player."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

import orbs
import server


def libraries(cache,version):
    if version=="1.21.1":
        lock=json.loads((server.ROOT/"src/main/resources/neo-api-1.21.1.json").read_bytes())
        for item in lock.values():
            path=cache/"profiles/neo-21.1.268"/item["file"]
            if server.sha(path)!=item["sha256"]:
                raise ValueError(f"Prepare the pinned 1.21.1 named server API for javac: {path}")
            yield path
        return
    if version!="26.4":
        raise ValueError(version)
    root=cache/"game"/version
    package=root/"server.jar"
    if server.sha(package)!=server.GAMES[version]["files"]["server.jar"]["sha256"]:
        raise ValueError("Invalid game distribution in cache")
    with zipfile.ZipFile(package) as jar:
        inner,=jar.read("META-INF/versions.list").decode().splitlines()
        if server.sha(root/"inner.jar")!=inner.split("\t")[0]:
            raise ValueError("Invalid named server")
        yield root/"inner.jar"
        for line in jar.read("META-INF/libraries.list").decode().splitlines():
            sha,_,rel=line.split("\t")
            path=cache/"bundler/libraries"/rel
            if server.sha(path)!=sha:
                raise ValueError(rel)
            yield path


def helper(output,cache,loader,version):
    output.mkdir()
    mixin=output/"mixin.jar"
    with zipfile.ZipFile(loader) as jar:
        key,=filter(lambda line:" sponge-mixin-0.17.5+" in line,jar.read("lib/index").decode().splitlines())
        sha,name=key.split()
        blob=jar.read("lib/"+name)
        if hashlib.sha256(blob).hexdigest()!=sha:
            raise ValueError(name)
        mixin.write_bytes(blob)
    cp=os.pathsep.join(map(str,[*libraries(cache,version),mixin]))
    classes=output/"classes"
    classes.mkdir()
    sources=sorted((server.ROOT/"tests/mending/src").rglob("*.java"))
    java=server.GAMES[version]["java"]
    subprocess.run(["javac","--release",str(java),"-proc:none","-cp",cp,"-d",str(classes),*map(str,sources)],check=True)
    artifact=output/"layerport-mending-1.0.0.jar"
    with zipfile.ZipFile(artifact,"w") as jar:
        for path in sorted(classes.rglob("*.class")):
            jar.writestr(zipfile.ZipInfo(path.relative_to(classes).as_posix()),path.read_bytes())
        jar.writestr(zipfile.ZipInfo("META-INF/neoforge.mods.toml"),f"""modLoader="lowcodefml"
loaderVersion="[1,)"
license="MIT"
[[mods]]
modId="layerport_mending"
version="1.0.0"
displayName="Isolated orb pickup test"
[[mixins]]
config="layerport_orb.mixins.json"
[[dependencies.layerport_mending]]
modId="minecraft"
type="required"
versionRange="[{version}]"
side="SERVER"
""")
        schema={"required":True,"minVersion":"0.8.5","package":"org.layerport.tests.orb",
                "compatibilityLevel":"JAVA_"+str(java),"mixins":["Pickup"],"injectors":{"defaultRequire":1}}
        jar.writestr(zipfile.ZipInfo("layerport_orb.mixins.json"),json.dumps(schema))
    return artifact


def probe(s,version,boot):
    server.write_marker(s,version,boot)
    orbs.check(s,version,boot,save_result=not boot)
    if not boot:
        return
    sample=[]
    for marker,expected in [("emerald",(100,True,54,0)),("gold",(10,True,0,18)),("iron",(100,False,100,23))]:
        if sample:
            orbs.summon(s)
            orbs.check(s,version,boot,save_result=False)
        s.command(f"setblock 12 69 12 minecraft:{marker}_block")
        line=s.await_line(r"LP_MEND \d+ ",30)
        match=re.search(r"LP_MEND (\d+) (true|false) (\d+) (\d+) (true|false)",line)
        actual=(int(match[1]),match[2]=="true",int(match[3]),int(match[4]))
        if actual!=expected or match[5]!="true":
            raise AssertionError(f"Pickup expected {expected} and removed, got {line}")
        s.command("execute unless entity @e[type=minecraft:experience_orb,x=12.5,y=71.2,z=12.5,distance=..3] "
                  "run say LP_EMPTY_ORB_CELL", r"\[Server\].*LP_EMPTY_ORB_CELL")
        sample.append(dict(zip(("initial","enchanted","remaining","xp"),actual),removed=True))
    s.command("save-all flush","Saved the game")
    (s.path/f"mending-{boot}.json").write_text(json.dumps(sample,indent=2),encoding="ascii")
