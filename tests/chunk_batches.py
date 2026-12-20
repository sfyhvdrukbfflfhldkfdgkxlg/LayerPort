"""Compare a square of forced chunks with five rows in fresh, independent Expedition worlds."""
import argparse
import hashlib
import json
import math
import os
import re
import shutil
import statistics
import sys
import time
from pathlib import Path

import region
import server
import terrain_versions as terrain
from status import status
from receipt import require


TARGET="26.1.2"
CASE="expedition-2612-cross"
POINT={"x":-400,"y":None,"z":368,"kind":"structure","selector":"#nova_structures:taverns",
       "dimension":"overworld"}
SQUARE=[(x,z) for z in range(21,26) for x in range(-27,-22)]
LOCK=json.loads(Path(__file__).with_name("mods.lock.json").read_bytes())
CASES=json.loads(Path(__file__).with_name("cases.json").read_bytes())


def world_state(directory):
    world=directory/"world"
    sections=[]
    for x,z in SQUARE:
        chunk=region.chunk(world,x,z)
        if chunk["Status"]!="minecraft:full" or chunk["DataVersion"]!=4790:
            raise ValueError(f"Incomplete chunk {x} {z}")
        sections.append((x,z,[(s["Y"],s.get("biomes",{}).get("palette",[]))
                               for s in chunk["sections"]]))
    state=terrain.snapshot(world,{"nova_structures":POINT})
    tavern=state["nova_structures"]["starts"]["nova_structures:tavern_acacia"]
    return {"full_chunks":len(sections),"tavern":tavern,
            "biome_palette_sha256":hashlib.sha256(json.dumps(sections,sort_keys=True).encode()).hexdigest()}


def tick(s):
    answer=s.command("time query gametime",r"time is \d+",150)
    return int(re.search(r"time is (\d+)",answer)[1])


def force(s,width):
    started=time.monotonic()
    results=[]
    for i in range(0,len(SQUARE),width):
        batch=SQUARE[i:i+width]
        x0,z0=batch[0]
        x1,z1=batch[-1]
        before=tick(s)
        start=time.monotonic()
        s.command(f"forceload add {16*x0} {16*z0} {16*x1} {16*z1}",
                  rf"Marked {width} chunks",150)
        # All positions must actually reach the loaded state. Wait for another
        # server tick afterwards, even if the game accepted every command at once.
        terrain.loaded(s,{f"zone_{i+j}":{"x":x*16,"z":z*16,"dimension":"overworld"}
                          for j,(x,z) in enumerate(batch)})
        last=tick(s)
        limit=time.monotonic()+120
        while time.monotonic()<limit:
            time.sleep(.1)
            now=tick(s)
            if now>last:
                break
        else:
            raise TimeoutError("Game clock stopped")
        results.append({"chunks":width,"elapsed_s":round(time.monotonic()-start,3),
                        "ticks":now-before})
    return {"batches":results,"elapsed_s":round(time.monotonic()-started,3)}


def observe(folder,jar,cache,archives,width,accept):
    port=server.make_world(folder,TARGET,archives,accept,natural=True)
    props=folder/"server.properties"
    config=props.read_text(encoding="ascii")
    for key,value in (("view-distance",6),("simulation-distance",5),("spawn-protection",16)):
        config=re.sub("^"+key+r"=\d+$",f"{key}={value}",config,flags=re.M)
    props.write_text(config,encoding="ascii")
    cmd=[server.vm(TARGET),"-Xms384m","-Xmx2640m","--enable-native-access=ALL-UNNAMED",
         "-Dfile.encoding=UTF-8","-Duser.language=en","-Dlayerport.offline=true",
         f"-Dlayerport.cache={cache}","-jar",str(jar),"server","--target",TARGET,"--","nogui"]
    with server.Server(folder,cmd,"boot-0",520) as s:
        # The same command and position are used before either loading strategy.
        line=s.command("execute in minecraft:overworld positioned 0 90 0 run locate structure "+POINT["selector"],
                       r"nearest .* is at \[",150)
        if "nova_structures:tavern_acacia" not in line or "[-400, ~, 368]" not in line:
            raise ValueError("Unexpected tavern location: "+line)
        tick(s)
        time.sleep(.2)
        tick(s)
        first=len(s.lines)
        result=force(s,width)
        s.command("save-all flush","Saved the game",150)
        last=len(s.lines)
        info=status(port)
        if TARGET not in info["version"]["name"] or info["players"]!=0:
            raise ValueError("Unexpected server status")
        result["status"]=info
    if any(re.search(r"/(?:ERROR|FATAL)\]|^Exception in thread",l) for l in s.lines):
        raise AssertionError("Review the trial log")
    warnings=[(i,int(m[1])) for i,l in enumerate(s.lines) if (m:=re.search(r"Can't keep up! .*Running (\d+)ms",l))]
    result.update(ready_s=s.ready,exit=s.process.returncode,log_sha256=server.sha(folder/"boot-0.log"),
                  world_sha256=server.sha(folder/"world/level.dat"),world=world_state(folder),
                  behind_ms=[v for _,v in warnings],load_behind_ms=[v for i,v in warnings if first<=i<last])
    return result


def validate_measurement(run,size):
    """Check all recorded timing and status fields, including ones not printed to the server log."""
    def duration(value):
        return type(value) in (int,float) and math.isfinite(value) and value>0
    state=run["status"]
    require(type(run["exit"]) is int and run["exit"]==0 and
            type(state["players"]) is int and state["players"]==0 and
            type(state["ping_ms"]) in (int,float) and math.isfinite(state["ping_ms"]) and
            state["ping_ms"]>=0 and state["version"]=={"name":TARGET,"protocol":775},
            "Invalid server status")
    batches=run["batches"]
    require([r["chunks"] for r in batches]==[size]*(25//size) and all(
        type(r["ticks"]) is int and r["ticks"]>0 and duration(r["elapsed_s"]) for r in batches),
        "Incomplete chunk batches")
    require(duration(run["ready_s"]) and duration(run["elapsed_s"]) and
            -.004<=run["elapsed_s"]-sum(r["elapsed_s"] for r in batches)<2,
            "Incorrect aggregate duration")
    delay=run["load_behind_ms"]
    require(all(type(d) is int and d>0 for d in run["behind_ms"]+delay) and
            any(run["behind_ms"][n:n+len(delay)]==delay for n in range(len(run["behind_ms"])+1)),
            "Unexpected lag record")


def audit_trial(folder,run,width,inputs):
    """Replay the observable part of a trial without running Java or touching the save."""
    validate_measurement(run,width)
    props=set((folder/"server.properties").read_text(encoding="ascii").splitlines())
    require({"level-seed=314159265","view-distance=6","simulation-distance=5",
             "online-mode=true","server-ip=127.0.0.1"}<=props,"Trial world settings changed")
    require({p.name:server.sha(p) for p in (folder/"mods").glob("*.jar")}==inputs,
            "Trial mods changed")
    log=folder/"boot-0.log"
    require(server.sha(log)==run["log_sha256"] and
            server.sha(folder/"world/level.dat")==run["world_sha256"],"Trial log or level.dat changed")
    lines=log.read_text(encoding="utf-8").splitlines()
    require(not any(re.search(r"/(?:ERROR|FATAL)\]|^Exception in thread",l) for l in lines),
            "Trial contains errors")
    require(run["exit"]==0 and any("Stopping server" in l for l in lines) and
            any("All dimensions are saved" in l for l in lines),"Incomplete shutdown")
    marks=[(i,m.groups()) for i,l in enumerate(lines) if (m:=re.search(
        r"Marked (\d+) chunks in minecraft:overworld from \[(-?\d+), (-?\d+)\] to \[(-?\d+), (-?\d+)\]",l))]
    saves=[i for i,l in enumerate(lines) if l.endswith("Saved the game")]
    clocks=[(i,int(m[1])) for i,l in enumerate(lines) if (m:=re.search(r"The game time is (\d+) tick",l))]
    require(len(saves)==1 and len(marks)==len(run["batches"])==25//width and
            len(clocks)>=2+3*len(marks),"Incomplete command trace")
    for j,(idx,coords) in enumerate(marks):
        start=j*width
        stop=marks[j+1][0] if j+1<len(marks) else saves[0]
        expected=[width,*SQUARE[start],*SQUARE[start+width-1]]
        require(list(map(int,coords))==expected and idx<stop,"Unexpected forced area")
        zones=[int(m[1]) for l in lines[idx:stop] if (m:=re.search(r"\[Server\] LP_CHUNK_zone_(\d+)$",l))]
        # A slow server may answer a retried query twice.
        require(sorted(set(zones))==list(range(start,start+width)),"Missing loaded chunk")
        before=[t for i,t in clocks if i<idx]
        after=[t for i,t in clocks if idx<i<stop]
        if j+1<len(marks):
            after=after[:-1]  # Next batch's initial query.
        batch=run["batches"][j]
        require(before and len(after)>=2 and after[-1]>after[0] and batch["chunks"]==width and
                batch["ticks"]==after[-1]-before[-1],"Batch clock mismatch")
    delays=[(i,int(m[1])) for i,l in enumerate(lines) if (m:=re.search(r"Can't keep up! .*Running (\d+)ms",l))]
    require([d for _,d in delays]==run["behind_ms"] and
            [d for i,d in delays if clocks[1][0]<i<saves[0]]==run["load_behind_ms"],
            "Lag warnings do not match the server log")
    require(world_state(folder)==run["world"],"Saved chunks differ from the measured trial")


def audit(lab,data,order):
    require(data["target"]==TARGET and data["seed"]==314159265 and
            data.get("order",order)==order and data["inputs"]==
            {LOCK[k]["filename"]:LOCK[k]["sha256"] for k in CASES[CASE]["mods"]},
            "Unexpected target, seed, order or mod selection")
    runs=data["runs"]
    require(len(runs)<=len(order),"Unexpected extra trials")
    for i,run in enumerate(runs):
        name=run.get("directory",f"trial-{i}")
        require(re.fullmatch(f"trial-{i}(?:-retry-[1-9][0-9]*)?",name) and
                (lab/name).resolve(strict=True).parent==lab.resolve(strict=True),"Unsafe trial folder")
        audit_trial(lab/name,run,order[i],data["inputs"])
        require(run["world"]==runs[0]["world"],"Trial worlds disagree")
    print("Verified logs and saves for",len(runs),"trials",flush=True)


def runtime_identity():
    vm=shutil.which(server.vm(TARGET))
    require(vm is not None,"Java not found")
    java=Path(vm).resolve(strict=True)
    files={"java":server.sha(java)}
    home=java.parent.parent
    for name in ("release","bin/server/jvm.dll","lib/server/libjvm.so","lib/server/libjvm.dylib"):
        if (home/name).is_file():
            files[name]=server.sha(home/name)
    # Options may contain private JVM properties. Never copy their values to the results.
    options=[os.getenv(k,"") for k in ("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS")]
    return {"platform":sys.platform,"files":files,
            "options_sha256":hashlib.sha256(json.dumps(options).encode()).hexdigest()}


def compare(lab,cache,jar,mods,accept,order,resume=False):
    if not accept:
        raise ValueError("Read and accept the Minecraft EULA before starting local worlds")
    trials=[]
    archives=[]
    for key in CASES[CASE]["mods"]:
        item=LOCK[key]
        f=mods/item["filename"]
        if server.sha(f)!=item["sha256"]:
            raise ValueError("Wrong original "+f.name)
        archives.append(f)
    runtime=runtime_identity()
    if not resume:
        lab.mkdir(exist_ok=False,parents=True)
    data={"target":TARGET,"seed":314159265,"loader_sha256":server.sha(jar),
          "inputs":{a.name:server.sha(a) for a in archives},"runs":trials,
          "order":order,"runtime":runtime}
    output=lab/"results.json"
    def checkpoint():
        temp=lab/f"results-{os.getpid()}.tmp"
        with temp.open("x",encoding="ascii",newline="\n") as stream:
            json.dump(data,stream,indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temp,output)
    if resume:
        saved=json.loads(output.read_bytes())
        require(dict(saved,runs=[])==data,"Resume requires identical Java, loader, mods, seed and order")
        audit(lab,saved,order)
        trials.extend(saved["runs"])
    else:
        checkpoint()
    for i,width in enumerate(order):
        if i<len(trials):
            continue
        require(runtime_identity()==runtime and server.sha(jar)==data["loader_sha256"],
                "The Java runtime or loader changed between trials")
        folder=lab/f"trial-{i}"
        retry=0
        while folder.exists():
            retry+=1
            folder=lab/f"trial-{i}-retry-{retry}"
        print("Starting",i,width,flush=True)
        result=observe(folder,jar,cache,archives,width,accept)
        result["directory"]=folder.name
        audit_trial(folder,result,width,data["inputs"])
        trials.append(result)
        if result["world"]!=trials[0]["world"]:
            raise ValueError("Inspect changed tavern or biome palettes across strategies")
        checkpoint()
        print("Verified",i,result["elapsed_s"],result["load_behind_ms"],result["world"]["full_chunks"],
              result["world"]["tavern"]["blocks"]["matched"],flush=True)


def summary(data,reference):
    """Verify all four runs against the installed server and regenerate the evidence table."""
    expected={LOCK[k]["filename"]:LOCK[k]["sha256"] for k in CASES[CASE]["mods"]}
    originals={r["name"]:r["sha256"] for r in reference["inputs"] if r["role"]=="original"}
    require(data["target"]==reference["target"]==TARGET and data["seed"]==314159265 and
            data["inputs"]==originals==expected and data["loader_sha256"]==reference["loader_sha256"]
            and reference["status"]=="passed","Chunk comparison inputs changed")
    title="| 顺序 | 每批区块 | 就绪用时 / 秒 | 加载全部区块 / 秒 | 加载和保存时最大落后 / 秒 |"
    lines=[title,"| ---: | ---: | ---: | ---: | ---: |"]
    runs=data["runs"]
    require(len(runs)==4,"Expected paired trials with order reversal")
    require(data.get("order",[25,5,5,25])==[25,5,5,25],"Unexpected trial order")
    expected_tavern=reference["observations"]["locations-1"]["nova_structures"]["starts"]["nova_structures:tavern_acacia"]
    for key in ("log_sha256","world_sha256"):
        hashes={r[key] for r in runs}
        require(len(hashes)==4 and all(re.fullmatch("[0-9a-f]{64}",h) for h in hashes),
                "Missing or repeated trial digest")
    for i,(run,size) in enumerate(zip(runs,(25,5,5,25)),1):
        state=run["world"]
        require(state==runs[0]["world"] and state["full_chunks"]==25 and state["tavern"]==expected_tavern and
                re.fullmatch("[0-9a-f]{64}",state["biome_palette_sha256"]),"Changed tavern, biomes or chunks")
        validate_measurement(run,size)
        delay=run["load_behind_ms"]
        high=f"{max(delay)/1000:.3f}" if delay else "无警告"
        lines.append(f'| {i} | {size} | {run["ready_s"]:.3f} | {run["elapsed_s"]:.3f} | {high} |')
    return "\n".join(lines)


def means(data):
    """Mean of the per-run peaks, not an average over individual warnings."""
    def group(width):
        runs=[run for run in data["runs"] if run["batches"][0]["chunks"]==width]
        require(len(runs)==2 and all(run["load_behind_ms"] for run in runs),
                "A run without a warning has no measured peak")
        return (statistics.mean(run["elapsed_s"] for run in runs),
                statistics.mean(max(run["load_behind_ms"]) for run in runs)/1000)
    square,one=group(25)
    rows,five=group(5)
    return (f"一次请求整片的两次平均耗时为 {square:.3f} 秒，分成五行时为 {rows:.3f} 秒。"
            f"各次最大落后的平均值分别为 {one:.3f} 秒和 {five:.3f} 秒。")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--lab",type=Path,required=True)
    parser.add_argument("--cache",type=Path)
    parser.add_argument("--loader",type=Path)
    parser.add_argument("--mods",type=Path)
    parser.add_argument("--accept-eula",action="store_true")
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument("--resume",action="store_true",help="Check completed trials, then continue in fresh folders")
    mode.add_argument("--audit",action="store_true",help="Read back logs and saves only. Does not start a server")
    parser.add_argument("--order",nargs="+",type=int,choices=(5,25),default=[25,5,5,25])
    args=parser.parse_args()
    if args.audit:
        saved=json.loads((args.lab/"results.json").read_bytes())
        audit(args.lab,saved,args.order)
        require(len(saved["runs"])==len(args.order),"Interrupted comparison")
        raise SystemExit(0)
    if not all((args.accept_eula,args.cache,args.loader,args.mods)):
        parser.error("Running trials requires --accept-eula, --cache, --loader and --mods")
    compare(args.lab.resolve(),args.cache.resolve(),args.loader.resolve(),args.mods.resolve(),
            args.accept_eula,args.order,args.resume)
