"""Differential checks of old Nether decorators on a bounded block fixture.

Uses the unpatched, mapped 1.21.1 game and the 26.4 game in separate JVMs.
Run after a full local build and preparation of both official server bundles.
"""
from pathlib import Path
import argparse
import collections
import hashlib
import json
import os
import re
import subprocess
import sys
import zipfile

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT))
import build

NAMES=("vine8","vine2","vine1","lights","small","large","lava","weeping")
ROW=re.compile(r"LP_SCATTER (\w+) (\d+) (\d+) (true|false) (\d+) (-?\d+) ([0-9a-f]{64})")


def paths(cache,profile,jar,code,lab):
    if code=="v26":
        with zipfile.ZipFile(jar) as artifact:
            import io
            with zipfile.ZipFile(io.BytesIO(artifact.read("lib/layerport-core.jar"))) as core:
                adapter=lab/"api26.jar"
                adapter.write_bytes(core.read("layerport-api26.jar"))
        return [adapter,*build.game26_paths(cache)]
    api=json.loads((ROOT/"src/main/resources/neo-api-1.21.1.json").read_bytes())
    original=[]
    for key in ("mapped","resources"):
        record=api[key]
        path=profile/record["file"]
        if build.digest(path.read_bytes())!=record["sha256"]:
            raise ValueError(f"Unexpected mapped game input {key}")
        original.append(path)
    return [*original,*build.game_paths(cache,"1.21.1")[1:]]


def run(cache,profile,jar,code,lab,compile_only=False):
    cp=paths(cache,profile,jar,code,lab)
    dest=lab/code
    build.compile_java("tests/nether/"+code,dest,cp,"21" if code=="v21" else "25",
                       [Path("tests/nether/common/Scatter.java")])
    if compile_only:
        return
    log=lab/(code+".log")
    cmd=["java","-XX:ActiveProcessorCount=1","-Xmx384m","-Dfile.encoding=UTF-8",
         "-cp",os.pathsep.join(map(str,[dest,*cp])),"org.layerport.v26.Scatter"]
    with log.open("xb") as stream:
        r=subprocess.run(cmd,cwd=lab,stdout=stream,stderr=subprocess.STDOUT,timeout=140)
    if r.returncode:
        raise AssertionError(f"Comparison runtime {code} failed. Inspect {log}")
    rows={}
    for text in log.read_text(encoding="utf-8",errors="replace").splitlines():
        m=ROW.search(text)
        if not m:
            continue
        key=m[1],int(m[2]),int(m[3])
        if key in rows:
            raise AssertionError("Repeated sample "+str(key))
        rows[key]=(m[4]=="true",int(m[5]),int(m[6]),m[7])
    if set(rows)!={(name,i,j) for name in NAMES for i in range(6) for j in range(16)}:
        raise AssertionError("Missing or unexpected scatter records")
    if any(not any(count for (name,_,_),(ok,count,*_) in rows.items() if name==target and ok)
           for target in NAMES):
        raise AssertionError("No positive placement for an input family")
    return rows


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache",type=Path,required=True)
    parser.add_argument("--neo-api",type=Path,required=True)
    parser.add_argument("--loader",type=Path,default=ROOT/"dist"/f"layerport-{build.VERSION}.jar")
    parser.add_argument("--lab",type=Path,required=True)
    parser.add_argument("--compile-only",action="store_true")
    args=parser.parse_args()
    lab=args.lab.resolve()
    lab.mkdir(parents=True,exist_ok=False)
    reference,observed=[run(args.cache.resolve(),args.neo_api.resolve(),args.loader.resolve(),code,lab,args.compile_only)
                        for code in ("v21","v26")]
    if args.compile_only:
        print("Compiled both scatter drivers")
        return
    errors=[(k,v,observed[k]) for k,v in reference.items() if observed[k]!=v]
    if errors:
        print(collections.Counter(k[0] for k,_,_ in errors))
        raise AssertionError(f"{len(errors)} mismatches, first {errors[0]}")
    report={"loader_sha256":build.digest(args.loader.read_bytes()),
            "samples":len(observed),"matches":len(reference),
            "cases":{name:sum(v[1] for k,v in observed.items() if k[0]==name) for name in NAMES},
            "trace_sha256":hashlib.sha256(json.dumps(sorted(observed.items()),separators=(",",":")).encode()).hexdigest()}
    (lab/"results.json").write_text(json.dumps(report,indent=2)+"\n",encoding="ascii")
    print(json.dumps(report))


if __name__=="__main__":
    main()
