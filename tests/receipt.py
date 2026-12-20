"""Cross-check a Windows delivery receipt with archived game measurements. Does not launch Minecraft."""
from pathlib import Path
import argparse
import hashlib
import json
import re
import subprocess

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/"docs"/"installation.json"


def read(path):
    return json.loads(path.read_bytes())


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f,"sha256").hexdigest()


def require(value,msg):
    if not value:
        raise ValueError(msg)


def collect(exe,source,launcher,copy):
    data=subprocess.run([exe,"--info"],capture_output=True,check=True).stdout.decode("ascii").strip()
    match=re.fullmatch(r"(\S+) (\S+) ([a-f0-9]{64}) client=(\d+) server=(\d+) files=(\d+) bytes=(\d+)",data)
    if not match:
        raise ValueError(data[:80])
    manifest=read(source/"Gearwork.json")
    require((manifest["client"],manifest["server"])==(int(match[4]),int(match[5])),"Setup count mismatch")
    subprocess.run([exe,"--verify",source],check=True)
    require((source/".gearwork-install").read_text(encoding="ascii")==match[3],"Wrong instance")
    require((manifest["pack"],manifest["id"])==(match[1],match[2]),"Wrong version")
    return dict(instance=manifest,setup_sha256=sha(exe),catalog_sha256=match[3],
                files=int(match[6]),bytes=int(match[7]),launcher=read(launcher),copy=read(copy))


def verify(data):
    instance=data["instance"]
    setup=data["setup_sha256"]
    require(all(re.fullmatch(r"[a-f0-9]{64}",value) for value in (setup,data["catalog_sha256"],instance["loader_sha256"])),
            "Bad checksum")
    require(instance["target"]=="1.21.1" and data["files"]>4000 and data["bytes"]>1_000_000_000,
            "Incomplete installer")
    suffix=str(instance["client"])
    check=data["copy"]
    require(check["pack"]==instance["pack"] and check["setup"]==setup and check["loader"]==instance["loader_sha256"],
            "Copy test concerns another release")
    require(all(check.get("source_has_"+key) for key in ("test_world","eula","client_trial")),"Missing copy controls")
    require([(r["action"],r["code"])for r in check["calls"]]==[("--install",0),("--verify",0),("--install",1),
            ("--verify",1),("--verify",1),("--verify",0)],"Failed negative checks")
    launcher=data["launcher"]
    require(launcher["hmcl"]==read(ROOT/"installer/platform.lock.json")["hmcl"]["sha256"] and
            launcher["loader"]==instance["loader_sha256"] and
            re.fullmatch(r"LP_HMCL_RESOLVED versions=2 entry=io\.layerport\.boot\.Boot game=1\.21\.1 libraries=[1-9]\d* layerport=1",
                         launcher["result"]),"HMCL failed to resolve the profile")
    cases=read(ROOT/"tests/cases.json")
    for role,case,trial in [("client","-client","setup-demo-press-"+suffix),("server","","setup-dedicated-"+suffix)]:
        keys=cases[instance["pack"]+case]["mods"]
        require(instance[role]==check[role]==len(keys),"Count mismatch")
        record=read(ROOT/"docs/observations"/(trial+".json"))
        wanted="verified-live" if role=="client" else "passed"
        require(record["status"]==wanted and record["loader_sha256"]==instance["loader_sha256"],"Wrong installed build")
        require(sorted(x["key"] for x in record["inputs"] if x["role"]=="original")==sorted(keys),
                "Original files differ from plan")
        if role=="server":
            observations=record["observations"]
            require(len(record["runs"])==2 and all(r["exit"]==0 and not r["errors"] for r in record["runs"])
                    and observations["hives-disk"]["gravity"]==[.08]*6,
                    "Missing installed restart or stored bees")
            if "tt26" in keys:
                import towns
                require(observations["anchors-0"]==observations["anchors-1"]==
                        observations["anchors-disk"]==towns.expected_frames(),"Lost a hanging item")
                stored=observations["towns-disk"]
                require(stored["table"]==towns.CHEST and len(stored["barrels"])==8 and all(stored["barrels"]) and
                        observations["towns-0"]==observations["towns-1"] and
                        observations["towns-1"]["barrels"]==stored["barrels"],"Lost village loot data")
            if "incend21" in keys:
                require(observations["inferno-0"]==observations["inferno-1"] and
                        observations["inferno-0"]["artifacts"],"Missing Nether reward on reload")
        else:
            machine=record["observations"]["machine"]
            require(record["observations"]["demo"]["gl_api_errors"]==0 and machine["press_rpm"]==128 and
                    machine["sheet"]=={"id":"create:iron_sheet","count":1},"Missing live rendering or product")
            if "extruder20" in keys:
                import demo
                demo.verify_live(record["events"],machine)
                demo.verify_pages(record["events"])
                require(machine["extruder"]["count"]>0,"Missing mixed Forge extruder output")
            if "power20" in keys:
                import demo
                demo.verify_power_icons(record["events"])
                demo.verify_crafts_pages(record["events"])
                demo.verify_rejoin(record["events"])
                demo.verify_history(record["events"],machine)
            if "ender20" in keys:
                require(machine["transmitter"]["channel"]==3 and "TX_RELEASED maps=30" in record["events"],
                        "Transmitter GUI or world shutdown failed")
    for case in ("gearwork-"+suffix+"-tests","gearwork-"+suffix+"-protocol"):
        record=read(ROOT/"docs/observations"/(case+".json"))
        require(record["loader_sha256"]==instance["loader_sha256"] and record["status"]=="passed" and
                sorted(x["key"] for x in record["inputs"] if x["role"]=="original")==sorted(cases[instance["pack"]]["mods"]),
                "Missing passing Create test with the installed build and original mods")
        if case.endswith("-tests"):
            tests=record["observations"]["gametests"]
            reference=read(ROOT/"docs/observations/create-tests-native.json")["observations"]["gametests"]
            require(len(tests)==64 and tests.keys()==reference.keys() and
                    all(t["template"]==reference[key]["template"] and len(t["reports"])==1 and
                        t["reports"][0]["result"]=="PASS" for key,t in tests.items()),"Incomplete Create test suite")
        else:
            reference=read(ROOT/"docs/observations/protocol-runtime-native.json")["observations"]["network-0"]
            require(len(reference["packets"])==6 and record["observations"]["network-0"]==reference,
                    "Create packet or filter does not match native NeoForge")
    soak=read(ROOT/"docs/observations"/("hour-"+suffix+".json"))
    require(soak["status"]=="passed" and soak["loader_sha256"]==instance["loader_sha256"] and
            [run["exit"] for run in soak["runs"]]==[0,0] and
            sorted(x["key"] for x in soak["inputs"] if x["role"]=="original")==sorted(cases[instance["pack"]]["mods"]),
            "Endurance evidence does not match the installed build")
    import evidence
    evidence.validate(soak)
    evidence.validate_soak(soak)
    print("Verified installer receipt",instance["pack"],data["files"],data["bytes"])


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--setup",type=Path)
    cli.add_argument("--source",type=Path)
    cli.add_argument("--launcher",type=Path)
    cli.add_argument("--copy",type=Path)
    args=cli.parse_args()
    argsList=(args.setup,args.source,args.launcher,args.copy)
    if any(argsList):
        if not all(argsList): cli.error("Supply all four paths when regenerating")
        data=collect(*(p.resolve() for p in argsList))
        if data["instance"]["pack"]!="gearwork-33":
            cli.error("This historical receipt is for Gearwork 33. Use gearwork_receipt.py for Gearwork 39")
        verify(data)
        OUT.write_bytes((json.dumps(data,indent=2,sort_keys=True)+"\n").encode())
    else:
        verify(read(OUT))
        import gearwork_receipt
        gearwork_receipt.verify(read(gearwork_receipt.OUT))
