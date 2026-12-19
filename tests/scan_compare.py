"""A/B scan speed check. Accept only identical reports apart from measured wall time."""
import argparse
import hashlib
import json
from pathlib import Path
import statistics
import subprocess
import time

import server


def compare(pair, cache, source, output, rounds):
    output.mkdir(parents=True,exist_ok=False)
    report={"java":21,"target":"1.21.1","inputs":{p.name:server.sha(p) for p in sorted(source.glob("*.jar"))}}
    if not report["inputs"]:
        raise ValueError("No originals")
    reference=None
    for key,jar in pair.items():
        report[key]={"sha256":server.sha(jar),"samples":[]}
    if report["before"]["sha256"]==report["after"]["sha256"]:
        raise ValueError("Need distinct binaries")
    for i in range(rounds):
        names=list(pair)
        if i%2:
            names.reverse()
        for key in names:
            dst=output/f"{key}-{i}.json"
            args=[server.vm("1.21.1"),"-Xms256m","-Xmx768m","-XX:ActiveProcessorCount=2","-Dfile.encoding=UTF-8",
                  f"-Dlayerport.cache={cache}","-jar",str(pair[key]),"scan","--target","1.21.1","--offline",
                  "--mods",str(source),"--report",str(dst)]
            with dst.with_suffix(".log").open("wb") as stream:
                start=time.monotonic()
                subprocess.run(args,cwd=output,stdout=stream,stderr=subprocess.STDOUT,check=True,timeout=120)
                wall=round(time.monotonic()-start,3)
            plan=json.loads(dst.read_bytes())
            scan=plan.pop("discoveryMs")
            if reference is None:
                reference=plan
            if plan!=reference:
                raise AssertionError(f"Different scan results: {dst}")
            report[key]["samples"].append({"scan_ms":scan,"process_s":wall})
            print(key,i,scan,wall,flush=True)
    identity=json.dumps(reference,ensure_ascii=False,sort_keys=True,separators=(",",":")).encode()
    report.update(plan_sha256=hashlib.sha256(identity).hexdigest(),
                  archives=len(reference["archives"]),order=reference["order"])
    for key in pair:
        report[key]["median_ms"]=statistics.median(s["scan_ms"] for s in report[key]["samples"])
    (output/"comparison.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
    print("Equal",report["archives"],"archives",report["before"]["median_ms"],report["after"]["median_ms"])
    return report


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--lab",required=True,type=Path)
    cli.add_argument("--cache",type=Path,default=server.ROOT/".build/game-cache")
    cli.add_argument("--before",type=Path,required=True)
    cli.add_argument("--after",type=Path,required=True)
    cli.add_argument("--mods",type=Path,required=True)
    cli.add_argument("--rounds",type=int,default=6)
    a=cli.parse_args()
    if a.rounds<1:
        cli.error("--rounds must be positive")
    compare({"before":a.before.resolve(),"after":a.after.resolve()},a.cache.resolve(),a.mods.resolve(),
            a.lab.resolve(),a.rounds)
