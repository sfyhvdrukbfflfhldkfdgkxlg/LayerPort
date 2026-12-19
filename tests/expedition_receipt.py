"""Check the 26.1.2 Windows installers, saved trials and HMCL receipt without requiring game files in CI."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import stat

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


def verify(data):
    meta=data["instance"]
    cases=read(ROOT/"tests/cases.json")
    version=(ROOT/"VERSION").read_text(encoding="ascii").strip()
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
        name="setup-expedition-2612-"+role
        record=read(ROOT/"docs/observations"/(name+".json"))
        evidence.validate(record)
        require(record["id"]==name and record["target"]==meta["target"] and
                record["loader_sha256"]==meta["loader_sha256"] and record["runtime"]=="layerport",
                "Unexpected runtime or build in "+name)
        originals=[i["key"] for i in record["inputs"] if i["role"]=="original"]
        require(len(originals)==meta[role]==len(expected) and set(originals)==expected,
                "Original archives differ from the catalog")
        obs=record["observations"]
        if role=="server":
            require(record["status"]=="passed" and record["probe"]=="combined.cross" and
                    len(record["runs"])==2 and obs["keys-0"]==obs["keys-1"] and
                    obs["anchors-0"]==obs["anchors-1"] and obs["towns-0"]==obs["towns-1"],
                    "Missing region, equipment or restart measurements")
        else:
            require(record["status"]=="verified-exploration" and record["kind"]=="demo26" and
                    obs["rendering"]["iris"] and obs["rendering"]["visible"][-1]>0 and
                    not obs["rendering"]["shaders"],"Missing default client renderer")
    print("Verified Expedition receipt",meta["target"],data["files"],data["bytes"])


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--format-result",type=Path)
    cli.add_argument("--launcher",type=Path)
    cli.add_argument("--compare",type=Path,nargs=2,metavar=("NETWORK","OFFLINE"),
                     help="Two clean folders to compare when producing the receipt")
    cli.add_argument("--instance",type=Path,help="Check all files in a clean copy against the saved receipt")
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
        OUT.write_bytes((json.dumps(data,indent=2,sort_keys=True)+"\n").encode())
