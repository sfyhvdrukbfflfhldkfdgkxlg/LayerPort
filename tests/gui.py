"""Isolated 1.21.1 menu test. --ponder and --machine open fresh vanilla singleplayer demo worlds."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

import client
import demo
import graphics
import matrix
import server


def assets(cache,root,offline,version="1.21.1"):
    meta=json.loads((cache/"game"/version/"version.json").read_bytes())["assetIndex"]
    if not re.fullmatch(r"[0-9]+",meta["id"]):
        raise ValueError("Invalid asset index")
    index=client.acquire(meta["url"],meta["sha1"],root/"indexes"/(meta["id"]+".json"),offline)
    files=json.loads(index.read_bytes())["objects"]
    if sum(f["size"] for f in files.values())!=meta["totalSize"]:
        raise ValueError("Asset index size")
    unique={f["hash"]:f["size"] for f in files.values()}

    def check(sha):
        if not re.fullmatch("[0-9a-f]{40}",sha):
            raise ValueError(sha)
        relative=sha[:2]+"/"+sha
        path=client.acquire("https://resources.download.minecraft.net/"+relative,sha,root/"objects"/relative,offline)
        if path.stat().st_size!=unique[sha]:
            raise ValueError("Asset size "+sha)
    with ThreadPoolExecutor(5) as pool:
        list(pool.map(check,unique))
    print("Verified",len(unique),"asset objects for index",meta["id"],flush=True)
    return meta["id"]


def fixture(work,cache,loader,cp,*,palette=False):
    source=server.ROOT/"tests/gui"
    libs=graphics.game_api(cache)
    mixin=work/"mixin.jar"
    with zipfile.ZipFile(loader) as package:
        key,=filter(lambda line:" sponge-mixin-0.16.4+" in line,package.read("lib/index").decode().splitlines())
        sha,name=key.split()
        blob=package.read("lib/"+name)
        if hashlib.sha256(blob).hexdigest()!=sha:
            raise ValueError(name)
        mixin.write_bytes(blob)
    classes=work/"classes"
    classes.mkdir()
    sources=sorted((source/"src").rglob("*.java"))
    if palette:
        sources.append(source/"diagnostics/PaletteSample.java")
    subprocess.run(["javac","--release","21","-proc:none","-encoding","UTF-8","-cp",
                    os.pathsep.join(map(str,libs+cp[1:]+[mixin])),"-d",str(classes),
                    *map(str,sources)],check=True)
    helper=work/"layerport-menutest-1.0.0.jar"
    with zipfile.ZipFile(helper,"w") as jar:
        for path in sorted(classes.rglob("*.class")):
            jar.writestr(zipfile.ZipInfo(path.relative_to(classes).as_posix()),path.read_bytes())
        jar.writestr(zipfile.ZipInfo("META-INF/neoforge.mods.toml"),(source/"neoforge.mods.toml").read_bytes())
        jar.writestr(zipfile.ZipInfo("layerport_menu.mixins.json"),(source/"layerport_menu.mixins.json").read_bytes())
    return helper


def run(lab,cache,loader,mods,asset_root,offline,ponder=False,native=None,machine=False,shaders=False,rejoin=False,timeout=420,*,palette=False):
    lab.mkdir(parents=True,exist_ok=False)
    cp=client.prepare("1.21.1",cache,offline=offline)
    helper=fixture(lab,cache,loader,cp,palette=palette)
    index=assets(cache,asset_root,offline)
    (lab/"mods").mkdir()
    (lab/"natives").mkdir()
    for path in [*mods,helper]:
        shutil.copyfile(path,lab/"mods"/path.name)
    (lab/"options.txt").write_text("version:3955\nonboardAccessibility:false\nmaxFps:30\n"
                                   "enableVsync:false\npauseOnLostFocus:false\nguiScale:2\n"
                                   "renderDistance:4\nsimulationDistance:5\nsoundCategory_master:0.0\n",encoding="utf-8")
    # Use launcher-style arguments and the production client main. This fixture has no
    # credentials, and is restricted to the built-in demo UI with multiplayer disabled.
    command=[server.vm("1.21.1"),"-Xmx1600m","-XX:ActiveProcessorCount=2","-Djava.awt.headless=true",
             "-Dfile.encoding=UTF-8","-Duser.language=en","-Dstderr.encoding=UTF-8","-Dlayerport.menuTest=true",
             "-Dlayerport.offline=true",f"-Dlayerport.cache={cache}",f"-Duser.home={lab}",
             f"-Dorg.lwjgl.system.SharedLibraryExtractPath={lab/'natives'}",
             "-cp",os.pathsep.join(map(str,[loader]+cp)),"io.layerport.boot.Boot",
             "--layerportTarget","1.21.1","--layerportNeoApi","--gameDir",str(lab),
             "--version","1.21.1","--assetsDir",str(asset_root),"--assetIndex",index,
             "--demo","--disableMultiplayer","--disableChat","--username","MenuTest",
             "--userType","legacy","--accessToken","","--width","854","--height","480"]
    if ponder or machine:
        command.insert(1,"-Dlayerport.ponderTrial=true")
        command[command.index("-Xmx1600m")]="-Xmx2150m"
        if machine:
            command.insert(1,"-Dlayerport.livePress=true")
            if any(p.name in {matrix.MODS[k]["filename"] for k in ("power20","power21")} for p in mods):
                command.insert(1,"-Dlayerport.livePowerIcons=true")
            if {matrix.MODS[k]["filename"] for k in ("createadd","jei21")} <= {p.name for p in mods}:
                command.insert(1,"-Dlayerport.liveCrafts20=true")
            if any(p.name==matrix.MODS["ender20"]["filename"] for p in mods):
                command.insert(1,"-Dlayerport.liveTransmitter20=true")
                if rejoin:
                    command.insert(1,"-Dlayerport.rejoin=true")
            if any(p.name==matrix.MODS["extruder20"]["filename"] for p in mods):
                command.insert(1,"-Dlayerport.liveExtruder20=true")
                if any(p.name==matrix.MODS["jei21"]["filename"] for p in mods):
                    command.insert(1,"-Dlayerport.liveJEI=true")
    if shaders:
        if not machine or not any(p.name.startswith("iris-neoforge-") for p in mods):
            raise ValueError("Shaders require a live press and Iris")
        pack=server.ROOT/"tests/gui/LayerPortProbe"
        shutil.copytree(pack,lab/"shaderpacks"/pack.name)
        (lab/"config").mkdir(exist_ok=True)
        (lab/"config/iris.properties").write_text("enableShaders=true\nshaderPack="+pack.name+"\n",encoding="ascii")
        command.insert(1,"-Dlayerport.testShaders=true")
    if native is not None:
        import native_client
        command=native_client.command(lab,cache,native,cp,command)
        if str(loader) in " ".join(command):
            raise ValueError("Native comparison included the loader")
    release=server.java_runtime("1.21.1",command[0])
    with (lab/"verify.log").open("wb") as stream:
        process=subprocess.run(command,cwd=lab,stdout=stream,stderr=subprocess.STDOUT,
                               env={**os.environ,"ALSOFT_DRIVERS":"null"},timeout=timeout)
    return evaluate(lab,loader,mods,helper,process,ponder,machine,shaders,native,rejoin,release=release)


def evaluate(lab,loader,mods,helper,process,ponder=False,machine=False,shaders=False,native=None,rejoin=False,*,release):
    data=(lab/"verify.log").read_text(encoding="utf-8",errors="replace")
    names=re.findall(r"LP_MENU_FRAME (\S+)",data)
    events=re.findall(r"LP_MENU_([^\r\n]+)",data)
    expected=["net.minecraft.client.gui.screens.TitleScreen",
              "com.simibubi.create.infrastructure.gui.CreateMainMenuScreen",
              "net.createmod.catnip.config.ui.BaseConfigScreen"]
    errors=re.findall(r"^.*(?:/ERROR\]|/FATAL\]|FAILED |^Exception in thread).*$",data,re.M)
    ok=(process.returncode==0 and "Stopping!" in data and names==expected and "WINDOW hidden" in events and
        "CLICK create.menu.configure" in events and "RESULT rendered" in events and
        not any((lab/"saves").glob("*/level.dat")))
    result={"runtime":"layerport121","target":"1.21.1","kind":"client-demo-menu","java_release":release,
            "loader_sha256":server.sha(loader),"mods":{p.name:server.sha(p) for p in [*mods,helper]},
            "verified":names,"events":events,"exit":process.returncode,"errors":errors[:8],
            "status":"failed" if not ok else "inspect" if errors else "verified-menus"}
    if ponder:
        events=re.findall(r"LP_PONDER_([^\r\n]+)",data)
        names=re.findall(r"LP_PONDER_FRAME (\S+)",data)
        ok=(process.returncode==0 and "Stopping!" in data and "LP_MENU_WINDOW hidden" in data and
            "CLICK menu.playdemo" in events and "LP_PONDER_DEMO local" in data and
            "LP_PONDER_RESULT rendered" in data and "net.createmod.ponder.foundation.ui.PonderUI" in data and
            names==["world","ingot","stroke","sheet","belts"] and
            (lab/"saves/Demo_World/level.dat").is_file())
        result.update(kind="client-demo-ponder",events=events,verified=names,
                      status="failed" if not ok else "inspect" if errors else "verified-ponder")
        if ok:
            try:
                result["cycles"]=demo.verify_ponder(events)
                result["demo"]=demo.rendering(lab)
                if not result["demo"]["hidden"] or not result["demo"]["integrated"]:
                    raise AssertionError("Unclean exit or visible window")
            except (AssertionError,ValueError,KeyError,OSError) as exc:
                result.update(status="failed",reason=str(exc))
    if machine:
        names=re.findall(r"LP_LIVE_FRAME (\S+)",data)
        events=re.findall(r"LP_(?:LIVE|PONDER)_([^\r\n]+)",data)
        ok=(process.returncode==0 and "Stopping!" in data and "LP_MENU_WINDOW hidden" in data and
            "CLICK menu.playdemo" in events and "LP_PONDER_DEMO local" in data and "LP_LIVE_RESULT rpm=128" in data and
            names==["world","running","ingot","stroke","sheet","stopped","restored"])
        result.update(kind="client-demo-live",events=events,verified=names,
                      status="failed" if not ok else "inspect" if errors else "verified-live")
        result["shaders"]=shaders
        if ok:
            try:
                result["demo"]=demo.rendering(lab)
                result["machine"]=demo.live(lab,events)
                if any(p.name in {matrix.MODS[k]["filename"] for k in ("power20","power21")} for p in mods):
                    demo.verify_power_icons(events)
                if {matrix.MODS[k]["filename"] for k in ("createadd","jei21")} <= {p.name for p in mods}:
                    demo.verify_crafts_pages(events)
                if any(p.name==matrix.MODS["extruder20"]["filename"] for p in mods) and "extruder" not in result["machine"]:
                    raise AssertionError("No mixed Forge machine observation")
                if "extruder" in result["machine"] and any(p.name==matrix.MODS["jei21"]["filename"] for p in mods):
                    demo.verify_pages(events)
                    if "TX_RETURN title" in events:
                        demo.verify_history(events,result["machine"])
                if rejoin:
                    demo.verify_rejoin(events)
                if any(p.name==matrix.MODS["ender20"]["filename"] for p in mods) and "transmitter" not in result["machine"]:
                    raise AssertionError("Missing original transmitter GUI or saved channel")
                if "transmitter" in result["machine"] and "TX_RELEASED maps=30" not in events:
                    raise AssertionError("Channel references retained across server sessions")
                if "transmitter" in result["machine"] and not {"CLICK menu.returnToMenu","TX_RETURN title"}<=set(events):
                    raise AssertionError("Did not return to the title screen")
                demo.verify_renderer(events,any(p.name.startswith("sodium-neoforge-") for p in mods),
                                     any(p.name.startswith("iris-neoforge-") for p in mods),shaders)
                if not any(re.fullmatch(r"BUFFER factory=\S+ initialized=true retained=true",s) for s in events):
                    result["status"]="inspect"
                if result["demo"]["gl_errors"]!=len(result["demo"]["glsl_versions"]):
                    result["status"]="inspect"
            except (AssertionError,ValueError,KeyError,OSError) as exc:
                result.update(status="failed",reason=str(exc))
    if native is not None:
        result["runtime"]="neo"
        del result["loader_sha256"]
    (lab/"trial.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print(result["status"],events,flush=True)
    return result


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--lab",required=True,type=Path)
    cli.add_argument("--loader",type=Path,default=server.LOADER)
    cli.add_argument("--mods",type=Path,default=server.ROOT/".build/originals")
    cli.add_argument("--cache",type=Path,default=server.ROOT/".build/game-cache")
    cli.add_argument("--case",default="create-client",
                      choices=("create-client","palette-21-client","power-20-client","power-21-client","power-20-mixed-client","create-jei-client","extruder-20-client","extruder-20-jei-client","transmission-20-client","gearwork-33-client","gearwork-34-client","gearwork-39-client","crafts-20-client","electrical-20-client","factory-client","factory-client-24",
                              "create-sodium-client","create-iris-client","create-iris-beta-client",
                              "gearwork-base-client","gearwork-terrain-client","gearwork-28-client",
                              "gearwork-29-client","gearwork-30-client","gearwork-32-client"))
    cli.add_argument("--offline",action="store_true")
    cli.add_argument("--timeout",type=int,default=420,
                     help="Maximum seconds to wait for the client process, including cold startup")
    activity=cli.add_mutually_exclusive_group()
    activity.add_argument("--palette",action="store_true",help="Inspect final models for Gearwork 39 color variants in the demo menu")
    activity.add_argument("--ponder",action="store_true",help="Play the built-in Create press tutorial in a new local demo world")
    activity.add_argument("--machine",action="store_true",help="Observe a real press on both sides of a new local demo world")
    cli.add_argument("--shaders",action="store_true",help="Enable and independently verify the test shader pack with --machine and Iris")
    cli.add_argument("--rejoin",action="store_true",help="Return to the title and re-open the local world to check JEI session ownership")
    cli.add_argument("--native",type=Path,help="Use the original backend and verified libraries from a 21.1.268 installation")
    a=cli.parse_args()
    if a.palette and a.case not in ("gearwork-39-client","palette-21-client"):
        cli.error("--palette needs the complete Gearwork 39 pack or its six-mod palette control")
    if a.rejoin and (not a.machine or not {"ender20","extruder20","jei21"}.issubset(matrix.CASES[a.case]["mods"])):
        cli.error("--rejoin requires --machine and both Forge machines with JEI")
    if a.shaders and (not a.machine or not any(key.startswith("iris") for key in matrix.CASES[a.case]["mods"])):
        cli.error("--shaders requires --machine and an Iris case")
    a.mods.mkdir(parents=True,exist_ok=True)
    if a.native and any("neoforge" not in matrix.MODS[k]["loaders"] or "1.21.1" not in matrix.MODS[k]["game_versions"]
                        for k in matrix.CASES[a.case]["mods"]):
        cli.error("The mixed profile contains mods outside the native control's ecosystem")
    if a.timeout<=0:
        cli.error("--timeout must be positive")
    inputs=[matrix.download(key,a.mods.resolve(),a.offline) for key in matrix.CASES[a.case]["mods"]]
    result=run(a.lab.resolve(),a.cache.resolve(),a.loader.resolve(),inputs,a.cache.resolve()/"test-assets",
               a.offline,a.ponder,a.native.resolve() if a.native else None,a.machine,a.shaders,a.rejoin,a.timeout,
               palette=a.palette)
    if a.palette and result["status"]=="verified-menus":
        import palette
        palette.report(a.lab.resolve())
    raise SystemExit(0 if result["status"] in ("verified-menus","verified-ponder","verified-live") else 1)
