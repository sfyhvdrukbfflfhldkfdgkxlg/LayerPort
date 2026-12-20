"""Obtain verified releases or run a named scenario in a fresh directory. Uses only Python's standard library."""
import argparse
import inferno
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import shutil
import time
import urllib.parse
import urllib.request

import automation
import behavior
import client
import chunky
import combined
import connected
import power_loader
import railway
import rail_motion
import crafts
import crafter_grid
import loader_grid
import electrical
import burner
import drive
import feedback
import digital
import editor
import fabric_rules
import gearwork
import towns
import endurance
import extensions
import extrusion
import industry
import kinetics
import mending
import orbs
import server
import status
import terrain
import terrain_versions
import transmission
import wires

HERE = Path(__file__).parent.resolve()
MODS = json.loads((HERE/"mods.lock.json").read_bytes())
CASES = json.loads((HERE/"cases.json").read_bytes())
import tavern
PROBES = {"save": server.write_marker, "status":status.probe, "mixed":combined.probe, "editor":editor.probe,
          "vault-keys":tavern.probe,
          "landscape":terrain_versions.probe, "voyager":terrain_versions.voyager, "landmarks":terrain_versions.legacy,
          "village":terrain_versions.village, "end":terrain_versions.end, "skylands":terrain_versions.skylands,
          "tavern":terrain_versions.tavern,
          "town":terrain_versions.town,
          "town-loot":towns.probe, "town-custom":towns.changed,
          "dungeons":terrain_versions.dungeons, "hives":gearwork.dungeons, "excavation":gearwork.excavation, "inferno":inferno.probe,
          "chunky":chunky.probe, "voyager-combined":combined.voyager,"cross-expedition":combined.cross,
          "carpet":fabric_rules.probe,"carpet-create":fabric_rules.coupled,
          "full-pack":gearwork.probe,
          "soak":endurance.probe, "continuous":endurance.continuous, "pack-hour":endurance.pack,
          "pack-transfer":endurance.transfer,
          "extensions":extensions.probe, "expanded":extensions.expanded,
          "extrusion":extrusion.probe, "extrusion-packets":extrusion.packets,
          "crafts":crafts.probe, "crafter-grid":crafter_grid.probe, "electrical":electrical.probe, "burner":burner.probe, "drive":drive.probe,
          "feedback":feedback.probe,
          "connected":connected.probe,
          "power-loader":power_loader.probe, "loader-grid":loader_grid.probe, "railway":railway.probe, "rail-motion":rail_motion.probe,
          "transmission-chunks":transmission.chunks,
          "digital":digital.probe, "digital-expanded":digital.expanded, "gearwork":transmission.gearwork,
          "create":kinetics.probe,"industry":industry.probe, "industry-mixed":industry.mixed,
          "xp":orbs.probe,"behavior":behavior.probe, "terrain":terrain.probe, "wire":wires.probe,
          "wire-order":wires.order, "wire-volatile":wires.forge17,
          "automation":automation.probe,"mending":mending.probe,"transmission":transmission.probe}


def verify(data, meta):
    return (len(data) == meta["size"] and hashlib.sha512(data).hexdigest() == meta["sha512"]
            and hashlib.sha256(data).hexdigest() == meta["sha256"])


def download(key, dest, offline):
    meta = MODS[key]
    name = meta["filename"]
    url = urllib.parse.urlsplit(meta["url"])
    if (url.scheme, url.netloc) != ("https","cdn.modrinth.com") or not name.endswith(".jar") or \
            any(c in name for c in "/\\:") or not url.path.startswith(tuple(
                start+"data/"+meta["project_id"]+"/versions/" for start in ("/","//"))):
        raise ValueError(f"Bad locked file {name}")
    path = dest/name
    if path.exists() or path.is_symlink():
        if path.is_symlink() or path.stat().st_size != meta["size"] or not verify(path.read_bytes(),meta):
            raise FileExistsError(f"Refusing to overwrite {path}")
        return path
    if offline:
        raise FileNotFoundError(f"Missing --offline file {path}")
    for attempt in range(3):
        try:
            request = urllib.request.Request(meta["url"],headers={"User-Agent":"LayerPort/0.1 (local compatibility tests)"})
            with urllib.request.urlopen(request,timeout=90) as stream:
                data = stream.read(meta["size"]+1)
            break
        except OSError:
            if attempt == 2:
                raise
            time.sleep(2**attempt)
    if not verify(data,meta):
        raise ValueError(f"Digest or size mismatch for {name}")
    with path.open("xb") as f:
        f.write(data)
    print("verified",name,flush=True)
    return path


def ensure(case):
    if case["target"] not in server.GAMES or (case.get("neo") and case["target"] != "1.21.1"):
        raise ValueError(case)
    if case["probe"] not in PROBES and case["probe"] not in ("client","client-registry"):
        raise KeyError(case["probe"])
    ids = case.get("mods",[])
    if len({MODS[key]["filename"].lower() for key in ids}) != len(ids):
        raise ValueError("Repeated filename in "+str(ids))


def paired_results(path,control,boots):
    """Compare stable machine semantics. Live balances vary by tick and are asserted within each trial."""
    fields={"kinetics":("rotation","capacity","stress","coast_rpm","reconnected"),
            "extensions":("depot","basin","alternator_rpm","shaft_rpm","capacity","coast_rpm","restarted_rpm"),
            "industry":("pump_rpm","water_mb","ae_power"),
            "digital":("events","exported","stored"),
            "connected":("rotation","lanes"),
            "power":("states","copper"),
            "railway":("station","train","bytes","restart"),
            "motion":("steps","restart","freight"),
            "inferno":("artifacts","helper_count","constant"),
            "transmission":("drive","span","disconnected","restored","items","water_mb","other_channel_items")}
    pairs={}
    for i in range(boots):
        terrain=f"locations-{i}.json"
        if any((p/terrain).is_file() for p in (path,control)):
            a,b=(json.loads((p/terrain).read_bytes()) for p in (path,control))
            terrain_versions.compare(a,b)
            pairs[terrain]=a
        for key,selected in fields.items():
            filename=f"{key}-{i}.json"
            files=[where/filename for where in (path,control)]
            if not any(f.is_file() for f in files):
                continue
            a,b=(json.loads(f.read_bytes()) for f in files)
            for name in selected:
                if a[name]!=b[name]:
                    raise AssertionError(f"{filename} {name} differs: {a[name]} vs {b[name]}")
            pairs[filename]={name:a[name] for name in selected}
            if key=="connected":
                for field in ("items","catalysts"):
                    if a["disk"].get(field)!=b["disk"].get(field):
                        raise AssertionError(f"{filename} saved {field} differ")
                    if field in a["disk"]:
                        pairs[filename][field]=a["disk"][field]
                if a["battery"]["rpm"]!=b["battery"]["rpm"]:
                    raise AssertionError(f"{filename} discharge speed differs")
                pairs[filename]["battery_rpm"]=a["battery"]["rpm"]
    if not pairs:
        raise AssertionError("No machine observations to compare")
    return pairs


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("action", choices=("list","fetch","run"))
    cli.add_argument("case",nargs="*")
    cli.add_argument("--mods",type=Path,default=server.ROOT/".build/originals")
    cli.add_argument("--cache",type=Path,default=server.ROOT/".build/game-cache")
    cli.add_argument("--loader",type=Path,default=server.LOADER)
    cli.add_argument("--lab",type=Path,help="Fresh path for this run")
    cli.add_argument("--accept-eula",action="store_true")
    cli.add_argument("--offline",action="store_true",help="Require cached mods, game and library inputs")
    cli.add_argument("--boots",type=int,default=2)
    cli.add_argument("--native",type=Path,help="Repeat compatible probes on the matching original NeoForge server")
    cli.add_argument("--rail-peer",type=Path,help="Read the railway.nbt file made by a completed railway fixture")
    cli.add_argument("--forge-control",type=Path,help="Run matched Forge 47.4.29 reference cases on that installation")
    a=cli.parse_args()
    for case in CASES.values():
        ensure(case)
    if a.action=="list":
        for name,c in CASES.items():
            print(f"{name:25} {c['target']:7} {c['probe']:15} {len(c.get('mods',[]))} jars", "+ API121" if c.get("neo") else "")
        return 0
    if not a.case or any(x not in CASES for x in a.case) or len(set(a.case))!=len(a.case):
        cli.error("Use unique case names from 'list'")
    if a.action == "run":
        if a.boots < 1 or a.lab is None or a.lab.exists():
            cli.error("Supply positive --boots and a new --lab directory")
        if not a.loader.is_file():
            cli.error("Supply a built --loader")
        for key in a.case:
            case=CASES[key]
            if a.rail_peer and (case["probe"]!="railway" or not a.rail_peer.is_file()):
                cli.error("--rail-peer needs a railway test and an existing fixture file")
            if a.forge_control:
                official=a.forge_control/"libraries/net/minecraftforge/forge/1.20.1-47.4.29"
                if a.native or case["target"]!="1.20.1" or case["probe"] not in {"wire-volatile","extrusion","crafts","crafter-grid","electrical","burner","drive","feedback","connected","power-loader","loader-grid","transmission","transmission-chunks"} or \
                   not (official/"forge-1.20.1-47.4.29-universal.jar").is_file() or \
                   any("forge" not in MODS[n]["loaders"] or "1.20.1" not in MODS[n]["game_versions"] for n in case["mods"]):
                    cli.error("Use a Forge 47.4.29 server with the pinned 1.20.1 control cases")
            if case["probe"] in {"vault-keys","wire-volatile","extrusion","extrusion-packets","crafts","crafter-grid","electrical","burner","drive","feedback","connected","power-loader","loader-grid","railway","rail-motion","wire-order","transmission","transmission-chunks"} and a.boots!=2:
                cli.error("Use two boots to check persistence for "+key)
            if a.native:
                target=case["target"]
                profile=a.native/"libraries/net/neoforged/neoforge"
                if target=="26.4":
                    permitted=case["probe"] in ("tavern","voyager","town","town-loot","town-custom")
                    artifact=profile/"26.4.0.33-beta/neoforge-26.4.0.33-beta-universal.jar"
                else:
                    permitted=target=="1.21.1" and case.get("neo") and case["probe"] in {
                            "create","digital","extensions","industry","soak","transmission","gearwork","inferno","town","connected","power-loader","railway","rail-motion"}
                    artifact=profile/"21.1.268/neoforge-21.1.268-server.jar"
                if not permitted or any(target not in MODS[k]["game_versions"] or "neoforge" not in MODS[k]["loaders"]
                                         for k in case.get("mods",[])):
                    cli.error(f"No native {target} comparison for {key}")
                if not artifact.is_file(): cli.error(f"Missing native profile for {target}, expected {artifact.name}")
            if CASES[key]["probe"] in ("digital","digital-expanded","gearwork","full-pack","pack-hour","pack-transfer","hives","excavation","voyager-combined","cross-expedition","village","skylands","end","tavern","landmarks","dungeons","inferno","town","town-loot","town-custom") and a.boots!=2:
                cli.error(f"{key} needs exactly two boots to verify its saved world")
            if key=="carpet-moonlight" and a.boots!=2:
                cli.error("Use two boots to verify the moved barrel inventories")
            if case["probe"]=="mending" and a.boots!=2:
                cli.error("Mending pickup must run on the second boot")
            if case["probe"]=="transmission" and a.boots!=2:
                cli.error("Transmission stores material on the first boot and drains it after restart")
            if CASES[key]["probe"] not in ("client","client-registry") and not a.accept_eula:
                cli.error("Dedicated servers require explicit --accept-eula after reading https://www.minecraft.net/eula")
    keys = sorted({k for name in a.case for k in CASES[name].get("mods",[])})
    a.mods.mkdir(parents=True,exist_ok=True)
    with ThreadPoolExecutor(3) as pool:
        files = dict(zip(keys,pool.map(lambda k:download(k,a.mods.resolve(),a.offline),keys)))
    if a.action=="fetch":
        print(f"Verified {len(files)} originals in {a.mods}")
        return 0
    a.lab.mkdir(parents=True,exist_ok=False)
    cache, artifact = a.cache.resolve(),a.lab.resolve()/"runner.jar"
    shutil.copyfile(a.loader.resolve(),artifact)
    if server.sha(artifact)!=server.sha(a.loader):
        raise ValueError("Loader changed while preparing the run")
    reports={}
    for name in a.case:
        case=CASES[name]
        inputs=[files[key] for key in case.get("mods",[])]
        path=(a.lab/name).resolve()
        target,probe=case["target"],case["probe"]
        if probe=="mending":
            inputs.append(mending.helper(path.with_name(name+"-fixture"),cache,artifact,target))
        if probe in ("railway","rail-motion"):
            inputs.append(railway.helper(cache,path.with_name(name+"-fixture"),inputs,a.rail_peer))
        if probe=="extrusion-packets":
            import create_suite
            profile=cache/"native/neo"
            if not (profile/"libraries").is_dir():
                profile=cache/"profiles/neo-21.1.268"
            inputs.append(create_suite.helper(profile,path.with_name(name+"-fixture"),
                                              "recipecheck","layerport-extrusion-test-1.0.0.jar"))
        if probe in ("client","client-registry"):
            reports[name]=client.verify(target,cache,artifact,path,inputs,neo_api=case.get("neo",False),
                                       content=probe=="client-registry",offline=a.offline)
        elif a.forge_control:
            key=name+"-native"
            reports[key]=server.trial(path.with_name(key),target,artifact,cache,inputs,a.accept_eula,a.boots,
                                     1200,PROBES[probe],native=a.forge_control.resolve())
        else:
            reports[name]=server.trial(path,target,artifact,cache,inputs,a.accept_eula,a.boots,
                1200,PROBES[probe],natural=probe in {"terrain","landscape","voyager","landmarks","dungeons","hives","excavation","full-pack","voyager-combined","cross-expedition","pack-hour","pack-transfer","village","end","skylands","tavern","inferno","town","town-loot","town-custom"},
                neo_api=case.get("neo",False),offline=a.offline)
            if a.native:
                key=name+"-native"
                control=path.with_name(key)
                reports[key]=server.trial(control,target,artifact,cache,inputs,a.accept_eula,a.boots,
                    1200,PROBES[probe],natural=reports[name]["natural"],native=a.native.resolve())
                if reports[name]["status"]==reports[key]["status"]=="passed":
                    compared=paired_results(path,control,a.boots)
                    (a.lab/(name+"-comparison.json")).write_text(json.dumps(compared,indent=2),encoding="utf-8")
                    print(name,"matched native observations",len(compared),flush=True)
        (a.lab/"results.json").write_text(json.dumps(reports,indent=2),encoding="utf-8")
    return int(any(r["status"] not in ("passed","verified-types","verified-registries") for r in reports.values()))


if __name__=="__main__":
    raise SystemExit(main())
