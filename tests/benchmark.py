"""Run local, fresh-world + reload comparisons against already installed official server runtimes."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import statistics
import time

import server
from status import status


def process_metrics(process):
    if os.name == "nt":
        import ctypes as c
        from ctypes.wintypes import DWORD, HANDLE, FILETIME
        class Memory(c.Structure):
            _fields_ = [("size", DWORD), ("faults", DWORD), ("peak", c.c_size_t),
                        ("rss", c.c_size_t), ("others", c.c_size_t * 6)]
        memory = Memory()
        memory.size = c.sizeof(memory)
        handle = HANDLE(int(process._handle))
        cpu = [FILETIME() for _ in range(4)]
        if not c.windll.psapi.GetProcessMemoryInfo(handle, c.byref(memory), memory.size):
            raise c.WinError()
        if not c.windll.kernel32.GetProcessTimes(handle, *(c.byref(x) for x in cpu)):
            raise c.WinError()
        total = sum((x.dwHighDateTime << 32) + x.dwLowDateTime for x in cpu[2:]) / 1e7
        return dict(rss_mib=round(memory.rss/1048576, 1), peak_rss_mib=round(memory.peak/1048576, 1),
                    cpu_s=round(total, 3))
    proc = Path("/proc") / str(process.pid)
    if proc.is_dir():
        info = (proc / "status").read_text()
        fields = (proc / "stat").read_text().split(") ", 1)[1].split()
        def rss(key):
            return round(int(re.search(key + r":\s*(\d+)", info)[1])/1024, 1)
        return dict(rss_mib=rss("VmRSS"), peak_rss_mib=rss("VmHWM"),
                    cpu_s=round((int(fields[11])+int(fields[12])) / os.sysconf("SC_CLK_TCK"), 3))
    return {}


def link_or_copy(a, b):
    try:
        os.link(a, b)
    except OSError:
        shutil.copyfile(a, b)


def prepare(base, v, native, key, jar, cache, mods, accept, natural=False):
    port = server.make_world(base, v, mods, accept, natural)
    raw = server.launch(v, jar, cache)
    args = raw[:raw.index("-jar")-1]
    if key == "layerport":
        return port, raw
    if key == "layerport121" and v == "1.21.1":
        raw[raw.index("--"):raw.index("--")] = ["--neo-api","auto"]
        return port, raw
    if key == "vanilla":
        if mods:
            raise ValueError("A vanilla control must have no mods")
        return port, args + ["-jar", str(cache / "game" / v / "server.jar"), "nogui"]
    if key == "fabric612":
        from fabric_server import native_args, LOCK
        if v != LOCK["game"]:
            raise ValueError("Wrong target for fabric612")
        return port, args + native_args(native, cache) + ["nogui"]
    if key.startswith("fabric"):
        # The classpath and main class come from Fabric's official server JSON.
        return port, args + json.loads((native/"args.json").read_bytes()) + ["nogui"]
    file_name = "win_args.txt" if os.name == "nt" else "unix_args.txt"
    arg, = (native/"libraries").rglob(file_name)
    shutil.copytree(native/"libraries", base/"libraries", copy_function=link_or_copy)
    return port, args + ["@" + arg.relative_to(native).as_posix(), "nogui"]


def run_instance(base, v, port, args, index, *, carpet=False):
    with server.Server(base, args, f"boot-{index}", 360) as s:
        record = {"ready_s": s.ready, "at_ready": process_metrics(s.process)}
        server.write_marker(s, v, index)
        ping = status(port)
        if v not in ping["version"]["name"] or ping["players"] != 0:
            raise AssertionError(f"Unexpected status {ping}")
        record["status"] = ping
        def gametime():
            line = s.command("time query gametime", r"(time is|time:)\s*\d+")
            return int(re.search(r"(?:time is|time:)\s*(\d+)", line, re.I)[1])
        a = gametime()
        start = time.perf_counter()
        time.sleep(5)
        b = gametime()
        record["observed_tps"] = round((b-a)/(time.perf_counter()-start), 3)
        if v in ("1.21.1", "26.1.2", "26.4"):
            start = time.perf_counter()
            sprint = s.command("tick sprint 1000", r"Sprint completed|sprinting is over|Stopped sprinting", 100)
            record["sprint_1000_s"] = round(time.perf_counter()-start, 4)
            match = re.search(r"([\d.]+)\s*(?:milliseconds|ms)", sprint)
            if match:
                record["sprint_ms_per_tick"] = float(match[1])
        record["after_ticks"] = process_metrics(s.process)
        if carpet:
            # Exercise the same injections on both hosts after the timed section.
            import fabric_rules
            fabric_rules.exercise(s, v, index)
            record["scarpet"] = json.loads((base/f"scarpet-{index}.json").read_bytes())
    record["total_s"] = round(time.monotonic()-s.start, 3)
    record["exit"] = s.process.returncode
    record["errors"] = [s for s in s.lines if re.search(r"/(?:ERROR|FATAL)\]|^Exception in thread",s)]
    record["world_sha256"] = server.sha(base/"world/level.dat")
    return record


def compare(lab, cache, jar, runtimes, boots, accept, *, carpet=False):
    contexts, reports = {}, {}
    for case, (v, key, native, mods) in runtimes.items():
        path = lab / case
        try:
            contexts[case] = prepare(path, v, native, key, jar, cache, mods, accept)
            reports[case] = dict(target=v, runtime=key, mods={p.name:server.sha(p) for p in mods}, runs=[])
            if key in ("layerport","layerport121"):
                reports[case]["loader_sha256"] = server.sha(jar)
            if key == "fabric612":
                reports[case]["profile_sha256"] = server.sha(Path(__file__).with_name("fabric-2612.lock.json"))
        except Exception as e:
            reports[case] = {"target":v, "runtime":key, "failure":str(e)}
    for index in range(boots):
        order = list(contexts)
        if index % 2:
            order.reverse()
        for case in order:
            report = reports[case]
            if report.get("failure"):
                continue
            path = lab / case
            try:
                run = run_instance(path, report["target"], *contexts[case], index, carpet=carpet)
                report["runs"].append(run)
                print(case, index, run["ready_s"], run["at_ready"], run["observed_tps"], len(run["errors"]), flush=True)
            except Exception as e:
                report["failure"] = str(e)
                print(case, index, "FAIL", str(e)[:250], flush=True)
            (lab/"results.json").write_text(json.dumps(reports, indent=2), encoding="utf-8")
    (lab/"results.json").write_text(json.dumps(reports, indent=2), encoding="utf-8")
    return reports


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--accept-eula", action="store_true", required=True)
    p.add_argument("--lab", required=True, type=Path)
    p.add_argument("--cache", required=True, type=Path)
    p.add_argument("--loader", required=True, type=Path)
    p.add_argument("--boots", type=int, default=3)
    p.add_argument("--native", type=Path, required=True, help="Local install root with one subfolder per runtime key")
    p.add_argument("--mod", type=Path, action="append", default=[])
    p.add_argument("--carpet", action="store_true",
                   help="After timing, check Scarpet, fillUpdates and chainStone every boot")
    p.add_argument("version", choices=("1.20.1","1.21.1","26.1.2","26.4"))
    p.add_argument("keys", nargs="+")
    a = p.parse_args()
    if a.boots < 1:
        p.error("--boots must be positive")
    a.lab.mkdir(parents=True, exist_ok=False)
    profiles = {key: (a.version, key, (a.native / key).resolve(), a.mod) for key in a.keys}
    result = compare(a.lab.resolve(), a.cache.resolve(), a.loader.resolve(), profiles, a.boots,
                     a.accept_eula, carpet=a.carpet)
    raise SystemExit(1 if any(x.get("failure") or any(y["errors"] for y in x["runs"]) for x in result.values()) else 0)
