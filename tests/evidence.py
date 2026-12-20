"""Export sanitized measurements and verify an evidence directory independently of the test installations."""
import argparse
import collections
import csv
import hashlib
import io
import json
from pathlib import Path
import re

import create_suite
import server

LOCK = json.loads((Path(__file__).parent/"mods.lock.json").read_bytes())
LOCKS = {mod["sha256"]:key for key,mod in LOCK.items()}
HASH = re.compile("[0-9a-f]{64}")
GOOD = {"passed", "verified-types", "verified-registries", "verified-graphics-probe", "verified-menus",
        "verified-ponder", "verified-live", "verified-exploration"}
MEASUREMENTS = re.compile(r"(?:kinetics|industry|extensions|digital|status|terrain|endurance|factory|network|storage|materials|orbs|mending|transmission|editor|locations|chunky|excavation|scarpet|illusioner|hives|towns|inferno|treasure|anchors|thermal|keys|sunlight|grid|crafts|electrical|burner|drive|feedback|connected|power|railway|motion|sparse)-\d+\.json|gametests\.json")
ERROR = re.compile(r"/(?:ERROR|FATAL)\]|^\d{4}-\d\d-\d\d .* ERROR |^Exception in thread |Failed to reload|An unexpected error occurred trying to execute")
MARKER = re.compile(r"(?<!\w)LP_[A-Z][A-Z_0-9]{2,}\b")
STATS = re.compile(r"\[LayerPort\] (?:exit after|mixin audit|launch |verified \d|LayerPort named host|metadata-resolved|linked |converted )")
DRIVE = re.compile(r"(?i)(?:jar:|file:|/)*[a-z]:[\\/][^\s]*")
LOCAL = re.compile(r"(?i)/(?:home|Users|root|tmp)/[^\s]*")
PRIVATE = re.compile(r"(?i)accessToken|sessionId|Authorization:|password=|privatekey|BEGIN RSA|BEGIN PRIVATE KEY")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def clean(text):
    if PRIVATE.search(text):
        return "[omitted sensitive line]"
    return LOCAL.sub("<local-path>",DRIVE.sub("<local-path>",text)).replace("\x00","")[:400]


def scrub(obj):
    if isinstance(obj,dict):
        return {key:scrub(val) for key,val in obj.items()}
    if isinstance(obj,list):
        return [scrub(x) for x in obj]
    return clean(obj) if isinstance(obj,str) else obj


def encoded(data):
    return (json.dumps(data,ensure_ascii=False,indent=2,sort_keys=True)+"\n").encode("utf-8")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def log_summary(path):
    data = path.read_bytes()
    lines = data.decode("utf-8","replace").splitlines()
    def pick(pattern, limit):
        return [clean(s) for s in lines if pattern.search(s)][:limit]
    markers = collections.Counter()
    for line in lines:
        if "[Server]" in line or "LP_GPU_" in line or "LP_MEND " in line or \
                "LP_PALETTE " in line or "LP_ICONCHECK " in line or \
                line.startswith(("LP_REPORT_SUPPLIERS ","LP_OPTIONAL_STACKS ")):
            markers.update(MARKER.findall(line))
    result = dict(sha256=digest(data), lines=len(lines),
                  errors=sum(bool(ERROR.search(line)) for line in lines),
                  warnings=sum("/WARN]" in line or " [WARN] " in line for line in lines),
                  error_samples=pick(ERROR,10), warning_samples=pick(re.compile(r"/WARN\]"),4),
                  startup=pick(STATS,14), markers=markers,
                  shutdown=any("Stopping server" in line or "minecraft/Minecraft]: Stopping!" in line for line in lines),
                  test_reports=collections.Counter(m[1] for l in lines if (m:=re.match(r"^LP_GT_(PASS|FAIL) ",l))))
    models=collections.Counter(m[1] for line in lines
                               if (m:=re.search(r"Unable to load model: '([a-z0-9_.-]+):",line)))
    if models:
        result["model_load_warnings"]=models
    if motion:=[m[1] for line in lines if (m:=re.search(r"\bLP_MOTION_(?:OK|FAILED|DATA) (.*)$",line))]:
        result["motion"]=motion
    if rail:=[[int(m[1]),int(m[2])] for line in lines if (m:=re.search(r"\bLP_RAILWAY (\d+) ([01])\s*$",line))]:
        result["railway"]=rail
    if packets:=[[int(m[1]),int(m[2])] for line in lines if (m:=re.search(r"\bLP_POWER_PACKET (\d+) (\d+)\s*$",line))]:
        result["power_packets"]=packets
    if any(key.startswith("LP_TICKET_") for key in markers):
        result["ticket_totals"]=[int(m[1]) for line in lines if (m:=re.search(r"Total chunks: (\d+)\s*$",line))]
    jobs=[]
    for line in lines:
        match=re.search(r"Chunky (finished|cancelled|shutdown)\b.* loadTicks=(\d+) acquired=(\d+) released=(\d+)\s*$",line)
        if match:
            jobs.append([match[1],*map(int,match.groups()[1:])])
    if jobs:
        result["chunky_jobs"]=jobs
        issues=pick(re.compile(r"^\[LayerPort\] (?:Could not clear|Interrupted clearing) Chunky job|"
                               r"^java\.util\.concurrent\.ExecutionException:"),4)
        if issues:
            result["chunky_issues"]=issues
    if result["errors"] or not result["shutdown"]:
        result["diagnostics"]=pick(re.compile(r"\[LayerPort\] (?:FAILED|  (?:ERR|BLOCK))|Caused by: |^Exception in thread|Error loading.*recipe|^java\.[\w.]+(?:Exception|Error): "),12)
    if delay:=[int(m[1]) for line in lines if (m:=re.search(r"Can't keep up! .*Running (\d+)ms",line))]:
        result["behind_ms"]=delay
    pools=collections.Counter(m[1] for line in lines
        if (m:=re.search(r"Empty or non-existent pool: ([a-z0-9_.-]+:[a-z0-9_./-]+)",line)))
    if pools:
        result["empty_template_pools"]=pools
    counts=collections.Counter()
    for line in lines:
        if m:=re.search(r"\[LayerPort\] migrated (\d+) Forge entity gravity attributes in ([\w.-]+)",line):
            counts[m[2]]+=int(m[1])
        if "Ignoring unknown attribute 'forge:entity_gravity'" in line:
            counts["unresolved"]+=1
    if counts:
        result["gravity_attributes"]=counts
    return result


def describe_jar(name, sha, sources):
    key = LOCKS.get(sha)
    info = sources.get(sha,{})
    if not key:
        helpers={"layerport-gametests-1.0.0.jar":"_reporter","layerport-protocol-1.0.0.jar":"_protocol",
                 "layerport-menutest-1.0.0.jar":"_menutest","layerport-mending-1.0.0.jar":"_mending",
                 "layerport-explore-1.0.0.jar":"_explore",
                 "layerport-extrusion-test-1.0.0.jar":"_extrusion",
                 "layerport-rail-test-1.0.0.jar":"_rail"}
        if name in helpers:
            return dict(key=helpers[name],name=name,sha256=sha,role="test-helper")
        raise ValueError(f"Unknown input {name} sha256={sha}")
    pinned = LOCK[key]
    require(pinned["filename"]==name,(key,name,pinned["filename"]))
    entry = dict(key=key,name=name,sha256=sha,role="original",
                 catalog_version=pinned["version"],catalog_loaders=pinned["loaders"],
                 catalog_games=pinned["game_versions"],project=pinned["name"],release=pinned["release"])
    for field in ("version","source","kind","id","skipped","minecraft"):
        if field in info:
            entry["detected_"+field]=info[field]
    return entry


def export_trial(base, name, scope, limitations, runtime=None, probe=None):
    """Only copy a small allow-list of fields. Never include world data or the actual jars."""
    require(re.fullmatch(r"[a-z0-9][a-z0-9.-]{1,60}",name),name)
    path = base/"trial.json"
    original = json.loads(path.read_bytes())
    public = {k:scrub(v) for k,v in original.items() if k in {
        "target","java","java_release","runtime","probe","natural","status","loader_sha256","reason","kind","runs","verified",
          "registries","events","errors","exit","shaders"}}
    public.update(id=name, scope=scope, limitations=limitations, source_trial_sha256=server.sha(path))
    public.setdefault("java",server.GAMES[public["target"]]["java"])
    if public.get("runtime")=="forge" and public.get("runs"):
        detected=set()
        for i in range(len(public["runs"])):
            text=(base/f"boot-{i}.log").read_text(encoding="utf-8",errors="replace")
            versions=re.findall(r"ModLauncher .* starting: java version ([^ ]+) by ",text)
            require(len(versions)==1 and versions[0].split(".")[0]==str(public["java"]),name+" wrong Forge Java")
            detected.add(versions[0])
        require(len(detected)==1 and public.get("java_release",versions[0])==versions[0],name+" Forge runtime changed")
        public["java_release"]=versions[0]
    if runtime:
        require(public.get("runtime",runtime)==runtime, name+" runtime mismatch")
        public["runtime"]=runtime
    if probe:
        require(public.get("probe",probe)==probe,name+" probe mismatch")
        public["probe"]=probe
    require("runtime" in public,name+" runtime missing")
    if (base/"graphics/verify.log").is_file():
        base=base/"graphics"
    report=base/".layerport/report.json"
    sources = {}
    if report.is_file():
        obj=json.loads(report.read_bytes())
        sources={mod["sha256"]:mod for mod in obj["archives"] if "sha256" in mod}
        public["plan"]={k:obj[k] for k in ("side","discoveryMs","digest","status") if k in obj}
        public["plan"].update(archives=len(obj["archives"]),order=obj.get("order",[]),sha256=server.sha(report))
        problems=obj.get("errors",[])+[m.get("id","?")+" "+err for m in obj["archives"] for err in m.get("errors",[])]
        public["plan"]["errors"]=list(map(clean,problems[:12]))
        matrix=[m.get("id","?")+" "+note for m in obj["archives"] for note in m.get("notes",[])
                if "VersionSupportMatrix" in note or note.startswith("FMLModType ")]
        if matrix:
            public["plan"]["version_decisions"]=list(map(clean,matrix))
        backports={m["id"]:dict(source=m["source"],bytecode=m["bytecode"],method=m["backport"],
                   notes=[clean(x) for x in m.get("notes",[])]) for m in obj["archives"] if m.get("backport")}
        if backports:
            public["plan"]["backports"]=backports
    public["inputs"] = [describe_jar(f,sha,sources) for f,sha in sorted(original["mods"].items())]
    for inp in public["inputs"]:
        require(server.sha(base/"mods"/inp["name"])==inp["sha256"], name+" modified input "+inp["name"])
    public["logs"]={log.name:log_summary(log) for log in sorted(base.glob("*.log"))
                    if re.fullmatch(r"boot-\d+\.log|verify\.log",log.name)}
    public["observations"]={f.stem:scrub(json.loads(f.read_bytes())) for f in sorted(base.glob("*.json"))
                            if MEASUREMENTS.fullmatch(f.name) or re.fullmatch(r"(?:assembly|wire-order|extrusion|recipe-packet|forced|transmitter-packet|electrical-packet|power-packet)-\d+\.json",f.name)}
    if (base/"palette.json").is_file():
        import palette
        models=json.loads((base/"palette.json").read_bytes())
        expected=palette.summarize((base/"verify.log").read_text(encoding="utf-8",errors="replace"))
        expected.update(loader_sha256=public.get("loader_sha256"),log_sha256=public["logs"]["verify.log"]["sha256"],
                        trial_sha256=public["source_trial_sha256"])
        require(models==expected,name+" different post-reload model results")
        public["observations"]["palette"]=scrub(models)
        if palette.review(models):
            public.update(raw_status=public["status"],status="inspect")
    if public.get("kind")=="demo26" and public["status"]=="verified-exploration":
        info=scrub(original["world"])
        world=base/"saves/Demo_World"
        require(server.sha(world/"level.dat")==info["level_sha256"],name+" changed demo world")
        import region
        x,z=info["x"]//16,info["z"]//16
        saved=region.chunk(world,x,z)
        require(saved.get("status",saved.get("Status"))==info["status"],name+" changed demo spawn")
        public["observations"]["demo26"]=info
        if "rendering" in original:
            public["observations"]["rendering"]=scrub(original["rendering"])
        if "towns" in original:
            import towns
            config=original["towns"]
            require(towns.settings(base,not config["forest"])==config,name+" changed town config")
            public["observations"]["towns-demo"]=config
    if public.get("kind") in ("client-demo-ponder","client-demo-live") and public["status"] in ("verified-ponder","verified-live","inspect"):
        import demo
        info=demo.rendering(base)
        public["observations"]["demo"]=info
        if public["kind"]=="client-demo-live":
            public["observations"]["machine"]=demo.live(base,public["events"])
        if info["gl_api_errors"] or info["gl_errors"]!=len(info["glsl_versions"]):
            public["raw_status"]=original["status"]
            public["status"]="inspect"
    if public.get("runs") and public["target"]=="1.21.1" and public["status"] in ("passed","inspect"):
        import persistence
        last=len(public["runs"])-1
        storage=persistence.check(base,last)
        if storage:
            require(storage["level_sha256"]==public["runs"][last]["level_sha256"],name+" changed save")
            public["observations"][f"storage-{last}"]=storage
    if public.get("probe")=="connected.probe" and public["status"] in ("passed","inspect"):
        import connected
        last=len(public["runs"])-1
        saved=public["observations"][f"connected-{last}"]["disk"]
        require(connected.disk(base,public["target"],last)==saved,name+" changed Connected machines or inventory")
    if public.get("runs") and public["status"]=="passed":
        last=len(public["runs"])-1
        final=public["observations"]
        if f"scarpet-{last}" in final and "carried" in final[f"scarpet-{last}"]:
            import fabric_rules
            final["piston-disk"]=fabric_rules.carried_disk(base/"world")
        if public.get("probe") in ("crafts.probe","electrical.probe","crafter_grid.probe","loader_grid.probe"):
            import crafts, electrical, crafter_grid, loader_grid
            tests={"crafts.probe":("crafts",crafts),"electrical.probe":("electrical",electrical),
                   "crafter_grid.probe":("grid",crafter_grid),"loader_grid.probe":("sparse",loader_grid)}
            prefix,module=tests[public["probe"]]
            row=final[f"{prefix}-{last}"]
            args=(row,) if module is crafts else (row.get("base",200),) if module is crafter_grid else ()
            require(module.disk(base,public["target"],last,*args)==row["disk"],name+" changed machines on disk")
        if public.get("probe")=="rail_motion.probe":
            import rail_motion
            for boot in range(last+1):
                require(rail_motion.railway_data(base/f"tracks-{boot}.dat",boot)==final[f"motion-{boot}"]["disk"]["railway"],
                        name+" changed railway after shutdown")
            require(rail_motion.disk(base,public["target"],last)==final[f"motion-{last}"]["disk"],
                    name+" changed train, UUID tickets or freight")
        if public.get("probe")=="railway.probe":
            import railway
            require(railway.disk(base/"railway.nbt")==final[f"railway-{last}"]["saved"],
                    name+" changed saved railway fixture")
        if public.get("probe")=="power_loader.probe":
            import power_loader
            require(power_loader.disk(base,public["target"],last)==final[f"power-{last}"]["disk"],
                    name+" changed ticket or remote hopper save")
        if public.get("probe")=="burner.probe":
            import burner
            require(burner.disk(base,public["target"],last)==final[f"burner-{last}"],name+" changed burner save")
        if public.get("probe")=="drive.probe":
            import drive
            require(drive.disk(base,public["target"])==final[f"drive-{last}"]["disk"],
                    name+" motor, program, log or saved sheet changed after shutdown")
        if public.get("probe")=="feedback.probe":
            import feedback
            require(feedback.disk(base,public["target"],last)==final[f"feedback-{last}"]["disk"],
                    name+" changed feedback circuit or log after shutdown")
        if "power-packet-0" in final:
            import extrusion
            extrusion.power_source(base)
        if "electrical-packet-0" in final:
            import extrusion
            for i in range(2):
                extrusion.electrical_source(base,final[f"electrical-packet-{i}"])
        if "keys-0" in final:
            import tavern
            final["keys-disk"]=tavern.chest(base/"world")
            require(final["keys-disk"]==final[f"keys-{last}"],name+" changed vault keys after shutdown")
        if "towns-0" in final:
            import towns
            final["towns-disk"]=towns.stored(base/"world")
            if "anchors-0" in final:
                final["anchors-disk"]=towns.frames(base/"world")
            for key,expected in towns.settings(base,public["probe"]=="towns.changed").items():
                require(final[f"towns-{last}"][key]==expected,name+" changed town settings after shutdown")
        if "editor-0" in final and public["target"] in ("1.7.10","1.12.2"):
            import editor
            disk=final[f"editor-{last}"]["disk"]
            require(editor.classic_snapshot(base/"world",*disk["origin"])==disk,name+" changed classic blocks")
        if "locations-0" in final:
            import terrain_versions as terrain
            legacy=final[f"locations-{last}"].get("additionalstructures",{}).get("starts",{})
            data=terrain.snapshot(base/"world",json.loads((base/"locations.json").read_bytes()),
                                  verify_legacy=any("blocks" in start for start in legacy.values()))
            require(data==final[f"locations-{last}"],name+" changed terrain on disk")
        if "excavation-0" in final:
            import gearwork
            require(gearwork.artifacts(base)==final[f"excavation-{last}"],name+" changed temple")
        if "illusioner-0" in final:
            import gearwork
            final["illusioner-disk"]=gearwork.stored_mob(base/"world",public["target"])
        if "hives-0" in final:
            import gearwork
            final["hives-disk"]=gearwork.stored_hive(base/"world",public["target"])
        if "chunky-0" in final or public.get("probe")=="__main__.ch":
            import chunky
            final["pregen-disk"]=chunky.square(base/"world")
            if public["target"]=="26.4" and "terralith" in {x["key"] for x in public["inputs"]}:
                final["thermal-disk"]=chunky.thermal(base/"world")
    if public["status"]=="passed" and any(log.get("chunky_issues") for log in public["logs"].values()):
        public.update(raw_status="passed",status="inspect")
    validate(public)
    return public


def validate_burners(record):
    import burner
    name=record["id"]
    require(len(record["runs"])==2 and record["target"] in ("1.20.1","1.21.1"),name+" missing heat restart")
    previous={}
    for boot in range(2):
        row=record["observations"][f"burner-{boot}"]
        lines=row["lines"]
        markers=record["logs"][f"boot-{boot}.log"]["markers"]
        require(len(lines)==3 and HASH.fullmatch(row["region"]) and markers["LP_NO_WATER_HEAT"]==1 and
                markers["LP_MIX_NO_DROPS"]==1,name+" incomplete heat evidence")
        for y,fluid,heat,level,left in burner.LINES:
            actual=lines[fluid]
            ticks=actual["ticks"]
            require(markers["LP_HEAT_"+heat.upper()]==1 and
                    actual["source_mb"]==(0 if level else 1000) and actual["tank_mb"]==left and
                    actual["heat"]==heat and actual["inputs"]==({} if level else burner.INPUTS) and
                    actual["outputs"]==({burner.BRASS:2*(boot+1)} if level else {}) and
                    (10000<ticks<previous.get(fluid,12000) if level else ticks==0),name+" heat mismatch "+fluid)
            previous[fluid]=ticks


def validate_drive(record):
    """Bind the in-game Lua log to independent machine observations and the restart boundary."""
    import drive
    name=record["id"]
    require(len(record["runs"])==2 and record["target"] in ("1.20.1","1.21.1"),name+" missing motor restart")
    history=[]
    start=0
    for boot in range(2):
        row=record["observations"][f"drive-{boot}"]
        markers=record["logs"][f"boot-{boot}.log"]["markers"]
        states=row["states"]
        end=row["end_fe"]
        saved=row["disk"]
        require(markers.get("LP_DRIVE_RELOAD" if boot else "LP_DRIVE_IDLE")==1 and
                markers.get("LP_DRIVE_SHEET")==1,name+" missing press checks")
        require(row["start_fe"]==start and len(states)==len(drive.COMMANDS) and
                states[0]["energy"]==start<states[1]["energy"]<end<=drive.CAPACITY and
                all(s["energy"]==end for s in states[2:]),name+" unexpected energy transfer")
        history.append(drive.DEVICES)
        for rpm,state in zip(drive.COMMANDS,states):
            require(type(state["energy"]) is int and state["capacity"]==drive.CAPACITY and
                    state["command"]==state["reported"]==rpm and state["shaft"]==state["press"]==-rpm,
                    name+" mismatched Lua command, peripheral or press speed")
            history.append(f'state {rpm} {rpm} {state["energy"]} {drive.CAPACITY}')
        require(row["history"]==history and saved["log"]==digest(("\n".join(history)+"\n").encode("ascii"))
                and saved["program"]==digest(drive.PROGRAM.encode("ascii")) and saved["fe"]==end and
                saved["sheet"]==1 and HASH.fullmatch(saved["region"]),name+" drive history or save differs")
        start=end


def validate_feedback(record):
    import feedback
    name=record["id"]
    require(len(record["runs"])==2 and record["target"] in ("1.20.1","1.21.1"),name+" missing loaded restart")
    history=[]
    sequence=(
        [("no-input",128,0,32),("powered",128,-128,32),("drained",128,0,32),
         ("recovered",128,-128,32),("reverse",-64,64,-48)],
        [("restart-drained",-64,0,-48),("stopped",0,0,0),("fresh",-64,0,-48),
         ("replaced",-64,64,-48),("idle",0,0,0)])
    for boot,expected in enumerate(sequence):
        row=record["observations"][f"feedback-{boot}"]
        saved=row["disk"]
        markers=record["logs"][f"boot-{boot}.log"]["markers"]
        checks=["IDLE","SHEET","COLLECTED","EMPTY","NO_LOSS"]+(["RELOADED","UNPOWERED"] if boot else [])
        require(len(row["states"])==len(expected) and row["clock"] is (not boot) and
                all(markers.get("LP_FEEDBACK_"+k)==1 for k in checks),name+" incomplete feedback checks")
        history.extend([feedback.ONLINE,"loaded -64 64 -48 120 256" if boot else "loaded 32 0 16 60 256"])
        previous=None
        for state,(label,rpm,speed,target) in zip(row["states"],expected):
            if label=="fresh":
                history.extend(["detached 0","attached electric_motor"])
                previous=None
            if previous!=rpm:
                history.append(f"set {rpm} {target}")
                previous=rpm
            rate=abs(rpm)*480//256
            history.append(f"read {rpm} {speed} {target} {rate} 256")
            powered=label in ("powered","recovered","reverse","replaced","idle")
            require(state["label"]==label and state["command"]==rpm and
                    state["gauge"]==state["press"]==speed and state["setting"]==state["output"]==target and
                    state["rate"]==rate and state["generator"]==(-256 if powered else 0) and
                    (0<state["energy"]<=5000 if powered else state["energy"]==0),
                    name+" invalid electrical or rotational state at "+label)
        require(row["history"]==history and saved["log"]==digest(("\n".join(history)+"\n").encode("ascii"))
                and saved["program"]==digest(feedback.PROGRAM.encode("ascii")) and HASH.fullmatch(saved["region"])
                and saved["sheets"]==boot+1 and saved["rpm"]==expected[-1][2] and saved["output"]==expected[-1][3]
                and 0<saved["energy"]<=5000,name+" mismatched feedback log or saved motion")


def rail_inputs(record):
    name=record["id"]
    keys=sorted(i["key"] for i in record["inputs"])
    legacy="power20" in keys
    require(keys==sorted(["_rail","cr21","power20" if legacy else "power21"]) and
            record["target"]=="1.21.1" and len(record["runs"])==2 and
            record["runtime"] in (("layerport121",) if legacy else ("layerport121","neo")),
            name+" unexpected railway inputs")
    return legacy


def validate_motion(record):
    import rail_motion
    rail_inputs(record)
    for boot in range(2):
        row=record["observations"][f"motion-{boot}"]
        rail_motion.validate(row,boot)
        log=record["logs"][f"boot-{boot}.log"]
        steps=[]
        for event in row["steps"]:
            if event["step"]!="restored":
                steps.append("assemble" if event["step"]=="andesite" else event["step"])
            steps.append(event["state"])
        actual=[json.loads(t) if t.startswith("{") else t for t in log.get("motion",[])]
        require(steps==actual,record["id"]+" mismatched motion trace")
        markers=log["markers"]
        for n in ((5,12) if boot else (5,)):
            require(all(markers.get(f"LP_TRAIN_{k}_{n}")==1 for k in ("COPPER","DRAINED")),
                    record["id"]+" missing remote transfer")
        for step,points in ([("backward",[744,728]),("dismantle",[744,728,648])] if boot else [("forward",[648])]):
            require(all(markers.get(f"LP_TICKET_TRAIN_SLEEP_{step.upper()}_{x}")==1 for x in points),
                    record["id"]+" failed to unload old position")


def validate_railway(record):
    import railway
    name=record["id"]
    legacy=rail_inputs(record)
    for boot in range(2):
        row=record["observations"][f"railway-{boot}"]
        railway.validate(row,boot)
        require(row["bytes"]==182 and row.get("legacy",False) is legacy and HASH.fullmatch(row["saved"]) and
                ("peer" not in row or HASH.fullmatch(row["peer"])) and
                record["logs"][f"boot-{boot}.log"].get("railway")==[[row["bytes"],boot]],name+" bad rail message")
        if boot:
            require(row==dict(record["observations"]["railway-0"],restart=True),name+" changed railway save")


def compare_railway(data):
    for pair in ("power-21-rail","power-21-rail-import"):
        a,b=pair,pair+"-native"
        if a not in data and b not in data:
            continue
        require(a in data and b in data,"Missing reference railway run")
        for key,runtime in ((a,"layerport121"),(b,"neo")):
            record=data[key]
            require(record["runtime"]==runtime and record["status"]=="passed" and
                    record["probe"]=="railway.probe" and any(i["key"]=="power21" for i in record["inputs"]),
                    key+" wrong native control")
            sample=record["observations"]["railway-0"]
            if pair.endswith("-import"):
                require("power-20-rail" in data and
                        sample.get("peer")==data["power-20-rail"]["observations"]["railway-0"]["saved"],
                        key+" did not read the ported output")
            else:
                require("peer" not in sample,key+" unexpected peer")
        left,right=(data[k]["observations"]["railway-0"] for k in (a,b))
        require(all(left[k]==right[k] for k in ("station","train","bytes")),a+" differing controls")
    if "power-20-rail" in data:
        r=data["power-20-rail"]
        require("power-21-rail-native" in data and r["status"]=="passed" and r["probe"]=="railway.probe" and
                any(i["key"]=="power20" for i in r["inputs"]),"Invalid old railway trial")
        left=r["observations"]["railway-0"]
        right=data["power-21-rail-native"]["observations"]["railway-0"]
        require(left.get("peer")==right["saved"] and all(left[k]==right[k] for k in ("station","train","bytes")),
                "Missing or mismatched native railway input")


def validate_power(record):
    name=record["id"]
    keys=[i["key"] for i in record["inputs"]]
    require(len(keys)==len(set(keys)) and len(record["runs"])==2,name+" invalid ticket experiment")
    if record["runtime"]=="forge":
        require(record["target"]=="1.20.1" and set(keys)=={"create","power20"},name+" native Forge inputs")
    else:
        require(record["target"]=="1.21.1" and "cr21" in keys and
                len({"power20","power21"}.intersection(keys))==1 and
                (record["runtime"]=="layerport121" or record["runtime"]=="neo" and "power21" in keys),
                name+" wrong chunk loader")
    # The coordinates here are independent of the helper that constructs test expectations.
    center=[40,-32]
    andesite=[646,172,-508]
    brass=[650,172,-508]
    states=([("idle",0,0,True),("slow",16,128,True),("andesite",64,0,True),
             ("both",64,256,True),("independent",64,256,False)],
            [("restored",64,256,False),("released",64,0,False),("renewed",64,256,True),
             ("destroyed",64,None,True),("stopped",0,None,True)])
    previous=None
    for boot,expected in enumerate(states):
        row=record["observations"][f"power-{boot}"]
        disk=row["disk"]
        log=record["logs"][f"boot-{boot}.log"]
        check=["EDGE_LOADED","OUTPUT","DRAINED_OUTPUT"]
        check+=(["CENTER_RESTORED","EDGE_RESTORED","RELOADED","DRAINED_RELOADED",
                 "REMOVED","REMOVED","EDGE_SLEEP","CENTER_SLEEP"] if boot else ["SETUP_LOADED","REMOTE_READY"])
        markers={k:v for k,v in log["markers"].items() if k.startswith("LP_TICKET_")}
        require(log.get("ticket_totals")==[25] and markers==collections.Counter("LP_TICKET_"+m for m in check)
                and len(row["states"])==len(expected),name+" missing live ticket checks")
        for sample,(stage,left,right,manual) in zip(row["states"],expected):
            entries=[]
            if right==256:
                for x in range(38,43):
                    for z in range(-34,-29):
                        owners=[andesite,brass] if [x,z]==center else [brass]
                        entries.append([x,z,owners])
            elif left==64:
                entries=[[*center,[andesite]]]
            require(sample==dict(step=stage,rpm=[left,right],manual=[[0,0],center] if manual else [[0,0]],
                                 entries=entries),name+" wrong chunk, tickets, owner or speed at "+stage)
            if stage=="restored":
                require(previous=={k:sample[k] for k in ("manual","entries")},name+" tickets lost on restart")
        previous=disk["tickets"]
        require(previous==dict(manual=[[0,0]],entries=entries) and disk["andesite"]==(0 if boot else 64) and
                disk["brass"]==(None if boot else 256) and row["copper"]==disk["copper"]==(12 if boot else 5)
                and HASH.fullmatch(disk["region"]) and HASH.fullmatch(disk["chunks"]),
                name+" inconsistent final ticket or hopper save")


def compare_power(data):
    for a,b,engine,mods in (("power-20-upgrade","power-20-native","forge",{"cr21","power20"}),
                            ("power-21","power-21-native","neo",{"cr21","power21"})):
        if a not in data and b not in data:
            continue
        require(a in data and b in data,a+" missing power loader comparison")
        for key,kind in ((a,"layerport121"),(b,engine)):
            r=data[key]
            expected={"create","power20"} if kind=="forge" else mods
            require(r["status"]=="passed" and r["runtime"]==kind and r["probe"]=="power_loader.probe" and
                    set(i["key"] for i in r["inputs"])==expected,key+" invalid ticket comparison")
        for boot in range(2):
            left,right=(data[k]["observations"][f"power-{boot}"] for k in (a,b))
            require(left["states"]==right["states"] and
                    all(left["disk"][k]==right["disk"][k] for k in ("tickets","copper","andesite","brass")),
                    a+" native tickets or output differ")
    if "power-20-packets" in data:
        key="power-20-packets"
        r=data[key]
        require(r["status"]=="passed" and r["probe"]=="extrusion.packets" and r["runtime"]=="layerport121" and
                sorted(i["key"] for i in r["inputs"])==sorted(["cr21","power20","ender20","extruder20","createadd","cc","_extrusion"]),
                "Unexpected Power Loader recipe inputs")
        require("electrical-20-cc-packets" in data,"Missing three add-on control")
        for boot in range(2):
            for kind in ("electrical","recipe","transmitter"):
                row=f"{kind}-packet-{boot}"
                a,b=(data[k]["observations"][row] for k in (key,"electrical-20-cc-packets"))
                require({k:v for k,v in a.items() if k!="bytes"}=={k:v for k,v in b.items() if k!="bytes"},
                        key+" changed values for "+row)
    if "power-20-mixed" in data:
        r=data["power-20-mixed"]
        require(r["status"]=="passed" and r["probe"]=="power_loader.probe" and r["runtime"]=="layerport121" and
                {i["key"] for i in r["inputs"]}=={"cr21","power20","ender20","extruder20","createadd","cc"},
                "Mixed power test missing an add-on")


def validate_connected(record):
    import connected
    name=record["id"]
    keys={i["key"] for i in record["inputs"]}
    dyes="dye21" in keys
    require(len(record.get("runs",[]))==2 and len(keys)==len(record["inputs"]) and
            (record["target"]=="1.21.1" and {"cr21","connected"}<=keys or
             record["target"]=="1.20.1" and keys=={"create","connected20"}),name+" unexpected Connected inputs")
    standby=[128,0,0,0]
    straight=[128,128,128,128]
    reverse=[128,128,-128,-128]
    saved=None
    for boot,phases in enumerate(([standby,reverse,straight],[straight,standby,reverse,standby])):
        row=record["observations"][f"connected-{boot}"]
        disk=row["disk"]
        battery=row["battery"]
        log=record["logs"][f"boot-{boot}.log"]
        run=record["runs"][boot]
        require(log["shutdown"] and run["exit"]==0 and log["errors"]==len(run["errors"]),name+" incomplete shutdown")
        require(row["lanes"]==[[32,64,0],[64,64,64],[128,64,128],[-128,64,-128]] and
                row["rotation"]==phases and disk["rotation"]==phases[-1],name+" invalid clutch or gears")
        require(HASH.fullmatch(disk["region"]) and
                disk["items"]==["create:iron_sheet","create:iron_sheet" if boot else "minecraft:iron_ingot"],
                name+" invalid saved press output")
        if not boot:
            saved=disk["stored"]
            require(0<battery["first"]<battery["stored"]==saved and battery["rpm"]==0,name+" uncharged battery")
        else:
            require(0<=disk["stored"]==battery["end"]<battery["stored"]==saved and battery["rpm"]==-64,
                    name+" invalid battery reload, direction or draw")
        expected=["CONNECTED_CLEAN","CONNECTED_PRESSED_8"]
        expected+=["CONNECTED_BATTERY_RELOAD","CONNECTED_PRESSED_7"] if boot else ["CONNECTED_IDLE_7","CONNECTED_IDLE_8"]
        if dyes:
            require(disk.get("catalysts")=={key:boot+1 for key in connected.CATALYSTS},name+" lost dye block drop")
            for i in range(16):
                expected.extend((f"DYE_BLOCK_{i}",f"DYE_MINED_{i}"))
                if boot:
                    expected.append(f"DYE_RELOADED_{i}")
        else:
            require("catalysts" not in disk,name+" unexpected optional dye drops")
        observed={k:v for k,v in log["markers"].items() if k.startswith(("LP_CONNECTED_","LP_DYE_"))}
        require(observed=={"LP_"+k:1 for k in expected},name+" missing or duplicated live checks")


def validate_machines(record):
    import crafts, electrical, crafter_grid as grid
    name=record["id"]
    probe=record["probe"]
    obs=record["observations"]
    require(len(record["runs"])==2 and record["target"] in ("1.20.1","1.21.1"),name+" missing machine restart")
    sources={item["key"]:item["sha256"] for item in record["inputs"]}
    for boot in range(2):
        if probe=="crafter_grid.probe":
            row=obs[f"grid-{boot}"]
            saved=row["disk"]
            cycles=range(1,4) if boot else [0]
            expected=[dict(cycle=i,rpm=[-128,128]*12+[-128],chest=grid.PRODUCTS[:i+1]) for i in cycles]
            require(row["original"]==sources.get("ender20") and row["cycles"]==expected and
                    saved["idle"]==25 and saved["chest"]==expected[-1]["chest"] and
                    saved["loaded"]==([] if boot else list(grid.recipe(1).values())) and
                    saved["returned"]==(dict(collections.Counter(grid.recipe(3).values())) if boot else {}) and
                    (not boot or HASH.fullmatch(saved["entities"])) and HASH.fullmatch(saved["region"]),
                    name+" incorrect grid contents or rejected ingredients")
        elif probe=="loader_grid.probe":
            row=obs[f"sparse-{boot}"]
            saved=row["disk"]
            products=["create_power_loader:empty_"+m+"_chunk_loader" for m in ("andesite","brass")]
            small={"minecraft:glass":5,"create:andesite_casing":2,"minecraft:respawn_anchor":1,"create:shaft":1}
            large={"minecraft:glass":9,"create:brass_casing":6,"create:precision_mechanism":3,
                   "minecraft:respawn_anchor":1,"create:shaft":1}
            bad=large.copy()
            bad["minecraft:obsidian"]=bad.pop("minecraft:respawn_anchor")
            slots={"G":"minecraft:glass","C":"create:brass_casing","S":"create:shaft",
                   "P":"create:precision_mechanism","R":"minecraft:respawn_anchor"}
            shape=["GGGGG","G   G","G R G","CPPPC","CCSCC"]
            loaded=[[4+x,300-y,5,slots[c]] for y,line in enumerate(shape) for x,c in enumerate(line) if c!=" "]
            cycles=[1,2] if boot else [0]
            expected=[dict(cycle=n,rpm=[-128,128]*12+[-128],ingredients=[small,large,bad][n],chest=products[:n+1])
                      for n in cycles]
            markers=record["logs"][f"boot-{boot}.log"]["markers"]
            steps=(["RESTORED","WAIT_1","RESULT_1","FED_2","WAIT_2","RESULT_2"] if boot else
                   ["FED_0","WAIT_0","RESULT_0","FED_1"])
            require({k:v for k,v in markers.items() if k.startswith("LP_SPARSE_")}==
                    {"LP_SPARSE_"+step:1 for step in steps},name+" missing pre-pulse or post-pulse checks")
            require(row["original"]==sources.get("power20") and row["cycles"]==expected and saved["idle"]==25 and
                    saved["chest"]==products[:boot+1] and saved["loaded"]==([] if boot else loaded) and
                    saved["returned"]==(bad if boot else {}) and HASH.fullmatch(saved["region"]) and
                    (not boot or HASH.fullmatch(saved["entities"])),name+" sparse inventory or pulse mismatch")
        elif probe=="electrical.probe":
            row=obs[f"electrical-{boot}"]
            expected={k:[i for i in g.values() if i] for k,y,b,g in electrical.layout()}
            require(row["original"]==sources.get("createadd") and row["loaded"]==expected and
                    row["before"]==boot and row["after"]==boot+1 and row["rpm"]==-128 and
                    row["disk"]["chests"]=={electrical.ROOT+k:boot+1 for k in expected} and
                    HASH.fullmatch(row["disk"]["region"]),name+" incorrect sparse mechanical crafting")
        else:
            row=obs[f"crafts-{boot}"]
            saved=row["disk"]
            require(row["outputs"]==saved["outputs"]=={k:n for _,_,k,n in crafts.STATIONS} and
                    row["tesla"]==saved["tesla"]=="minecraft:copper_block" and row["extracted"] is bool(boot) and
                    row["rpm"]==128 and 0<=row["initial_fe"]<row["running_fe"]<=row["paused_fe"]==saved["fe"] and
                    (not boot or row["initial_fe"]==obs["crafts-0"]["paused_fe"]) and HASH.fullmatch(saved["sha256"]),
                    name+" inconsistent generated power, extraction or rolling results")


def validate(record):
    name=record["id"]
    require(HASH.fullmatch(record["source_trial_sha256"]),name)
    require(record["target"] in server.GAMES and record["java"]==server.GAMES[record["target"]]["java"],name)
    if "java_release" in record:
        major=re.match(r"(?:1\.)?(\d+)",record["java_release"])
        require(major and int(major[1])==record["java"],name+" runtime mismatch")
    require(record["scope"] and record["limitations"] and record["logs"],name+" incomplete")
    if record["runtime"].startswith("layerport"):
        require(HASH.fullmatch(record.get("loader_sha256","")),name+" missing loader SHA")
    for item in record["inputs"]:
        if item["role"]=="test-helper":
            require(item["key"] in ("_reporter","_protocol","_menutest","_mending","_explore","_extrusion","_rail") and HASH.fullmatch(item["sha256"]),name+" helper")
        else:
            require(item["role"]=="original",name)
            ref=LOCK[item["key"]]
            require((item["name"],item["sha256"],item["release"])==
                    (ref["filename"],ref["sha256"],ref["release"]),name+" unpinned "+item["name"])
    for log in record["logs"].values():
        require(HASH.fullmatch(log["sha256"]) and log["lines"]>0,name+" missing log")
    status=record["status"]
    require(status in GOOD|{"inspect","failed","blocked"},name+" unknown status")
    if name in ("gearwork-39-palette","palette-21-native","palette-21-layerport") or "palette" in record["observations"]:
        import palette
        palette.validate(record)
    if record.get("kind") in ("client-demo-ponder","client-demo-live") and status in ("verified-ponder","verified-live","inspect"):
        import demo
        if record["kind"]=="client-demo-ponder":
            demo.verify_ponder(record["events"])
        else:
            machine=record["observations"]["machine"]
            demo.verify_live(record["events"],machine)
            if any(m["key"] in ("power20","power21") for m in record["inputs"]):
                demo.verify_power_icons(record["events"])
            if status=="verified-live" and "TX_RETURN title" in record["events"] and "extruder" in machine:
                demo.verify_history(record["events"],machine)
            if "shaders" in record:
                files=[item["name"] for item in record["inputs"]]
                demo.verify_renderer(record["events"],any(f.startswith("sodium-neoforge-") for f in files),
                                     any(f.startswith("iris-neoforge-") for f in files),record["shaders"])
                if status=="verified-live":
                    require(any(re.fullmatch(r"BUFFER factory=\S+ initialized=true retained=true",s)
                                for s in record["events"]),name+" buffer object")
            require(HASH.fullmatch(machine["region_sha256"]),name+" missing region")
        world=record["observations"]["demo"]
        require(record["exit"]==0 and world["hidden"] and world["integrated"] and world["survival"] and
                not world["commands"] and world["data_version"]==3955 and world["time"]>0 and
                world["dimension"]=="minecraft:overworld" and HASH.fullmatch(world["level_sha256"]) and
                record["logs"]["verify.log"]["shutdown"],name+" incomplete demo save")
        if status in ("verified-ponder","verified-live"):
            require(not world["gl_api_errors"] and world["gl_errors"]==len(world["glsl_versions"]),
                    name+" unresolved graphics errors")
            require(world["invalid_stack_errors"]==0 and world["air_inputs"]==0,name+" invalid optional slots")
    if "assembly-0" in record["observations"]:
        import create_output
        require(record.get("probe")=="create_suite.probe",name+" not an assembly test")
        create_output.verify(record["observations"]["assembly-0"],record["observations"]["gametests"])
    if record.get("probe")=="connected.probe" and status in ("passed","inspect"):
        validate_connected(record)
    if status not in GOOD:
        return
    require(not any(log["errors"] for log in record["logs"].values()),name+" unreviewed log errors")
    require(not any(log.get("chunky_issues") for log in record["logs"].values()),name+" incomplete Chunky shutdown")
    if status=="passed":
        require(record.get("runs"),name+" missing runs")
        if record.get("probe") in ("crafts.probe","electrical.probe","crafter_grid.probe","loader_grid.probe"):
            validate_machines(record)
        if record.get("probe")=="rail_motion.probe":
            validate_motion(record)
        if record.get("probe")=="railway.probe":
            validate_railway(record)
        if record.get("probe")=="power_loader.probe":
            validate_power(record)
        if record.get("probe")=="drive.probe":
            validate_drive(record)
        if record.get("probe")=="feedback.probe":
            validate_feedback(record)
        if record.get("probe")=="extrusion.packets" and any(i["key"]=="power20" for i in record["inputs"]):
            import extrusion
            first=record["observations"]["power-packet-0"]
            extrusion.validate_power_packet(first)
            require(first==record["observations"]["power-packet-1"],name+" changed loader recipes or capture")
            for boot in range(2):
                log=record["logs"][f"boot-{boot}.log"]
                require(log.get("power_packets")==[[first["bytes"],2]],name+" missing loader packet check")
        if record.get("probe")=="extrusion.packets" and any(i["key"]=="createadd" for i in record["inputs"]):
            import extrusion
            first=record["observations"]["electrical-packet-0"]
            extrusion.validate_electrical(first,any(i["key"]=="cc" for i in record["inputs"]))
            require(first==record["observations"]["electrical-packet-1"],name+" electrical packet changed")
        if record.get("probe")=="burner.probe":
            validate_burners(record)
        if record["target"]=="26.1.2" and any(i["key"]=="dnt" for i in record["inputs"]) and \
                record.get("probe") in ("tavern.probe","combined.cross"):
            import tavern
            obs=record["observations"]
            require(len(record["runs"])==2 and obs["keys-0"]==obs["keys-1"]==obs["keys-disk"],name+" missing vault keys after restart")
            tavern.check(obs["keys-0"])
            if record["probe"]=="tavern.probe":
                lighting=obs["sunlight-0"]
                markers=record["logs"]["boot-0.log"]["markers"]
                require(lighting["night"]==100 and 0<lighting["day"]<100 and lighting["ticks"]>=0 and
                        markers["LP_GUARDIAN_GEAR"]==1 and markers["LP_SUN_REPAIRED"]==1,name+" missing enchantment evidence")
        for i,run in enumerate(record["runs"]):
            logfile=record["logs"][f"boot-{i}.log"]
            require(run["exit"]==0 and not run["errors"] and logfile["shutdown"] and
                    HASH.fullmatch(run["level_sha256"]) and run["ready_s"]>0,name+" invalid run")
            storage=record["observations"].get(f"storage-{i}")
            xp=record["observations"].get(f"orbs-{i}")
            if xp and "disk" in xp:
                require(xp["values"]==xp["disk"]["values"]==([23] if xp["modded"] else [3,7,13]) and
                        xp["disk"]["total"]==23 and HASH.fullmatch(xp["disk"]["region_sha256"]),name+" invalid orb values")
                if xp["modded"]:
                    require(xp["disk"]["denominations"]=={"3":1,"7":1,"13":1},name+" invalid XP breakdown")
            if storage:
                require(storage["level_sha256"]==run["level_sha256"] and HASH.fullmatch(storage["region_sha256"]),
                        name+" inconsistent disk state")
    else:
        require(record["exit"]==0 and record.get("verified") and not record["errors"],name+" invalid client")
        if status=="verified-menus":
            events=record["events"]
            require(record["verified"]==["net.minecraft.client.gui.screens.TitleScreen",
                                         "com.simibubi.create.infrastructure.gui.CreateMainMenuScreen",
                                         "net.createmod.catnip.config.ui.BaseConfigScreen"] and
                    {"WINDOW hidden","CLICK create.menu.configure","RESULT rendered"}.issubset(events) and
                    record["logs"]["verify.log"]["shutdown"] and
                    len({e.rsplit("=",1)[1] for e in events if e.startswith("FRAME ")
                         and re.search(r" sha256=[0-9a-f]{64}$",e)})==3,name+" missing rendered menus")
        if status=="verified-exploration":
            world=record["observations"]["demo26"]
            packs=world["packs"]
            require("PACKS "+"|".join(packs) in record["events"] and "vanilla" in packs,
                    name+" no live repository evidence")
            if any(row["key"]=="tt26" for row in record["inputs"]):
                import towns
                entry=record["observations"]["towns-demo"]
                forest=entry["forest"]
                expected=towns.DEFAULT if forest else towns.OVERRIDE
                summary=(f'TOWNS spacing={expected["spacing"]} separation={expected["separation"]} '
                         f'entries={27 if forest else 26} forest={str(forest).lower()}')
                static,=(p for p in packs if "t_and_t" in p)
                require(all(entry["placement"][k]==v for k,v in expected.items()) and
                        summary in record["events"] and HASH.fullmatch(entry["settings_sha256"]) and
                        (forest or "cristellib:runtime_pack" in packs and
                         packs.index(static)<packs.index("cristellib:runtime_pack")),name+" town registry changed")
            client_keys={row["key"] for row in record["inputs"]}
            if "sodium612" in client_keys:
                info=record["observations"]["rendering"]
                samples=[re.fullmatch(r"RENDER (world|later) chunks=(\d+) iris=(true|false) shader=(true|false) marks=(\d+)",s)
                         for s in record["events"] if s.startswith("RENDER ")]
                require(all(samples) and [s[1] for s in samples]==["world","later"] and
                        info["visible"]==[int(s[2]) for s in samples] and info["visible"][-1]>0 and
                        info["markers"]==[int(s[5]) for s in samples] and
                        all((s[3]=="true")==info["iris"]==("iris612" in client_keys) and
                            (s[4]=="true")==info["shaders"]==(int(s[5])>=185) and 0<=int(s[5])<=192
                            for s in samples),name+" invalid world renderer samples")
            require(record["target"] in ("26.1.2","26.4") and
                    world["data_version"]=={"26.1.2":4790,"26.4":5136}[record["target"]] and
                    not world["commands"] and world["status"]=="minecraft:full" and
                    HASH.fullmatch(world["level_sha256"]) and world["end"]-world["start"]>=100 and
                    world["time"]>=world["start"]+100 and "WINDOW hidden" in record["events"] and
                    "CLICK menu.playdemo" in record["events"] and record["logs"]["verify.log"]["shutdown"],
                    name+" incomplete 26.x demo session")
            frames=[re.fullmatch(r"FRAME (\w+) (\d+)x(\d+) colors=(\d+) sha256=([a-f0-9]{64})",s)
                    for s in record["events"] if s.startswith("FRAME ")]
            require(all(frames) and [x[1] for x in frames]==["title","world","later"] and
                    all(min(map(int,x.groups()[1:4]))>=100 for x in frames) and
                    len({x[5] for x in frames})==3,name+" missing frame evidence")
        if status=="verified-graphics-probe":
            require("RESULT exact" in record["events"],name+" graphics")
            baked = [event for event in record["events"] if event.startswith("BAKED ")]
            expected={"cogwheel":42,"large_cogwheel":92,"mechanical_press/block":19,
                      "mechanical_press/head":29,"depot/block":11}
            require(len(baked)==len(expected),name+" missing model")
            for event in baked:
                parts=event.split()
                stats=dict(field.split("=",1) for field in parts[2:])
                require(expected.pop(parts[1])==int(stats["faces"]) and HASH.fullmatch(stats["sha256"])
                        and all(int(stats[k])>0 for k in ("textures","pixels","colors","delta")),
                        name+" missing GPU measurements")
    if record.get("probe","").startswith(("terrain_versions.","towns.")) or record.get("probe") in (
            "gearwork.probe","gearwork.dungeons","gearwork.excavation","combined.voyager","combined.cross","inferno.probe"):
        validate_terrain(record)
    if record.get("probe")=="extrusion.probe":
        import extrusion
        rows=record["observations"]
        require(len(record["runs"])==2 and record["target"] in ("1.20.1","1.21.1"),name+" missing restart")
        for i in range(2):
            step=rows[f"extrusion-{i}"]
            require(step["items"]==step["disk"]==rows["extrusion-0"]["items"] and
                    set(step["items"])=={line[2] for line in extrusion.LINES} and
                    all(1<=n<=64 for n in step["items"].values()) and step["rpm"]==128 and
                    step["stopped"] and step["no_catalyst"] and
                    step["default"]==rows["extrusion-0"]["default"] and
                    step["extracted"]==(step["items"]["minecraft:cobblestone"] if i else 0),
                    name+" invalid extruder observations")
            markers=record["logs"][f"boot-{i}.log"]["markers"]
            require("LP_MISSING_SOUL_SOIL" in markers and ("LP_HOPPER_DRAINED" in markers if i else
                    all(f"LP_IDLE_{y}" in markers for y in [line[0] for line in extrusion.LINES]+[140,146])),
                    name+" missing machine controls")
    if record.get("probe")=="extrusion.packets":
        if any(m["key"]=="ender20" for m in record["inputs"]):
            import extrusion
            for i in range(2):
                extrusion.validate_transmitter(record["observations"][f"transmitter-packet-{i}"],i)
        rows=record["observations"]
        first=rows["recipe-packet-0"]
        if name=="extruder-20-tabs" or "main_tab" in first:
            require(first["main_tab"]==first["search_tab"]==1,name+" duplicate or missing creative item")
        require(len(record["runs"])==2 and first==rows["recipe-packet-1"] and first["bytes"]>0 and
                len(first["recipes"])==6 and
                first["recipes"]["create_mechanical_extruder:crafting/mechanical_extruder"]=="positive-and-negative",
                name+" invalid recipes packet")
        for key in ("basalt","stone","cobblestone","scoria","limestone"):
            ident="create_mechanical_extruder:extruding/"+key
            row=first["recipes"][ident]
            require(row["layerport_recipe_id"]==ident and row["type"]=="create_mechanical_extruder:extruding"
                    and len(row["ingredients"])==2 and
                    row["result"]["id"]==("create:" if key in ("scoria","limestone") else "minecraft:")+key and
                    (row.get("catalyst",{}).get("id")=="minecraft:soul_soil" if key=="basalt" else "catalyst" not in row),
                    name+" changed recipe "+key)
    if record.get("probe")=="wires.order":
        import wires
        require(len(record["runs"])==2 and record["target"]=="26.4",name+" missing restart")
        obs=record["observations"]
        rows=obs["wire-order-0"]
        require(obs["wire-order-1"]==rows and set(rows)=={"vanilla",*wires.ORDERS} and
                all(sorted(row)==sorted(x[4] for x in wires.FEEDS) for row in rows.values()) and
                len(set(map(tuple,rows.values())))>=2,name+" invalid dropper sequences")
        for i in range(2):
            markers=record["logs"][f"boot-{i}.log"]["markers"]
            require({"LP_GAP_SOURCE","LP_GAP_OPEN","LP_GAP_CLOSED","LP_GAP_LIGHT","LP_GAP_DARK",
                     "LP_Y_SENTINEL_UNCHANGED","LP_WIRE_POWER_12_2","LP_REPEATER_OFF_2"}<=markers.keys(),
                    name+" missing powered wire marker")
    if record.get("probe") in ("chunky.probe","__main__.ch") or "pregen-disk" in record["observations"]:
        obs=record["observations"]
        disk=obs["pregen-disk"]
        if "thermal-disk" in obs:
            data=obs["thermal-disk"]
            require(min(data["pointed"],data["blocks"],data["thermal_sections"])>0 and
                    0<data["chunks"]<=25 and HASH.fullmatch(data["placement_sha256"]),name+" missing cave blocks")
            if "thermal-0" in obs or "thermal-1" in obs:
                require(obs["thermal-0"]==obs["thermal-1"]==data,name+" inconsistent thermal features")
        require(disk=={"chunks":25,"coordinates_sha256":"7285db11c09085d3f931d8da5e0d907f7073da6361cecb2c3da06dbd57604ebb"},
                name+" pre-generation area")
        if record.get("probe")!="__main__.ch":
            for i in range(len(record["runs"])):
                expected=dict(disk)
                if record["target"]=="1.21.1":
                    expected.update(generated=0 if i else 25,existing=25 if i else 0)
                    jobs=record["logs"][f"boot-{i}.log"].get("chunky_jobs")
                    if jobs or name in ("setup-dedicated-39","chunky-tickets-39"):
                        actions=["finished"]
                        if record.get("probe")=="chunky.probe" and len(record["inputs"])==1:
                            actions=["finished","shutdown"] if i else ["cancelled","finished"]
                        require(jobs and [j[0] for j in jobs]==actions,name+" incomplete Chunky job lifecycle")
                        for action,ticks,acquired,released in jobs:
                            require(acquired==released and (acquired==expected["generated"] and ticks>=acquired
                                    if action=="finished" else acquired>0),name+" invalid Chunky ticket accounting")
                require(obs[f"chunky-{i}"]==expected,name+" inconsistent Chunky result")
    if record.get("probe") in ("fabric_rules.probe","fabric_rules.coupled","combined.voyager") or \
            record.get("probe")=="gearwork.probe" and "c21" in {x["key"] for x in record["inputs"]}:
        expected={"arithmetic":358023,"suppressed":True,"notified":True}
        if record.get("probe") in ("fabric_rules.coupled","gearwork.probe"):
            expected.update(machine="create:mechanical_press",halt=0,restart=128)
        cargo={"c21","supp21"}<={x["key"] for x in record["inputs"]}
        if cargo:
            expected["piston_x"]=[5,6,5,6,5,5]
            expected["carried"]=[[x,z,item,count] for z in (3,10)
                                 for x,item,count in ((6,"copper_ingot",7),(7,"iron_ingot",11))]
            saved=record["observations"].get("piston-disk",{})
            require(len(record["runs"])==2 and saved.get("carried")==expected["carried"] and
                    HASH.fullmatch(saved.get("region","")),name+" lost moved inventories on disk")
        for i in range(len(record["runs"])):
            if "piston_x" in record["observations"][f"scarpet-{i}"]:
                expected["piston_x"]=[5,6,5,6,5,5]
            require(record["observations"][f"scarpet-{i}"]==expected,name+" invalid Scarpet result")
            markers=record["logs"][f"boot-{i}.log"]["markers"]
            if "piston_x" in expected:
                require(all(markers.get(f"LP_ADHESION_{n}")==1 for n in range(6)),name+" missing piston controls")
            if cargo:
                require(all(markers.get(f"LP_PISTON_{part}_{z}")==1 for z in (3,10)
                            for part in ("HEAD","CARGO_6","CARGO_7")),name+" missing moved inventory check")
            require(all(markers.get(k)==1 for k in ("LP_TORCH_SUPPORTED","LP_TORCH_FLOATS","LP_TORCH_DROPS")),
                    name+" missing update controls")
    if record.get("probe") in ("editor.probe","gearwork.probe") or "editor-0" in record["observations"]:
        require(len(record["runs"])==2,name+" missing editor restart")
        for i in range(2):
            obs=record["observations"][f"editor-{i}"]
            require(obs["sphere"]==81 and obs["plate"]==36 and obs["protected"]=="chest" and
                    obs["undo"] and obs["redo"]!=bool(i) and obs["restart"]==bool(i),name+" incomplete edit")
            if record["target"] in ("1.7.10","1.12.2"):
                disk=obs["disk"]
                expected=[[x,y,z] for x in range(-2,3) for y in range(-2,3) for z in range(-2,3)
                          if x*x+y*y+z*z<=6]
                require(disk==record["observations"]["editor-0"]["disk"] and disk["iron"]==expected and
                        disk["gold"]==36 and disk["chest_id"]==54,name+" changed classic layout")
    if record.get("probe")=="transmission.chunks":
        require(len(record["runs"])==2,name+" missing forced chunk restart")
        for i,steps in enumerate([[(0,0),(64,0),(128,1),(256,2)],[(256,2),(0,0),(128,1),(0,-1)]]):
            rows=record["observations"][f"forced-{i}"]
            require([(r["rpm"],r["radius"]) for r in rows]==steps,name+" wrong activation thresholds")
            for row,(_,radius) in zip(rows,steps):
                want={(x,z) for x in range(-radius,radius+1) for z in range(-radius,radius+1)}
                if record["target"]=="1.20.1":
                    require(row["manual"]==[list(p) for p in sorted(want|{(8,0)})] and not row["forced"],name+" wrong control")
                else:
                    require(row["manual"]==[[0,0],[8,0]] and row["forced"]==[list(p) for p in sorted(want)],name+" wrong chunk set")
    if record.get("probe") in ("transmission.probe","transmission.gearwork","gearwork.probe"):
        require(len(record["runs"])==2,name+" missing transmission restart")
        for i in range(2):
            obs=record["observations"][f"transmission-{i}"]
            disk=obs["disk"]
            require(obs["span"]==128 and obs["drive"]=={"5 82 2":128,"133 82 2":128,"135 82 2":128}
                    and obs["disconnected"]==obs["other_channel_items"]==0 and obs["restored"]==128 and
                    disk["items"]==([0,0,0,9] if i else [0,9,0,0]) and disk["items"][-1]==obs["items"] and
                    disk["water_mb"]==([0,0,6000] if i else [5000,1000,0]) and disk["water_mb"][-1]==obs["water_mb"]
                    and disk["pressed"]=={"id":"create:iron_sheet","count":1} and
                    HASH.fullmatch(disk["network_sha256"]) and HASH.fullmatch(disk["region_sha256"]),
                    name+" invalid remote transfer")
    if record.get("probe")=="mending.probe":
        rows=record["observations"]["mending-1"]
        require(len(record["runs"])==2 and record["observations"]["orbs-0"]["disk"]["values"]==[23]
                and record["logs"]["boot-1.log"]["markers"]["LP_MEND"]==3
                and record["logs"]["boot-1.log"]["markers"]["LP_EMPTY_ORB_CELL"]==3 and
                [(x["initial"],x["enchanted"],x["remaining"],x["xp"],x["removed"]) for x in rows]==
                [(100,True,54,0,True),(10,True,0,18,True),(100,False,100,23,True)],name+" invalid pickup")
    if record.get("probe") in ("endurance.probe","endurance.continuous","endurance.pack","endurance.transfer"):
        validate_soak(record)
    if record.get("probe") in ("digital.probe","digital.expanded","transmission.gearwork","gearwork.probe"):
        first,second=(record["observations"][f"digital-{i}"] for i in range(2))
        require(first["events"]==["online 317 create:depot","empty","minecraft:iron_ingot 1","create:iron_sheet 1","empty"]
                and second["events"]==first["events"]+first["events"][:2],name+" incorrect CC sequence")
        require([first["stored"],first["exported"],second["stored"],second["exported"]]==[1,0,0,1] and
                first["id"]==second["id"] and record["observations"]["storage-1"]["export"]==
                {"id":"create:iron_sheet","count":1},name+" invalid storage transfer")
    if record.get("probe")=="create_suite.packets":
        trace=record["observations"]["network-0"]
        rows=trace["packets"]
        require(len(rows)==6 and len({packet["channel"] for packet in rows})==5 and
                len({packet["sha256"] for packet in rows})==6 and
                trace["filter"]=={"blacklist":{"iron":False,"copper":True},
                                 "whitelist":{"iron":True,"copper":False}},name+" invalid codec trace")
    if record.get("probe")=="create_suite.probe":
        tests=record["observations"]["gametests"]
        create_suite.verify_inventory(tests)
        require(record["logs"]["boot-0.log"]["test_reports"]=={"PASS":len(tests)},name+" wrong report count")
        for k,value in tests.items():
            require(len(value["reports"])==1 and value["reports"][0]["result"]=="PASS",name+" "+k)


def validate_terrain(record):
    import copy
    import terrain_versions as terrain
    name=record["id"]
    obs=record["observations"]
    probe=record["probe"]
    keys={x["key"] for x in record["inputs"]}
    targets={"terrain_versions.probe":terrain.GROUP,"terrain_versions.legacy":(terrain.REX,),
             "gearwork.dungeons":(terrain.FOUNDRY,),"combined.voyager":(terrain.MVS,),"combined.cross":(terrain.MVS,),
             "gearwork.excavation":(terrain.REX,terrain.FOUNDRY),
             "terrain_versions.village":(terrain.GROUP[1],),"terrain_versions.end":(terrain.GROUP[3],),
             "terrain_versions.skylands":(terrain.GROUP[2],),"terrain_versions.tavern":(terrain.TAVERN,),
             "towns.probe":(terrain.TOWN,),"towns.changed":(terrain.TOWN,),"terrain_versions.town":(terrain.TOWN,),
             "inferno.probe":(terrain.TOWER,),
             "terrain_versions.dungeons":(terrain.FOUNDRY,),"terrain_versions.voyager":(terrain.MVS,),
             "gearwork.probe":terrain.GROUP+(terrain.REX,terrain.FOUNDRY)}[probe]
    if probe in ("combined.voyager","combined.cross"):
        if "rex12" in keys:
            targets=terrain.GROUP+(terrain.REX,terrain.FOUNDRY,terrain.TAVERN)
        elif "tav26" in keys:
            targets=(terrain.MVS,terrain.GROUP[1],terrain.TAVERN)
        elif "ctov18" in keys and "null19" in keys:
            targets=terrain.GROUP
    if probe in ("gearwork.probe","combined.voyager","combined.cross") and "tt26" in keys:
        targets+=(terrain.TOWN,)
    if probe=="gearwork.probe" and "incend21" in keys:
        targets+=(terrain.TOWER,)
        require(obs["inferno-0"]==obs["inferno-1"] and obs["inferno-0"]["artifacts"],
                name+" changed Nether rewards")
    require(len(record["runs"])==2,name+" missing world restart")
    for i in range(2):
        state=obs[f"locations-{i}"]
        require(set(state)=={t[0] for t in targets},name+" location set")
        for key,kind,selector,dimension in targets:
            row=state[key]
            require((row["kind"],row["selector"],row["dimension"],row["status"])==
                    (kind,selector,dimension,"minecraft:full"),name+" incorrect location")
            if kind=="biome":
                require(any(s.startswith(key+":") for s in row["biomes"]),name+" missing biome "+key)
            else:
                require(row["starts"],name+" no structure starts")
                for structure,p in row["starts"].items():
                    require(structure.startswith(key+":") and p["pieces"]>0 and
                            HASH.fullmatch(p["layout_sha256"]),name+" structure "+structure)
                    if key in ("mvs","ctov","dungeons_arise","nova_structures","towns_and_towers","incendium") or (
                            key=="additionalstructures" and record["target"] in ("26.1.2","26.4")):
                        require(p["blocks"]["matched"]>0 and p["blocks"]["materials"],name+" no matching blocks")
                    if key in ("ctov","dungeons_arise"):
                        require(p["pieces"]>1,name+" missing attached pieces")
    terrain.compare(copy.deepcopy(obs["locations-0"]),obs["locations-1"])
    if "towns-0" in obs or (probe in ("gearwork.probe","combined.voyager","combined.cross") and "tt26" in keys) or probe.startswith("towns."):
        import towns
        fresh=obs["towns-0"]
        changed=probe=="towns.changed"
        require(fresh==obs["towns-1"] and fresh["table"]==towns.CHEST and
                obs["towns-disk"]==dict(table=towns.CHEST,barrels=fresh["barrels"]) and
                len(fresh["barrels"])==8 and max(sum(count for _,count in row) for row in fresh["barrels"])>8 and
                all(HASH.fullmatch(fresh[k]) for k in ("template_sha256","settings_sha256")) and
                fresh["placement"]==(towns.OVERRIDE if changed else towns.DEFAULT) and fresh["forest"] is not changed,
                name+" changed town configuration or loot")
        for i in range(2):
            require(record["logs"][f"boot-{i}.log"]["markers"].get("LP_TOWNS_26_VERIFIED")==1,
                    name+" missing barrel check")
        if record["target"]=="1.21.1":
            adapters=record["plan"].get("backports",{})
            crl=adapters.get("cristellib",{})
            require({"tt26","crl26"}<=keys and crl.get("bytecode")==69 and
                    adapters.get("t_and_t",{}).get("source")=="26.4" and crl.get("source")=="26.4",
                    name+" missing original 26.4 pair")
        if record["target"]=="26.1.2" and "tt26" in keys:
            port=record["plan"].get("backports",{}).get("t_and_t",{})
            require(port.get("source")=="26.4" and port.get("method")=="structures2612" and "crl612" in keys,
                    name+" missing structure conversion")
        if record["target"] in ("26.1.2","1.21.1"):
            if "anchors-0" in obs or probe=="gearwork.probe" or record["target"]=="26.1.2":
                require(obs["anchors-0"]==obs["anchors-1"]==obs["anchors-disk"]==towns.expected_frames(),
                        name+" misplaced clock frame")
                for i in range(2):
                    require(record["logs"][f"boot-{i}.log"]["markers"].get("LP_ANCHORS_VERIFIED")==1,
                            name+" missing frame check")
    if "treasure-0" in obs:
        loot=obs["treasure-0"]
        require(loot==obs["treasure-1"] and 15<=loot["minecraft:arrow"]<=60 and
                {k:v for k,v in loot.items() if k!="minecraft:arrow"}==
                {"minecraft:bow":2,"minecraft:crossbow":2,"minecraft:iron_sword":2},name+" invalid village loot")
    if "illusioner-0" in obs or probe=="gearwork.dungeons":
        prefix={"1.21.1":"minecraft:generic.","26.1.2":"minecraft:","26.4":"minecraft:"}[record["target"]]
        require(obs["illusioner-0"]==obs["illusioner-1"] and
                obs["illusioner-0"]["original"]=={"forge:entity_gravity":.08,"minecraft:generic.movement_speed":.5} and
                obs["illusioner-disk"]==obs["illusioner-0"]["target"]==
                {prefix+"gravity":.08,prefix+"movement_speed":.5},name+" bad illusioner")
        for i in range(2):
            markers=record["logs"][f"boot-{i}.log"]["markers"]
            attrs=record["logs"][f"boot-{i}.log"]["gravity_attributes"]
            require(not attrs.get("unresolved") and attrs.get("dungeons_arise") in (29,35) and
                    ("hives-0" not in obs or attrs["dungeons_arise"]==35),name+" missing migrations")
            require(markers.get("LP_TEMPLATE_GRAVITY")==markers.get("LP_ORIGINAL_ILLUSIONER")==1,
                    name+" missing attribute probe")
    if "hives-0" in obs or probe=="gearwork.dungeons":
        require(obs["hives-0"]==obs["hives-1"] and obs["hives-disk"]["gravity"]==obs["hives-0"]["gravity"]==[.08]*6 and
                obs["hives-disk"]["hives"]==obs["hives-0"]["hives"]==
                {"5,5":0,"5,7":1,"5,9":1,"7,5":2,"9,5":1,"11,5":0,"11,7":0,"11,9":1},name+" bad hives")
    if probe in ("gearwork.probe","gearwork.excavation") or "excavation-0" in obs:
        temple=obs["excavation-0"]
        require(temple==obs["excavation-1"] and temple["block_entities"]==
                {"minecraft:skull":5,"minecraft:dispenser":1,"minecraft:mob_spawner":3,
                 "minecraft:chest":4,"minecraft:trapped_chest":2} and temple["loot_tables"]==
                ["minecraft:chests/buried_treasure"]+3*["minecraft:chests/jungle_temple"] and
                temple["treasure"] and all(n and count>0 for n,count in temple["treasure"]),name+" bad temple")
    if probe=="gearwork.probe":
        require({"we7","rex12","arise16","ctov18","null19","terralith","cr21","mvs"}<=keys and
                ("chunk26" not in keys or "pregen-disk" in obs),name+" pack versions")


def validate_soak(record):
    name=record["id"]
    if name=="hour-39":
        cases=json.loads(Path(__file__).with_name("cases.json").read_bytes())
        require(record["probe"]=="endurance.pack" and record["runtime"]=="layerport121" and
                record["target"]=="1.21.1" and record["natural"] is True and
                sorted(m["key"] for m in record["inputs"])==sorted(cases["gearwork-39"]["mods"]),
                name+" wrong endurance inputs")
    continuous=record["probe"] in ("endurance.continuous","endurance.pack")
    short=record["probe"]=="endurance.transfer"
    expected=(30,1) if continuous else (2,1) if short else (12,2)
    shipped=0
    wireless=any(m["key"]=="ender20" for m in record["inputs"])
    require(len(record["runs"])==len(expected),name+" missing restart")
    baseline=None
    game_time=0
    for boot,size in enumerate(expected):
        trial=record["observations"][f"endurance-{boot}"]
        require(len(trial["rounds"])==trial["requested"]==size and
                record["logs"][f"boot-{boot}.log"]["markers"]["LP_SOAK_PASS"]==1,name+" incomplete cycle")
        for i,row in enumerate(trial["rounds"]):
            point=f"{name} {boot}:{i}"
            if name=="hour-39":
                require(row["loopback"]["players"]==0 and
                        row["process"]["peak_rss_mib"]>=row["process"]["rss_mib"]>0 and
                        row["gc"]["pauses"]>=row["gc"]["full"]>=0 and row["gc"]["max_pause_ms"]>0,
                        point+" missing process or player measurements")
            if baseline is None:
                baseline=row["reload"]
            require(row["index"]==i and row["reload"]==baseline and min(baseline.values())>0 and
                    row["game_time"]>game_time and row["loopback"]["version"]["protocol"]==767,
                    point+" changed recipes, version or time")
            if continuous or short:
                duration=4 if short else 120 if boot==0 else 15
                require(row["natural_s"]>=duration and row["natural_ticks"]>0 and
                        row["natural_tps"]==round(row["natural_ticks"]/row["natural_s"],3)
                        and row["game_time"]>=game_time+row["natural_ticks"],point+" incomplete wall time")
            else:
                require(row["sprint"]["ticks"]==12000 and row["game_time"]>=game_time+12000,
                        point+" incomplete sprint")
            game_time=row["game_time"]
            disk=row["disk"]
            if record["probe"] in ("endurance.pack","endurance.transfer"):
                require(row["forced"]["positions"]==[[0,0],[8,0]] and HASH.fullmatch(row["forced"]["sha256"]),
                        point+" wrong forced chunks on disk")
                if wireless:
                    batch=row["shipment"]
                    shipped+=batch["produced"]
                    require(1<=batch["produced"]<=64 and batch["received"]==shipped and batch["channel"]==4 and
                            (shipped+63)//64<=batch["slots"]<=27 and HASH.fullmatch(batch["network_sha256"]),
                            point+" missing or duplicate wireless shipment")
            require(row["industry"]["pump_rpm"]==-128 and row["industry"]["water_mb"]==6000 and
                    disk["press_rpm"]==128 and disk["sheet"]=={"id":"create:iron_sheet","count":1} and
                    disk["delivered"]=={"id":"minecraft:water","amount":6000} and
                    disk["charged"]=={"id":"ae2:charged_certus_quartz_crystal","count":1} and
                    disk["joules"]>=row["industry"]["cube_j"]>0 and
                    HASH.fullmatch(disk["region_sha256"]) and HASH.fullmatch(disk["level_sha256"]),
                    point+" machine or save mismatch")


def rows(records):
    for record in sorted(records,key=lambda item:item["id"]):
        for item in record["inputs"] or [{}]:
            if item.get("role")=="test-helper":
                continue
            yield [record["id"],record["target"],record["java"],record["runtime"],record["status"],
                   len(record.get("runs",[])),item.get("project",""),item.get("catalog_version",""),
                   item.get("detected_version",""),item.get("detected_source",""),
                   item.get("detected_kind","")," ".join(item.get("catalog_games",[])),
                   " ".join(item.get("catalog_loaders",[])),item.get("name",""),item.get("sha256",""),
                   record["scope"],record["limitations"]]


def catalog(records):
    handles=io.StringIO(newline="")
    writer=csv.writer(handles,lineterminator="\n")
    writer.writerow(["case","target","java","runtime","case_result","server_runs","project","release_version",
                     "detected_version","detected_source_game","detected_ecosystem","catalog_games",
                     "catalog_loaders","filename","sha256","scope","limitations"])
    for values in rows(records):
        writer.writerow(["'"+v if isinstance(v,str) and v[:1] in ("=","+","-","@") else v for v in values])
    index=[]
    for r in sorted(records,key=lambda item:item["id"]):
        summary={k:r[k] for k in ("id","target","runtime","probe","kind","java","status","scope","limitations","loader_sha256") if k in r}
        summary["originals"]=[i["key"] for i in r["inputs"] if i["role"]=="original"]
        summary["runs"]=len(r.get("runs",[]))
        summary["file"]="observations/"+r["id"]+".json"
        summary["sha256"]=digest(encoded(r))
        index.append(summary)
    return {"compatibility.csv":handles.getvalue().encode("utf-8-sig"),"compatibility.json":encoded(index)}


def publish(records, output):
    index=catalog(records)
    entries = {"observations/"+r["id"]+".json":encoded(r) for r in records}
    require(len(entries)==len(records) and bool(records),"Empty input or conflicting IDs")
    for key,body in {**entries,**index}.items():
        target = output/key
        target.parent.mkdir(exist_ok=True,parents=True)
        target.write_bytes(body)
    verify(output)


def compare_connected(data):
    import connected
    basic={"cr21","connected"}
    dye=basic|{"dye21"}
    complete=dye|{"moon21","supp21","suppsquared21"}
    missing={"create_connected:blocks/dye_depot_"+c+"_fan_dyeing_catalyst" for c in connected.COLORS}
    integration={prefix+"_"+color for color in connected.COLORS for prefix in
            ("supplementaries:blocks/flag","supplementaries:blocks/candle_holder",
             "suppsquared:blocks/gold_candle_holder","supplementaries:dye_candle_holder",
             "suppsquared:gold_candle_holder","supplementaries:flag",
             "suppsquared:dye_gold_candle_holder","supplementaries:candle_holder")}
    pairs=(("connected-21-alone","connected-21-native",basic,missing),
           ("connected-21-dye","connected-21-dye-native",dye,integration),
           ("connected-21-full","connected-21-full-native",complete,set()))
    for host,native,keys,expected in pairs:
        if host not in data and native not in data:
            continue
        require(host in data and native in data,host+" missing native comparison")
        for name,runtime in ((host,"layerport121"),(native,"neo")):
            rec=data[name]
            require(rec["runtime"]==runtime and rec["probe"]=="connected.probe" and
                    rec["target"]=="1.21.1" and rec["status"]==("inspect" if expected else "passed") and
                    {i["key"] for i in rec["inputs"]}==keys,name+" unexpected combination or status")
            for run in rec["runs"]:
                resources=[]
                for line in run["errors"]:
                    entry=re.search(r"(?:loot_table\]:|Parsing error loading recipe )([a-z0-9_:./]+)(?: - |$)",line)
                    require(entry and (("loot_table]:" in line)==(":blocks/" in entry[1])),name+" unrecognized failure")
                    resources.append(entry[1])
                require(sorted(resources)==sorted(expected),name+" different optional resources failed")
        for boot in range(2):
            a,b=(data[key]["observations"][f"connected-{boot}"] for key in (host,native))
            require(a["battery"]["rpm"]==b["battery"]["rpm"] and
                    all(a[k]==b[k] for k in ("rotation","lanes")) and
                    all(a["disk"].get(k)==b["disk"].get(k) for k in ("items","catalysts","rotation")),
                    host+" unexpected clutch, battery or drop results")


def compare_packs(records):
    """Same original inputs. Compare geometry, not randomized chest rolls."""
    import palette
    data={r["id"]:r for r in records}
    palette.compare(data)
    compare_connected(data)
    compare_power(data)
    compare_railway(data)
    if "electrical-20-cc-packets" in data:
        import extrusion
        require("electrical-20-packets" in data,"Missing comparison without CC:Tweaked")
        base=None
        for computer,key in enumerate(("electrical-20-packets","electrical-20-cc-packets")):
            rec=data[key]
            inputs=["cr21","createadd","extruder20","ender20","_extrusion"]+(["cc"] if computer else [])
            require(rec["runtime"]=="layerport121" and rec["target"]=="1.21.1" and rec["status"]=="passed" and
                    rec["probe"]=="extrusion.packets" and sorted(i["key"] for i in rec["inputs"])==sorted(inputs),
                    key+" incorrect recipe probe or mod set")
            packet=rec["observations"]["electrical-packet-0"]
            extrusion.validate_electrical(packet,bool(computer))
            if base is not None:
                require(packet["recipes"]==base["recipes"] and
                        set(packet["visible"])==set(base["visible"])|{"digital_adapter"},
                        key+" unexpected conditional recipes or creative items")
            base=packet
    pairs={"sparse-20":"loader_grid.probe","grid-20":"crafter_grid.probe","crafts-20":"crafts.probe","drive-20":"drive.probe",
           "electrical-20":"electrical.probe","burner-20":"burner.probe","feedback-20":"feedback.probe"}
    for case,probe in pairs.items():
        control=data.get(case+"-native")
        target=data.get(case+"-upgrade")
        if not (control or target):
            continue
        require(control and target,case+" missing cross-version pair")
        addon={"grid-20":"ender20","sparse-20":"power20"}.get(case,"createadd")
        for rec,version,engine,core in ((control,"1.20.1","forge","create"),(target,"1.21.1","layerport121","cr21")):
            inputs=[core,addon]
            if case in ("drive-20","feedback-20"):
                inputs.append("cc20" if engine=="forge" else "cc")
            require(rec["target"]==version and rec["runtime"]==engine and rec["status"]=="passed" and
                    rec["probe"]==probe and sorted(i["key"] for i in rec["inputs"])==sorted(inputs),
                    rec["id"]+" inconsistent comparison inputs")
        for i in range(2):
            key=case.split("-")[0]+f"-{i}"
            a,b=(rec["observations"][key] for rec in (control,target))
            if case=="burner-20":
                def thermal(lines):
                    return {fluid:{k:v for k,v in line.items() if k!="ticks"} for fluid,line in lines.items()}
                require(thermal(a["lines"])==thermal(b["lines"]),case+" fuel results differ")
            elif case=="crafts-20":
                require(all(a[k]==b[k] for k in ("rpm","outputs","tesla","extracted")),case+" production differs")
            elif case in ("drive-20","feedback-20"):
                def drive_samples(row):
                    return [{k:v for k,v in state.items() if k!="energy"} for state in row["states"]]
                key="sheet" if case=="drive-20" else "sheets"
                require(drive_samples(a)==drive_samples(b) and a["disk"][key]==b["disk"][key] and
                        a["disk"]["program"]==b["disk"]["program"] and
                        (case=="drive-20" or a["history"]==b["history"]),case+" peripheral or press results differ")
            else:
                require(a["original"]==b["original"] and
                        all(a["disk"][k]==b["disk"][k] for k in a["disk"] if k not in {"region","entities"}),
                        case+" saved items differ")
    if "wire-26-control" in data:
        reference=data["wire-26-control"]
        require(reference["status"]=="passed" and any(x["key"]=="ac26" for x in reference["inputs"]),
                "Missing 26.4 redstone control")
        for rec in records:
            if rec["status"]=="passed" and rec.get("probe")=="wires.order":
                for i in range(2):
                    name=f"wire-order-{i}"
                    require(reference["observations"][name]==rec["observations"][name],
                            rec["id"]+" dropper order differs from 26.4")
    pairs=[("towns-21","towns-21-native"),("tavern-26","tavern-26-native"),
           ("towns-back-loot","towns-26-loot-native"),("towns-back-config","towns-config-native"),
           ("towns-direct-loot","towns-26-loot-native"),("towns-direct-config","towns-config-native")]
    for primary,control in pairs:
        if primary not in data or control not in data:
            continue
        a,b=data[primary],data[control]
        require(a["status"]==b["status"]=="passed" and b["runtime"] in ("neo","neo26"),
                primary+" comparison requires successful native and LayerPort trials")
        require({x["sha256"] for x in a["inputs"]}=={x["sha256"] for x in b["inputs"]},
                primary+" original archives differ")
        for i in range(2):
            x,y=a["observations"],b["observations"]
            require(x[f"locations-{i}"]==y[f"locations-{i}"],primary+" natural geometry differs")
            if primary.startswith(("towns-back","towns-direct")):
                expected="1.21.1" if primary.startswith("towns-back") else "26.4"
                require(a["target"]==expected and b["target"]=="26.4",primary+" invalid target")
                for k in ("settings_sha256","template_sha256","placement","forest","table"):
                    require(x[f"towns-{i}"][k]==y[f"towns-{i}"][k],primary+" changed "+k)


def verify(output):
    records=[]
    for path in sorted((output/"observations").glob("*.json")):
        data=path.read_bytes()
        record=json.loads(data)
        require(path.stem==record["id"] and data==encoded(record),path.name)
        validate(record)
        records.append(record)
    require(records,"No records")
    compare_packs(records)
    for key,body in catalog(records).items():
        require((output/key).read_bytes()==body,key+" does not match observations")
    print("Validated",len(records),"observations",dict(collections.Counter(r["status"] for r in records)))


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--out",type=Path,default=server.ROOT/"docs")
    cli.add_argument("--manifest",type=Path,help="Local JSON list of path, name, scope, limitations, runtime and probe")
    a=cli.parse_args()
    if a.manifest:
        inputs=json.loads(a.manifest.read_bytes())
        publish([export_trial(Path(row["path"]),**{k:v for k,v in row.items() if k!="path"}) for row in inputs],a.out)
    else:
        verify(a.out)
