"""26.4 real client check in a private official demo. Records frame digests only."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

import client
import gui
import matrix
import region
import server
import towns


def fixture(work,loader,cp):
    source=server.ROOT/"tests/demo26"
    mixin=work/"mixin.jar"
    with zipfile.ZipFile(loader) as package:
        key,=filter(lambda line:" sponge-mixin-0.17.5+" in line,package.read("lib/index").decode().splitlines())
        sha,name=key.split()
        blob=package.read("lib/"+name)
        if hashlib.sha256(blob).hexdigest()!=sha:
            raise ValueError(name)
        mixin.write_bytes(blob)
    classes=work/"classes"
    classes.mkdir()
    subprocess.run(["javac","--release","25","-proc:none","-encoding","UTF-8","-cp",
                    os.pathsep.join(map(str,cp+[mixin])),"-d",str(classes),
                    *map(str,sorted(source.glob("*.java")))],check=True)
    helper=work/"layerport-explore-1.0.0.jar"
    meta=dict(schemaVersion=1,id="layerport_explore",version="1.0.0",environment="client",
              depends={"minecraft":"26.4"},mixins=["layerport_explore.mixins.json"])
    conf=dict(required=True,minVersion="0.8",compatibilityLevel="JAVA_25",
              package="org.layerport.tests.explore.mixin",client=["Hidden","Frames"],injectors={"defaultRequire":1})
    with zipfile.ZipFile(helper,"w") as jar:
        for path in sorted(classes.rglob("*.class")):
            jar.writestr(zipfile.ZipInfo(path.relative_to(classes).as_posix()),path.read_bytes())
        jar.writestr(zipfile.ZipInfo("fabric.mod.json"),json.dumps(meta))
        jar.writestr(zipfile.ZipInfo("layerport_explore.mixins.json"),json.dumps(conf))
    return helper


def run(lab,cache,loader,mods,offline,compile_only=False,custom=False):
    lab.mkdir(parents=True,exist_ok=False)
    cp=client.prepare("26.4",cache,offline=offline)
    helper=fixture(lab,loader,cp)
    if compile_only:
        print("Compiled observer",server.sha(helper),flush=True)
        return
    root=cache/"test-assets"
    index=gui.assets(cache,root,offline,"26.4")
    (lab/"mods").mkdir()
    (lab/"natives").mkdir()
    for path in [*mods,helper]:
        shutil.copyfile(path,lab/"mods"/path.name)
    if custom: towns.configure(lab)
    (lab/"options.txt").write_text("version:5136\nonboardAccessibility:false\nmaxFps:30\n"
            "enableVsync:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:4\n"
            'simulationDistance:5\nsoundCategory_master:0.0\npreferredGraphicsBackend:"opengl"\n',encoding="utf-8")
    command=[server.vm("26.4"),"-Xmx2080m","-XX:ActiveProcessorCount=2","-XX:StackShadowPages=32",
             "--enable-native-access=ALL-UNNAMED","--add-exports","java.base/jdk.internal.misc=ALL-UNNAMED",
             "-Djava.awt.headless=true","-Dfile.encoding=UTF-8","-Duser.language=en","-Dstderr.encoding=UTF-8",
             "-Dlayerport.exploreTrial=true","-Dlayerport.offline=true",f"-Dlayerport.cache={cache}",f"-Duser.home={lab}",
             f"-Djava.library.path={lab/'natives/java'}",f"-Djna.tmpdir={lab/'natives/jna'}",
             f"-Dorg.lwjgl.system.SharedLibraryExtractPath={lab/'natives/lwjgl'}",
             f"-Dio.netty.native.workdir={lab/'natives/netty'}",
             "-cp",os.pathsep.join(map(str,[loader]+cp)),"io.layerport.boot.Boot",
             "--layerportTarget","26.4","--gameDir",str(lab),"--version","26.4","--assetsDir",str(root),"--assetIndex",index,
             "--demo","--offlineDeveloperMode","--disableMultiplayer","--disableChat","--username","ExploreTest","--accessToken","",
             "--width","854","--height","480"]
    return evaluate(lab,loader,mods,helper,command,lab,{},custom)


def evaluate(lab,loader,mods,helper,command,working,env,custom=False):
    result=dict(target="26.4",runtime="layerport",kind="demo26",status="failed",loader_sha256=server.sha(loader),
                mods={p.name:server.sha(p) for p in [*mods,helper]},verified=False,events=[])
    try:
        with (lab/"verify.log").open("xb") as stream:
            process=subprocess.run(command,cwd=working,stdout=stream,stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL,
                                   env={**os.environ,"ALSOFT_DRIVERS":"null",**env},timeout=660)
        result["exit"]=process.returncode
        log=(lab/"verify.log").read_text(encoding="utf-8",errors="replace")
        result["events"]=events=re.findall(r"^(?:\[[^\n]*?\]: \[STDOUT\]: )?LP_EXPLORE_(.*)$",log,re.M)
        result["errors"]=errors=[l[:300]for l in log.splitlines()if re.search(r"/(?:ERROR|FATAL)\]|^Exception in thread",l)]
        if process.returncode:
            raise AssertionError(("Client returned",process.returncode,errors[:2]))
        frames=[x for x in events if x.startswith("FRAME ")]
        if ("WINDOW hidden" not in events or "CLICK menu.playdemo" not in events or
                [s.split()[1] for s in frames]!=["title","world","later"]):
            raise AssertionError("Missing world, frame or click")
        t0,t1,x,y,z=map(int,re.search(r"^WORLD start=(\d+) end=(\d+) player=(-?\d+),(-?\d+),(-?\d+)$","\n".join(events),re.M).groups())
        if t1-t0<100:
            raise AssertionError("Too few game ticks")
        world=lab/"saves/Demo_World"
        level=region.template((world/"level.dat").read_bytes())["Data"]
        selected,=(s[6:].split("|") for s in events if s.startswith("PACKS "))
        if "vanilla" not in selected: raise AssertionError(("Missing vanilla",selected))
        if "DataPacks" in level and selected!=level["DataPacks"]["Enabled"]:
            raise AssertionError(("Live and saved data pack selection differs",selected,level["DataPacks"]))
        if any(p.name==matrix.MODS["tt26"]["filename"] for p in mods):
            static,=(p for p in selected if "t_and_t" in p)
            if custom and ("cristellib:runtime_pack" not in selected or
                           selected.index("cristellib:runtime_pack")<selected.index(static)):
                raise AssertionError(("Custom settings not selected in demo",selected))
            config=towns.settings(lab,custom)
            placement=config["placement"]
            with zipfile.ZipFile(lab/"mods"/towns.PACK) as pack:
                count=len(json.loads(pack.read("data/towns_and_towers/worldgen/structure_set/towns.json"))["structures"])
            check=(f'TOWNS spacing={placement["spacing"]} separation={placement["separation"]} '
                   f'entries={count-int(custom)} forest={str(not custom).lower()}')
            if check not in events: raise AssertionError(("Integrated town registry",check,events[-4:]))
            result["towns"]=config
        part=region.chunk(world,x//16,z//16)
        result["world"]=dict(start=t0,end=t1,x=x,y=y,z=z,level_sha256=server.sha(world/"level.dat"),
                data_version=level["DataVersion"],status=part.get("status",part.get("Status")),
                packs=selected,packs_recorded="DataPacks" in level,time=level["Time"],commands=bool(level["allowCommands"]))
        if (result["world"]["status"]!="minecraft:full" or level["DataVersion"]!=5136 or
                level["Time"]<t0+100 or result["world"]["commands"]):
            raise AssertionError("Invalid demo save")
        result.update(status="inspect" if errors else "verified-exploration",verified=not errors)
        print(result["status"],result["world"],flush=True)
        if errors: raise AssertionError(("Demo log requires inspection",errors[:2]))
    except Exception as e:
        result["reason"]=str(e)
        raise
    finally:
        (lab/"trial.json").write_text(json.dumps(result,indent=2),encoding="utf-8")


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--lab",type=Path,required=True)
    cli.add_argument("--cache",type=Path,required=True)
    cli.add_argument("--loader",type=Path,required=True)
    cli.add_argument("--mods",type=Path,required=True)
    cli.add_argument("--case",choices=[k for k,v in matrix.CASES.items() if v["target"]=="26.4"])
    cli.add_argument("--offline",action="store_true")
    cli.add_argument("--compile",action="store_true")
    a=cli.parse_args()
    files=[]
    for key in (matrix.CASES[a.case]["mods"] if a.case else []):
        row=matrix.MODS[key]
        path=a.mods.resolve()/row["filename"]
        if server.sha(path)!=row["sha256"]: raise ValueError(path)
        files.append(path)
    run(a.lab.resolve(),a.cache.resolve(),a.loader.resolve(),files,a.offline,a.compile,a.case=="towns-26-custom")
