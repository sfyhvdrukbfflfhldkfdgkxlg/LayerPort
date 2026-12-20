"""Install into a NEW test directory and drive the installed Windows shortcuts. Never pass a live game folder."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

import gearwork
import gui
import matrix
import persistence
import server
import transmission


def info(root):
    meta=json.loads((root/"Gearwork.json").read_bytes())
    version=root/".minecraft/versions"/meta["id"]
    loader,=(root/".minecraft/libraries/io/layerport/layerport").glob("*/*.jar")
    if meta["loader_sha256"]!=server.sha(loader):
        raise AssertionError("Installed loader changed")
    for key,folder in (("-client",version),("",root/"server")):
        if meta["pack"].startswith("expedition-") and meta["pack"]+key not in matrix.CASES: key=""
        expected={matrix.MODS[k]["filename"]:matrix.MODS[k]["sha256"]
                  for k in matrix.CASES[meta["pack"]+key]["mods"]}
        found={p.name:server.sha(p) for p in (folder/"mods").glob("*.jar")}
        if found!=expected:
            raise AssertionError(f"Original mod mismatch in {folder.name}")
    return version,loader


def launcher(root,work):
    hmcl,=root.glob("HMCL-*.jar")
    meta=json.loads((root/"Gearwork.json").read_bytes())
    release=json.loads((server.ROOT/"installer/platform.lock.json").read_bytes())["hmcl"]
    if hmcl.name!=release["filename"] or server.sha(hmcl)!=release["sha256"]:
        raise AssertionError("Unexpected HMCL release")
    work.mkdir(parents=True,exist_ok=False)
    subprocess.run(["javac","--release","21","-proc:none","-cp",hmcl,"-d",work,
                    server.ROOT/"tests/launcher/HmclLayout.java"],cwd=work,check=True)
    probe=subprocess.run([root/"runtime/21/bin/java.exe",f"-Duser.home={work}","-Djava.awt.headless=true",
                          "-Dstdout.encoding=UTF-8","-cp",os.pathsep.join(map(str,[work,hmcl])),
                          "HmclLayout",root,meta["id"],meta["target"]],cwd=work,stdout=subprocess.PIPE,timeout=60,check=True)
    out=probe.stdout.decode("utf-8","replace").replace("\r\n","\n")
    match=re.search(r"^LP_HMCL_RESOLVED versions=2 entry=io\.layerport\.boot\.Boot game="+re.escape(meta["target"])+
                    r" libraries=\d+ layerport=1$",out,re.M)
    if not match:
        raise AssertionError(out[-320:])
    print(match[0],flush=True)
    (work/"verified.json").write_text(json.dumps({"result":match[0],"hmcl":server.sha(hmcl),
            "loader":meta["loader_sha256"]},indent=2),encoding="ascii")


def demo(root,machine=False):
    version,loader=info(root)
    if (version/"saves").exists() or (version/"logs").exists():
        raise FileExistsError("Only a new test installation can be used")
    args=[json.loads(line) for line in (version/"demo.args").read_text().splitlines()]
    cp=[(version/p).resolve() for p in args[args.index("-cp")+1].split(";")]
    target=json.loads((root/"Gearwork.json").read_bytes())["target"]
    if target in ("26.1.2","26.4"):
        import explore
        if (not cp[0].samefile(loader) or not all(p.is_file() for p in cp) or
                not {"--demo","--disableMultiplayer","--disableChat","--offlineDeveloperMode",
                     "-Dlayerport.offline=true","-Dlayerport.cache=../../../cache"}<=set(args)):
            raise ValueError("Invalid expedition demo command")
        mods=list(sorted((version/"mods").glob("*.jar")))
        helper=explore.fixture(version,loader,cp[1:],target)
        shutil.copyfile(helper,version/"mods"/helper.name)
        with (version/"options.txt").open("a",encoding="utf-8") as options:
            options.write("\nsoundCategory_master:0.0\npauseOnLostFocus:false\nguiScale:2\n")
        flags=["-Dlayerport.exploreTrial=true","-Djava.awt.headless=true","-Dstdout.encoding=UTF-8",
               "-Dstderr.encoding=UTF-8","-Duser.language=en","-XX:ActiveProcessorCount=2"]
        flags+=explore.render_flags(version,mods,False)
        return explore.evaluate(version,loader,mods,helper,["cmd.exe","/d","/c","2-Demo.cmd","--no-pause"],
                                root,{"JDK_JAVA_OPTIONS":" ".join(flags)},target=target)
    if (not cp[0].samefile(loader) or not all(p.is_file() for p in cp) or
            not {"--demo","--disableMultiplayer","--disableChat","--layerportPortable"}<=set(args)):
        raise ValueError("Invalid demo command")
    mods=list(sorted((version/"mods").glob("*.jar")))
    helper=gui.fixture(version,root/"cache",loader,cp[1:])
    shutil.copyfile(helper,version/"mods"/helper.name)
    flags=["-Dlayerport.menuTest=true","-Dlayerport.ponderTrial=true","-Djava.awt.headless=true",
           "-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8","-XX:ActiveProcessorCount=2"]
    if machine:
        flags.append("-Dlayerport.livePress=true")
        names={p.name for p in mods}
        if matrix.MODS["power20"]["filename"] in names:
            flags.append("-Dlayerport.livePowerIcons=true")
        if matrix.MODS["extruder20"]["filename"] in names:
            flags.append("-Dlayerport.liveExtruder20=true")
            if matrix.MODS["jei21"]["filename"] in names:
                flags.append("-Dlayerport.liveJEI=true")
        if matrix.MODS["ender20"]["filename"] in names:
            flags.append("-Dlayerport.liveTransmitter20=true")
        if {matrix.MODS[k]["filename"] for k in ("createadd","jei21")}<=names:
            flags.append("-Dlayerport.liveCrafts20=true")
            if {matrix.MODS[k]["filename"] for k in ("extruder20","ender20")}<=names:
                flags.append("-Dlayerport.rejoin=true")
    env={**os.environ,"ALSOFT_DRIVERS":"null","JDK_JAVA_OPTIONS":" ".join(flags)}
    # Invoke the exact same shortcut and @file as the user, with only the test observer added.
    release=server.java_runtime("1.21.1",root/"runtime/21/bin/java.exe")
    with (version/"verify.log").open("xb") as log:
        proc=subprocess.run(["cmd.exe","/d","/c","2-Demo.cmd","--no-pause"],cwd=root,stdin=subprocess.DEVNULL,
                            stdout=log,stderr=subprocess.STDOUT,env=env,timeout=660)
    result=gui.evaluate(version,loader,mods,helper,proc,not machine,machine,
                        rejoin="-Dlayerport.rejoin=true" in flags,release=release)
    if result["status"]!=("verified-live" if machine else "verified-ponder"):
        raise AssertionError("Installed demo failed. See verify.log")
    return result


def dedicated(root,accept):
    _,loader=info(root)
    folder=root/"server"
    if any((folder/f).exists() for f in ("world","logs","eula.txt")):
        raise FileExistsError("Only a new test installation can be used")
    if not accept:
        raise ValueError("The test requires --accept-eula")
    if (folder/loader.name).read_bytes()!=loader.read_bytes():
        raise AssertionError("Server loader differs")
    config=(folder/"server.properties").read_text()
    if not all(name in config.splitlines() for name in
               ("server-ip=127.0.0.1","online-mode=true","enable-rcon=false","enable-query=false")):
        raise AssertionError("Server must be private")
    port=server.free_port()
    config=config.replace("server-port=25565",f"server-port={port}")
    target=json.loads((root/"Gearwork.json").read_bytes())["target"]
    # No players join this private console test. Modern dedicated servers otherwise
    # pause generation after 60s, including forceloaded chunks and Chunky jobs.
    if target in ("26.1.2","26.4"):
        config+="\npause-when-empty-seconds=-1\n"
    (folder/"server.properties").write_text(config+"\nlevel-seed=314159265\nmax-tick-time=120000\n",encoding="ascii")
    (folder/"eula.txt").write_text("eula=true\n",encoding="ascii")
    probe=gearwork.probe
    if target in ("26.1.2","26.4"):
        import combined
        probe=combined.cross if target=="26.1.2" else combined.voyager
    runtime=root/f"runtime/{server.GAMES[target]['java']}/bin/java.exe"
    row={"java_release":server.java_runtime(target,runtime),
         "runtime":"layerport121" if target=="1.21.1" else "layerport","target":target,
         "probe":probe.__module__+"."+probe.__name__,"natural":True,
         "loader_sha256":server.sha(loader),"mods":{p.name:server.sha(p)for p in (folder/"mods").glob("*.jar")},
         "runs":[]}
    try:
        for i in range(2):
            start=time.monotonic()
            with server.Server(folder,["cmd.exe","/d","/c",r"..\3-Server.cmd","--no-pause"],f"boot-{i}",520) as host:
                probe(host,target,i)
            if target=="1.21.1":
                output=folder/f"transmission-{i}.json"
                state=json.loads(output.read_bytes())
                state["disk"]=transmission.stored(folder,i)
                output.write_text(json.dumps(state,indent=2),encoding="ascii")
                stored=persistence.check(folder,i)
                if stored:
                    (folder/f"storage-{i}.json").write_text(json.dumps(stored,indent=2),encoding="utf-8")
            errors=[line for line in host.lines if re.search(
                r"/(?:ERROR|FATAL)\]|^Exception in thread|An unexpected error occurred trying to execute|Failed to reload",line)]
            row["runs"].append({"exit":host.process.returncode,"ready_s":host.ready,"errors":errors,
                "total_s":round(time.monotonic()-start,3),"level_sha256":server.sha(folder/"world/level.dat")})
            if errors:
                raise AssertionError(errors[:4])
        row["status"]="passed"
    except Exception as exc:
        row.update(status="failed",reason=str(exc))
        raise
    finally:
        (folder/"trial.json").write_text(json.dumps(row,indent=2),encoding="utf-8")
    print("Installed server passed",[r["ready_s"] for r in row["runs"]],flush=True)
    return row


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--setup",type=Path,required=True)
    cli.add_argument("--lab",type=Path,required=True)
    cli.add_argument("--source",type=Path)
    cli.add_argument("--offline",action="store_true")
    cli.add_argument("--from-formats",action="store_true",
                     help="Use the clean Gearwork 39 test instance just created by setup_formats.py")
    cli.add_argument("--accept-eula",action="store_true",required=True)
    cli.add_argument("--machine",action="store_true")
    a=cli.parse_args()
    base=a.lab.resolve()
    exe=a.setup.resolve()
    if a.from_formats:
        import gearwork_receipt as delivery
        if a.source or a.offline or not a.machine or exe.name!=delivery.STEM+".jar":
            cli.error("Use the Gearwork 39 setup JAR, --machine and the completed --lab without install options")
        root=base/"测试 Install"
        report=delivery.read(base/"format-result.json")
        delivery.verify_installers(exe.parent,report)
        delivery.snapshot(root,exe,base/"clean.json")
    else:
        base.mkdir(exist_ok=False,parents=True)
        root=base/"整合包 QA"
        command=["java","-jar",exe] if exe.suffix.lower()==".jar" else [exe]
        install=[*command,"--install",root,*(["--source",a.source.resolve()] if a.source else []),
                 *(["--offline"] if a.offline else [])]
        subprocess.run(install,check=True)
        subprocess.run([*command,"--verify",root],check=True)
        import setup_formats
        occupied="已有完整实例" if exe.suffix.lower()==".jar" else "已有安装完成的实例"
        setup_formats.run(command,*install[len(command):],expected_error=occupied)
    launcher(root,base/"profile")
    dedicated(root,a.accept_eula)
    demo(root,a.machine)
