"""Derive paired server timings from benchmark.compare. Reject unpaired or incomplete trials."""
import argparse
import collections
import json
from pathlib import Path
import re
import statistics

from server import ROOT, sha


def augment(data, source):
    for case, value in data.items():
        for boot,run in enumerate(value["runs"]):
            logfile = source/case/f"boot-{boot}.log"
            text=logfile.read_text(encoding="utf-8")
            run["log_sha256"]=sha(logfile)
            if value["runtime"].startswith("layerport"):
                scan=re.search(r"metadata-resolved .+? scan=(\d+) ms ",text)
                stats=re.search(r"exit after \d+ ms, inspected=(\d+) modified=(\d+) transform=([.\d]+) ms",text)
                if not scan or not stats:
                    raise ValueError(f"{case} missing metrics")
                run.update(scan_ms=int(scan[1]),inspected=int(stats[1]),modified=int(stats[2]),transform_ms=float(stats[3]))
    return data


def format_report(data):
    releases=json.loads((ROOT/"tests/mods.lock.json").read_bytes())
    indexed={m["sha256"]:m for m in releases.values()}
    group=collections.defaultdict(list)
    for case,record in data.items():
        if record.get("failure") or len(record["runs"])!=3:
            raise ValueError("Incomplete benchmark "+case)
        for f,d in record["mods"].items():
            if indexed[d]["filename"] != f:
                raise ValueError(f)
        for run in record["runs"]:
            if run["exit"] or run["errors"] or run["status"]["players"] or not re.fullmatch("[a-f0-9]{64}",run["log_sha256"]):
                raise ValueError("Invalid sample "+case)
        group[record["target"],tuple(sorted(record["mods"].items()))].append(record)
    lines = ["| MC 与模组 | 运行环境 | 首次 / 秒 | 两次重启 / 秒 | 三次中位 / 秒 | CPU / 秒 | 就绪工作集 / MiB | 观察 TPS | 千刻冲刺 / 秒 |",
             "|---|---|---:|---|---:|---:|---:|---:|---:|"]
    perf = ["| MC 与模组 | 扫描 / ms | 进入检查的类 | 修改的类 | 转换累计 / ms |",
            "|---|---:|---:|---:|---:|"]
    for (v,mods), records in group.items():
        if len(records)!=2 or sum(1 for r in records if r["runtime"].startswith("layerport"))!=1:
            raise ValueError("Expected matched pair "+v)
        names=[indexed[d]["name"] for f,d in mods]
        label=f"{v} "+ ("五模组" if len(names)==5 else ", ".join(names))
        for record in sorted(records,key=lambda r: not r["runtime"].startswith("layerport")):
            runs=record["runs"]
            def med(f):
                return statistics.median(f(r) for r in runs)
            initial,r1,r2=[r["ready_s"] for r in runs]
            cpu=med(lambda r:r["at_ready"]["cpu_s"])
            rss=med(lambda r:r["at_ready"]["rss_mib"])
            tps=med(lambda r:r["observed_tps"])
            ready=med(lambda r:r["ready_s"])
            sprint=f'{med(lambda r:r["sprint_1000_s"]):.4f}' if "sprint_1000_s" in runs[0] else "无"
            engine=record["runtime"]
            lines.append(f"| {label} | {engine} | {initial:.3f} | {r1:.3f}、{r2:.3f} | {ready:.3f} | {cpu:.3f} | {rss:.1f} | {tps:.3f} | {sprint} |")
            if engine.startswith("layerport"):
                metrics = [str(med(lambda r:r[key])) for key in ("scan_ms","inspected","modified","transform_ms")]
                perf.append("| "+label+" | "+" | ".join(metrics)+" |")
    return "\n".join(lines)+"\n\n### LayerPort 内部计数\n\n"+"\n".join(perf)+"\n"


def check_carpet(data):
    """Bind the release comparison to both real hosts and the post-timing checks."""
    releases=json.loads((ROOT/"tests/mods.lock.json").read_bytes())
    outputs=json.loads((ROOT/"docs/installation-2612.json").read_bytes())
    if set(data)!={"layerport","fabric612"}:
        raise ValueError("Expected a LayerPort / Fabric pair")
    if data["layerport"]["loader_sha256"]!=outputs["instance"]["loader_sha256"]:
        raise ValueError("Different loader from the installed release")
    if data["fabric612"]["profile_sha256"]!=sha(ROOT/"tests/fabric-2612.lock.json"):
        raise ValueError("Different Fabric control")
    expected={releases[k]["filename"]:releases[k]["sha256"] for k in ("api612","carpet612")}
    behavior={"arithmetic":358023,"notified":True,"suppressed":True,"piston_x":[5,6,5,6,5,5]}
    unique=set()
    for key,record in data.items():
        if record["runtime"]!=key or record["target"]!="26.1.2" or record["mods"]!=expected:
            raise ValueError("Wrong benchmark inputs for "+key)
        for run in record["runs"]:
            if run["scarpet"]!=behavior or run["sprint_1000_s"]<=0 or run["observed_tps"]<=0:
                raise ValueError("Invalid Carpet measurement "+key)
            if not re.fullmatch("[0-9a-f]{64}",run["world_sha256"]) or "26.1.2" not in run["status"]["version"]["name"]:
                raise ValueError("Missing world or wrong server "+key)
            unique.add(run["log_sha256"])
    if len(unique)!=6:
        raise ValueError("Expected six distinct server logs")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source",type=Path,help="Directory containing results.json and benchmark logs")
    parser.add_argument("--write",type=Path,help="Write the augmented dataset without absolute paths")
    parser.add_argument("--check",action="store_true",help="Require these tables to appear in docs/Performance.md")
    args=parser.parse_args()
    if args.source:
        data=augment(json.loads((args.source/"results.json").read_bytes()),args.source)
    else:
        data=json.loads((ROOT/"docs/benchmark.json").read_bytes())
    tables=format_report(data)
    if args.write:
        args.write.write_text(json.dumps(data,indent=2,ensure_ascii=False)+"\n",encoding="utf-8",newline="\n")
    if args.check:
        report=(ROOT/"docs/Performance.md").read_text(encoding="utf-8")
        if tables not in report:
            raise ValueError("Benchmark summary must be regenerated")
        print("Verified",len(data),"benchmark cases")
        if not args.source:
            paired=json.loads((ROOT/"docs/benchmark-2612.json").read_bytes())
            check_carpet(paired)
            if format_report(paired) not in report:
                raise ValueError("Regenerate the 26.1.2 benchmark summary")
            print("Verified 26.1.2 against the native Fabric control")
            from chunk_batches import means,summary
            data=json.loads((ROOT/"docs/chunk-batches-2612.json").read_bytes())
            reference=json.loads((ROOT/"docs/observations/setup-expedition-2612-server-alpha5.json").read_bytes())
            if summary(data,reference) not in report or means(data) not in report:
                raise ValueError("Regenerate the chunk loading table")
            print("Verified all four chunk runs and the installed tavern")
    else:
        print(tables)


if __name__=="__main__":
    main()
