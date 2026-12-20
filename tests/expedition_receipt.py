"""Check the 26.1.2 Windows installers, saved trials and HMCL receipt without requiring game files in CI."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import stat
import zipfile

import evidence
from receipt import read, require, sha


ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/"docs/installation-2612.json"
PACK="expedition-2612-cross"
SCAN="server/.layerport/report.json"


def manifest(root):
    """Hash the clean instance, retaining every diagnostic except the scan duration."""
    root=root.resolve(strict=True)
    require(read(root/"Gearwork.json")["pack"]==PACK,"Wrong installed pack")
    listing={}
    for path in root.rglob("*"):
        info=path.lstat()
        require(not path.is_symlink() and not getattr(info,"st_file_attributes",0)&stat.FILE_ATTRIBUTE_REPARSE_POINT,
                "Unexpected link in installed directory")
        if path.is_dir():
            continue
        require(path.is_file(),"Expected a regular file")
        rel=path.relative_to(root).as_posix()
        if rel==SCAN:
            report=read(path)
            elapsed=report.pop("discoveryMs")
            require(type(elapsed) is int and elapsed>=0 and report["target"]=="26.1.2" and
                    report["side"]=="server" and report["status"]=="static-only" and report["errors"]==[],
                    "Invalid scan result")
            normalized=json.dumps(report,sort_keys=True,separators=(",",":")).encode("ascii")
            listing[rel]=[len(normalized),hashlib.sha256(normalized).hexdigest()]
        else:
            listing[rel]=[info.st_size,sha(path)]
    require(SCAN in listing and not {"server/eula.txt","accounts.json","hmcl.json"} & set(listing)
            and not any({"world","saves"} & set(Path(rel).parts) for rel in listing),
            "Use an unplayed installation")
    raw=json.dumps(listing,sort_keys=True,separators=(",",":")).encode("ascii")
    return {"files":len(listing),"manifest_sha256":hashlib.sha256(raw).hexdigest()}


def verify_installers(folder,data,*,setup="Expedition-26.1.2-Setup",pack=PACK):
    """Bind downloaded artifacts to the measured binaries, loader and original mods without running them."""
    jar=folder/(setup+".jar")
    require(sha(jar)==data["jar_sha256"] and sha(folder/(setup+".exe"))==data["exe_sha256"],
            "Installer file differs from the measured release")
    with zipfile.ZipFile(jar) as z:
        require(len(z.namelist())==len(set(z.namelist())) and z.testzip() is None,
                "Invalid JAR installer")
        raw=z.read("setup/catalog.json")
        manifest=json.loads(raw)
        loader=hashlib.sha256(z.read("setup/loader.jar")).hexdigest()
    instance=data["instance"]
    require(hashlib.sha256(raw).hexdigest()==data["catalog_sha256"] and loader==instance["loader_sha256"],
            "Different embedded loader or catalog")
    require(all(manifest[k]==instance[k] for k in ("id","pack","client","server")),
            "Pack selection differs from measured profiles")
    rows=manifest["files"]
    by_name={f["path"]:f for f in rows}
    require(len(rows)==len(by_name)==data["files"] and sum(f["size"] for f in rows)==data["bytes"],
            "Bad catalog counts")
    require(by_name[manifest["loader"]]["sha"]==loader,"Client loader differs")
    cases=read(ROOT/"tests/cases.json")
    for name,prefix in ((pack,"server/mods/"),(pack+"-client",".minecraft/versions/"+instance["id"]+"/mods/")):
        expected={prefix+evidence.LOCK[key]["filename"]:evidence.LOCK[key]["sha256"] for key in cases[name]["mods"]}
        actual={f["path"]:f["sha"] for f in rows if f["path"].startswith(prefix)}
        require(actual==expected,"Installer mod filenames or hashes differ from "+name)
    print("Verified both installers, embedded loader and all original mod hashes")


def verify(data):
    meta=data["instance"]
    cases=read(ROOT/"tests/cases.json")
    # This receipt verifies the published alpha.5 binaries even on later
    # development branches. The packaging gate separately checks the current build.
    version="0.1.0-alpha.5"
    require(meta["loader_sha256"]=="e6dc6010929eb008121cd23e0057aeb70dd616e9e560440a00b3f0cec9b088b7",
            "Wrong Expedition alpha.5 loader")
    require(meta["target"]=="26.1.2" and meta["pack"]==PACK and meta["id"]=="26.1.2-LayerPort-"+version,
            "Wrong Expedition profile")
    require(data["files"]>4752 and data["bytes"]>1_000_000_000 and data["source"] in ("offline","download"),
            "Incomplete installation")
    require(data["verified"]==["jar","exe"] and data["rejected"]==["overwrite","extra-mod","altered-demo-args"],
            "Missing installer checks")
    clean=data["clean"]
    require(clean["files"]>=data["files"] and evidence.HASH.fullmatch(clean["manifest_sha256"]) and
            clean["manifest_sha256"]!=data["catalog_sha256"],"Incomplete clean copy comparison")
    for h in (data["jar_sha256"],data["exe_sha256"],data["catalog_sha256"],meta["loader_sha256"]):
        require(bool(evidence.HASH.fullmatch(h)),"Invalid SHA-256")
    require(len({data["jar_sha256"],data["exe_sha256"],data["catalog_sha256"],meta["loader_sha256"]})==4,
            "Repeated artifact identity")
    hmcl=data["launcher"]
    require(hmcl["hmcl"]==read(ROOT/"installer/platform.lock.json")["hmcl"]["sha256"] and
            hmcl["loader"]==meta["loader_sha256"] and re.fullmatch(
                r"LP_HMCL_RESOLVED versions=2 entry=io\.layerport\.boot\.Boot game=26\.1\.2 libraries=[1-9]\d* layerport=1",
                hmcl["result"]),"HMCL did not resolve 26.1.2")
    common=set(cases[PACK]["mods"])
    client=set(cases[PACK+"-client"]["mods"])
    require(client-common=={"sodium612","iris612"} and common<=client,"Invalid client-only mod selection")
    for role,expected in (("client",client),("server",common)):
        name="setup-expedition-2612-"+role+"-alpha5"
        record=read(ROOT/"docs/observations"/(name+".json"))
        require(record["id"]==name and record["target"]==meta["target"] and
                record["loader_sha256"]==meta["loader_sha256"] and record["runtime"]=="layerport",
                "Unexpected runtime or build in "+name)
        evidence.validate(record)
        originals=[i["key"] for i in record["inputs"] if i["role"]=="original"]
        require(len(originals)==meta[role]==len(expected) and set(originals)==expected,
                "Original archives differ from the catalog")
        obs=record["observations"]
        if role=="server":
            require(record["status"]=="passed" and record["probe"]=="combined.cross" and
                    len(record["runs"])==2 and obs["keys-0"]==obs["keys-1"] and
                    obs["anchors-0"]==obs["anchors-1"] and obs["towns-0"]==obs["towns-1"],
                    "Missing region, equipment or restart measurements")
            first,second=(record["logs"][f"boot-{i}.log"] for i in range(2))
            require(max(first["behind_ms"])==50346 and max(second["behind_ms"])==2999 and
                    first.get("empty_template_pools")=={
                       "dungeons_arise:underworld/foundry/foundry_corridor_gears":4,
                       "kaisyn:village/exclusives/mediterranean/villager_bishop":1},
                    "Missing server lag or structure warnings from the measured release")
        else:
            require(record["status"]=="verified-exploration" and record["kind"]=="demo26" and
                    obs["rendering"]["iris"] and obs["rendering"]["visible"][-1]>0 and
                    not obs["rendering"]["shaders"],"Missing default client renderer")
    # A working 26.1.2 client does not exercise the separate 1.21.1 API bootstrap.
    # Keep both launch paths and the 26.4 server tied to the same tested executable.
    assemblies={}
    for case,record_id in (
        ("gearwork-33","gearwork-33-gametests-alpha5"),
        ("gearwork-33","gearwork-33-assembly-alpha5-failure"),
        ("gearwork-33","gearwork-33-packets-alpha5"),
        ("gearwork-33-client","gearwork-33-demo-alpha5"),
        ("gearwork-33-transfer","gearwork-33-transfer-alpha5"),
        ("expedition-26-towns","expedition-26-towns-alpha5"),
        ("tavern-2612-keys","tavern-2612-keys-alpha5"),
        (PACK+"-client","expedition-2612-shader-alpha5"),
    ):
        trace=read(ROOT/"docs/observations"/(record_id+".json"))
        inputs=[item["key"] for item in trace["inputs"] if item["role"]=="original"]
        target=cases[case]["target"]
        expected="layerport121" if target=="1.21.1" else "layerport"
        require(trace["id"]==record_id and trace["target"]==target and trace["runtime"]==expected
                and trace["loader_sha256"]==meta["loader_sha256"] and sorted(inputs)==sorted(cases[case]["mods"]),
                "Regression input changed in "+record_id)
        evidence.validate(trace)
        obs=trace["observations"]
        if "assembly-0" in obs:
            assemblies[trace["status"]]=obs["assembly-0"]
        if record_id=="gearwork-33-assembly-alpha5-failure":
            require(trace["status"]=="failed" and "assembly-0" in obs and
                    trace["logs"]["boot-0.log"]["test_reports"]=={"PASS":63,"FAIL":1},
                    "Lost the upstream precision-mechanism failure")
        elif case=="gearwork-33-client":
            machine=obs["machine"]
            require(trace["kind"]=="client-demo-live" and trace["status"]=="verified-live"
                    and trace["shaders"] is False and "TX_RETURN title" in trace["events"]
                    and machine["sheet"]=={"count":1,"id":"create:iron_sheet"}
                    and machine["extruder"]["product"]=="minecraft:basalt" and machine["extruder"]["count"]>0
                    and len(machine["history"]["entries"])==5 and machine["transmitter"]["channel"]==3,
                    "Missing press, extrusion, recipes or transmitter results in "+record_id)
        elif case==PACK+"-client":
            require(trace["status"]=="verified-exploration" and obs["rendering"]["shaders"] and
                    obs["rendering"]["iris"] and obs["rendering"]["markers"]==[192,192],
                    "Missing shader output in "+record_id)
        else:
            require(trace["status"]=="passed","Regression failed in "+record_id)
            if "gametests" in record_id:
                require(trace["probe"]=="create_suite.probe" and len(obs["gametests"])==64 and "assembly-0" in obs,
                        "Missing original Create tests")
            elif "packets" in record_id:
                require(trace["probe"]=="create_suite.packets" and len(obs["network-0"]["packets"])==6,
                        "Missing Create packet results")
                reference=read(ROOT/"docs/observations/protocol-runtime-native.json")
                require(reference["runtime"]=="neo" and reference["target"]==target and
                        reference["status"]=="passed" and
                        reference["observations"]["network-0"]==obs["network-0"],
                        "Payload identity or filter outcome differs from the native control")
            else:
                require(len(trace["runs"])==2,"Restart missing in "+record_id)
    require(set(assemblies)=={"passed","failed"} and
            all(assemblies["passed"][k]==assemblies["failed"][k] for k in ("template_sha256","weights"))
            and assemblies["passed"]["region_sha256"]!=assemblies["failed"]["region_sha256"],
            "Create comparison needs two distinct saves with matching template and output weights")
    print("Verified Expedition receipt and cross-target regressions",meta["target"],data["files"],data["bytes"])


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--format-result",type=Path)
    cli.add_argument("--launcher",type=Path)
    cli.add_argument("--compare",type=Path,nargs=2,metavar=("NETWORK","OFFLINE"),
                     help="Two clean folders to compare when producing the receipt")
    cli.add_argument("--instance",type=Path,help="Check all files in a clean copy against the saved receipt")
    cli.add_argument("--installers",type=Path,help="Verify measured JAR and EXE files in this folder")
    args=cli.parse_args()
    if not args.format_result and not args.launcher and not args.compare:
        data=read(OUT)
        verify(data)
        if args.instance:
            require(manifest(args.instance)==data["clean"],"Installed files differ from the clean instance")
            print("Verified clean copy",data["clean"]["files"],"files")
    else:
        if not args.format_result or not args.launcher or not args.compare or args.instance:
            cli.error("Supply --format-result, --launcher and --compare NETWORK OFFLINE together")
        left,right=args.compare
        require(not left.samefile(right),"Supply two different installations")
        data=read(args.format_result)
        data["launcher"]=read(args.launcher)
        data["clean"]=manifest(left)
        require(data["clean"]==manifest(right),"Download and offline copy differ")
        require(all(read(root/"Gearwork.json")==data["instance"] for root in args.compare),"Instance mismatch")
        verify(data)
        if args.installers:
            verify_installers(args.installers,data)
        OUT.write_bytes((json.dumps(data,indent=2,sort_keys=True)+"\n").encode())
    if args.installers and not args.compare:
        verify_installers(args.installers,data)
