"""Run Create's actual packaged GameTests via the vanilla test command. Test helper only."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time
import zipfile

import server
import status

# Independent baseline from a normal 21.1.268 install with the locked Create release.
# Hash names, template identities, required/manual flags, tick limits and attempt counts.
BASELINE = "eec9e503d41ae295fa40eb5c2582ffd2d89a88d79732f7d352003bb2d830fd0f"


def verify_inventory(cases):
    suite = {name:{k:v for k,v in entry.items() if k != "reports"} for name,entry in cases.items()}
    digest = hashlib.sha256(json.dumps(suite,sort_keys=True,separators=(",",":")).encode("ascii")).hexdigest()
    if len(suite) != 64 or digest != BASELINE:
        raise AssertionError(f"Create 6.0.10 GameTest set differs from native baseline: {len(suite)} tests, {digest}")


def helper(profile, output, fixture="gametest", artifact_name="layerport-gametests-1.0.0.jar",extra=()):
    lock = json.loads((server.ROOT / "src/main/resources/neo-api-1.21.1.json").read_bytes())
    paths = []
    for item in lock.values():
        path = profile/item["file"]
        if server.sha(path) != item["sha256"]:
            raise ValueError(f"Unverified dependency {path}")
        paths.append(str(path))
    source = server.ROOT / "tests" / fixture
    paths.extend(str(p) for p in extra)
    target = output/"reporter-classes"
    target.mkdir(parents=True,exist_ok=False)
    subprocess.run(["javac","--release","21","-proc:none","-encoding","UTF-8","-cp",os.pathsep.join(paths),
                    "-d",str(target),*map(str,sorted((source/"src").rglob("*.java")))],check=True)
    artifact = output/artifact_name
    with zipfile.ZipFile(artifact,"w") as jar:
        for path in sorted(target.rglob("*.class")):
            jar.writestr(zipfile.ZipInfo(path.relative_to(target).as_posix()),path.read_bytes())
        jar.writestr(zipfile.ZipInfo("META-INF/neoforge.mods.toml"),(source/"neoforge.mods.toml").read_bytes())
    return artifact


def probe(s, version, boot):
    if boot:
        server.write_marker(s,version,boot)
        status.check(s,version,boot)
        return
    server.write_marker(s,version,boot)
    cases={}
    for line in s.lines:
        m=re.search(r"LP_GT_CASE (\S+) (\S+) (true|false) (true|false) (\d+) (\d+)",line)
        if m:
            name,template,required,manual,ticks,attempts=m.groups()
            if name in cases:
                raise AssertionError("Repeated test "+name)
            cases[name]={"template":template,"required":required=="true","manual":manual=="true",
                         "ticks":int(ticks),"attempts":int(attempts)}
    if not cases:
        raise AssertionError("No tests discovered")
    path=s.path/"gametests.json"
    path.write_text(json.dumps(cases,indent=2))
    verify_inventory(cases)
    goal={name for name,test in cases.items() if not test["manual"]}
    print(s.path.name,len(goal),"automated tests",flush=True)
    height=210 if any((s.path/"mods").glob("[Tt]erralith*.jar")) else 70
    s.command(f"execute positioned 32 {height} 32 run test runall")
    deadline=time.monotonic()+1200
    while goal:
        line=s.await_line(r"LP_GT_(?:PASS|FAIL)|Unknown or incomplete command|Incorrect argument|No tests to run",
                          min(180, max(1,deadline-time.monotonic())))
        m=re.search(r"LP_GT_(PASS|FAIL) (\S+) (\d+)(.*)",line)
        if not m:
            raise AssertionError(line)
        result,name,ms,reason=m.groups()
        if name not in goal:
            raise AssertionError("Unexpected or duplicate result "+name)
        entry=cases[name]
        entry.setdefault("reports",[]).append(dict(result=result,duration_ms=int(ms),reason=reason.strip()))
        print(s.path.name,name,result,ms,reason[:160],flush=True)
        path.write_text(json.dumps(cases,indent=2))
        goal.discard(name)
    status.check(s,version,boot)
    s.command("save-all flush","Saved the game",90)
    if sum(bool(re.search(r"^LP_GT_(?:PASS|FAIL) ",line)) for line in s.lines) != len(cases):
        raise AssertionError("Expected one report per test")
    bad=[k for k,v in cases.items() if not v["manual"] and v["reports"][-1]["result"]!="PASS"]
    if bad:
        raise AssertionError(f"{len(bad)} upstream tests failed {bad}")


def packet_helper(profile,lab,original):
    with zipfile.ZipFile(original) as mod:
        nested, = [entry for entry in mod.infolist()
                   if re.fullmatch("META-INF/jarjar/ponder-neoforge-[^/]+[.]jar",entry.filename)]
        if not 0 < nested.file_size < 128 << 20:
            raise ValueError(nested.filename)
        ponder=lab/"ponder-compile-only.jar"
        ponder.write_bytes(mod.read(nested))
    return helper(profile,lab,"protocol","layerport-protocol-1.0.0.jar",[original,ponder])


def packets(s,version,boot):
    if "LP_NET_RESULT verified" not in s.lines:
        s.await_line(r"^LP_NET_RESULT verified$",60)
    if "LP_REPORT_SUPPLIERS verified" not in s.lines:
        raise AssertionError("Missing runtime diagnostics")
    if s.path.name=="layerport121" and "LP_OPTIONAL_STACKS verified" not in s.lines:
        raise AssertionError("Missing slot migration checks")
    entries=[]
    decisions={}
    for line in s.lines:
        item=re.fullmatch(r"LP_NET_PACKET (SERVERBOUND|CLIENTBOUND) (create:\S+) (\d+) ([0-9a-f]{64})",line)
        if item:
            entries.append(dict(direction=item[1],channel=item[2],bytes=int(item[3]),sha256=item[4]))
        f=re.fullmatch(r"LP_NET_FILTER (blacklist|whitelist) iron=(\w+) copper=(\w+)",line)
        if f:
            decisions[f[1]]={"iron":f[2]=="true","copper":f[3]=="true"}
    if (len(entries)!=6 or sum(e["direction"]=="CLIENTBOUND" for e in entries)!=2 or
        len({e["channel"] for e in entries})!=5 or len({e["sha256"] for e in entries})!=6):
        raise AssertionError(entries)
    if decisions!={"whitelist":{"iron":True,"copper":False},"blacklist":{"iron":False,"copper":True}}:
        raise AssertionError(decisions)
    data={"packets":entries,"filter":decisions}
    (s.path/f"network-{boot}.json").write_text(json.dumps(data,indent=2),encoding="utf-8")
    server.write_marker(s,version,boot)
    status.check(s,version,boot)
    print(s.path.name,"verified 6 payloads on 5 channels, two filter modes",flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--accept-eula",action="store_true",required=True)
    parser.add_argument("--lab",required=True,type=Path,help="Fresh isolated directory")
    parser.add_argument("--cache",type=Path,default=server.ROOT/".build/game-cache")
    parser.add_argument("--loader",type=Path,default=server.LOADER)
    parser.add_argument("--mods",type=Path,default=server.ROOT/".build/originals")
    parser.add_argument("--offline",action="store_true")
    parser.add_argument("--startup-timeout",type=int,default=480,
                        help="Seconds allowed for the server to report readiness. GameTest tick limits are unchanged.")
    parser.add_argument("--protocol",action="store_true",
                        help="Exercise actual server packet codecs and filter menu instead of GameTests")
    parser.add_argument("--include",choices=("create","create-addition","factory","factory-mixed","factory-24","extensions","gearwork-base","gearwork-28","gearwork-29","gearwork-30","gearwork-32","gearwork-33","gearwork-34","gearwork-39"),
                        default="create")
    parser.add_argument("--native",type=Path,help="Optional root of the official 21.1.268 NeoForge dedicated install")
    a = parser.parse_args()
    if a.startup_timeout<=0:
        parser.error("--startup-timeout must be positive")
    if a.native and a.include in ("factory-mixed","factory-24","gearwork-28","gearwork-29","gearwork-30","gearwork-32","gearwork-33","gearwork-34","gearwork-39"):
        parser.error("Mixed source jars cannot be compared directly on a native-only host")
    import matrix
    import benchmark
    cache,artifact,lab = a.cache.resolve(),a.loader.resolve(),a.lab.resolve()
    lab.mkdir(parents=True,exist_ok=False)
    a.mods.mkdir(parents=True,exist_ok=True)
    mods = [matrix.download(key,a.mods.resolve(),a.offline) for key in matrix.CASES[a.include]["mods"]]
    profile = cache/"profiles/neo-21.1.268"
    if not a.offline:
        subprocess.run([server.vm("1.21.1"),f"-Dlayerport.cache={cache}","-jar",str(artifact),
                        "prepare-api","--target","1.21.1"],cwd=lab,check=True)
    if a.protocol:
        mods.append(packet_helper(profile,lab,matrix.download("cr21",a.mods.resolve(),a.offline)))
    else:
        mods.append(helper(profile,lab))
    record={}
    keys=["layerport121","neo"] if a.native else ["layerport121"]
    for key in keys:
        base=lab/key
        path=a.native.resolve() if key=="neo" else None
        terrain=a.include in ("gearwork-28","gearwork-29","gearwork-30","gearwork-32","gearwork-33","gearwork-34","gearwork-39")
        _,cmd=benchmark.prepare(base,"1.21.1",path,key,artifact,cache,mods,a.accept_eula,terrain)
        if terrain:
            cmd[cmd.index("-Xmx1300m")]="-Xmx2500m"
        cmd.insert(1,"-Dlayerport.isolatedProtocol=true" if a.protocol else "-Dlayerport.isolatedGameTest=true")
        if a.offline and key == "layerport121" and "--offline" not in cmd:
            cmd.insert(cmd.index("--"),"--offline")
        row={"runtime":key, "target":"1.21.1","java_release":server.java_runtime("1.21.1",cmd[0]),
             "mods":{p.name:server.sha(p) for p in mods},
             "probe":"create_suite.packets" if a.protocol else "create_suite.probe","runs":[]}
        if key=="layerport121":
            row["loader_sha256"]=server.sha(artifact)
        try:
            with server.Server(base,cmd,"boot-0",a.startup_timeout) as s:
                (packets if a.protocol else probe)(s,"1.21.1",0)
            errors=[line for line in s.lines if re.search(r"/(?:ERROR|FATAL)\]|^Exception in thread",line)]
            row["runs"].append({"exit":s.process.returncode,"ready_s":s.ready,"errors":errors,
                                "level_sha256":server.sha(base/"world/level.dat")})
            row["status"]="inspect" if errors else "passed"
        except Exception as e:
            row.update(status="failed",reason=str(e))
            print(str(e),flush=True)
        record[key]=row
        (base/"trial.json").write_text(json.dumps(row,indent=2),encoding="utf-8")
    (lab/"results.json").write_text(json.dumps(record,indent=2),encoding="utf-8")
    if a.protocol and a.native and all(row["status"]=="passed" for row in record.values()):
        if (lab/"layerport121/network-0.json").read_bytes()!=(lab/"neo/network-0.json").read_bytes():
            raise AssertionError("Native packet encoding or delivered filter result differs")
        print("Matched native packet bytes and menu decisions",flush=True)
    return int(any(row["status"]!="passed" for row in record.values()))


if __name__=="__main__":
    raise SystemExit(main())
