"""Correlate Gearwork 39 ModelBakery warnings with a separate post-reload menu probe."""
from collections import Counter,defaultdict
import hashlib
import json
from pathlib import Path
import re

import server

EXTRA="amber aqua beige coral forest ginger indigo maroon mint navy olive rose slate tan teal verdant".split()
COLOR=re.compile(r"(?<=[/_])("+"|".join(EXTRA+["red"])+r")(?=_|$)")
STATES={"absent","missing","custom","missing_particle","baked"}
FAMILIES={
    *("refinedstorage:item/{color}_"+n for n in (
        "autocrafter autocrafter_manager autocrafting_monitor cable constructor controller crafting_grid "
        "creative_controller destructor detector disk_interface exporter external_storage grid importer "
        "network_receiver network_transmitter pattern_grid relay security_manager wireless_transmitter").split()),
    *("create:item/{color}_"+n for n in "postbox seat table_cloth toolbox valve_handle".split()),
    "create:block/toolbox/lid/{color}","create:block/{color}_valve_handle",
    "supplementaries:item/awning_{color}","supplementaries:item/bunting_{color}","suppsquared:item/sack_{color}"
}
ITEMS={k for k in FAMILIES if ":item/" in k}


def checker_digest():
    # One changed-pixel flag followed by RGB. This hidden menu uses GUI scale 2.
    dark=b"\x01\x00\x00\x00"
    purple=b"\x01\x7f\x00\x7f"
    return hashlib.sha256((dark*16+purple*16)*16+(purple*16+dark*16)*16).hexdigest()


def icon_counts(icons):
    """Recompute the two cohorts using the recorded framebuffer digests."""
    families,images=icons["families"],icons["images"]
    reference=checker_digest()
    if set(families)!=ITEMS or icons["checker_sha256"]!=reference:
        raise ValueError("Unexpected item families or checker reference")
    controls,variants=Counter(),Counter()
    used=set()
    def state(digest):
        if not re.fullmatch("[0-9a-f]{64}",digest) or digest not in images:
            raise ValueError("Invalid icon fingerprint")
        used.add(digest)
        drawn,dark,pink=images[digest]
        if (not all(type(n)==int and n>=0 for n in (drawn,dark,pink)) or
                not dark+pink<=drawn<=1024):
            raise ValueError("Inconsistent icon pixel counts")
        if digest==reference:
            if [drawn,dark,pink]!=[1024,512,512]:
                raise ValueError("Incorrect checker pixels")
            return "checker"
        if (drawn==0)!=(digest==hashlib.sha256(bytes(4096)).hexdigest()):
            raise ValueError("Incorrect blank icon")
        return "blank" if not drawn else "other"
    for item in families.values():
        controls[state(item["red"])]+=1
        extra=item["variants"]
        if isinstance(extra,str):
            variants[state(extra)]+=len(EXTRA)
        else:
            if set(extra)!=set(EXTRA):
                raise ValueError("Missing icon color")
            variants.update(state(d) for d in extra.values())
    if set(images)!=used:
        raise ValueError("Unmatched icon samples")
    return dict(controls=dict(controls),variants=dict(variants))


def icon_summary(text):
    samples={}
    images={}
    for key,width,drawn,dark,pink,digest in re.findall(
            r"\bLP_ICONCHECK (\S+) (\d+) (\d+) (\d+) (\d+) ([a-f0-9]{64})[ \t\r]*$",text,re.M):
        values=[int(drawn),int(dark),int(pink)]
        if key in samples or width!="32" or images.setdefault(digest,values)!=values:
            raise ValueError("Duplicate or inconsistent GUI sample "+key)
        samples[key]=digest
    if set(samples)!={family.format(color=c) for family in ITEMS for c in EXTRA+["red"]}:
        raise ValueError("Expected 29 item families, each with 17 GUI samples")
    families={}
    for family in sorted(ITEMS):
        variants={c:samples[family.format(color=c)] for c in EXTRA}
        if len(set(variants.values()))==1:
            variants=next(iter(variants.values()))
        families[family]=dict(red=samples[family.format(color="red")],variants=variants)
    result=dict(checker_sha256=checker_digest(),images=images,families=families)
    result.update(icon_counts(result))
    return result


def summarize(text):
    warnings=set(re.findall(r"Unable to load model: '([^']+)'",text))
    families=defaultdict(dict)
    keys=set()
    # Native NeoForge may add its own log prefix to stdout.
    for key,state in re.findall(r"\bLP_PALETTE (\S+) (\w+)[ \t\r]*$",text,re.M):
        match=COLOR.search(key)
        if not match or key in keys or state not in STATES:
            raise ValueError("Unexpected palette sample "+key)
        family=COLOR.sub("{color}",key,count=1)
        families[family][match[1]]=state
        keys.add(key)
    if set(families)!=FAMILIES or any(set(items)!=set(EXTRA+["red"]) for items in families.values()):
        raise ValueError("Each of the 31 model families needs 16 extra colors and its red control")
    totals=Counter()
    controls=Counter()
    results={}
    for family,items in sorted(families.items()):
        controls[items["red"]]+=1
        variants=Counter(items[c] for c in EXTRA)
        totals.update(variants)
        results[family]=dict(control=items["red"],variants=variants,
                             warnings=sum(family.format(color=c) in warnings for c in EXTRA))
        if len(variants)>1:
            results[family]["by_color"]={c:items[c] for c in EXTRA}
    return dict(icons=icon_summary(text),distinct_warnings=len(warnings),warnings_sampled=len(warnings & keys),
                controls=controls,variants=totals,families=results)


def review(summary):
    return any(set(summary[group])-{"baked","custom"} or set(summary["icons"][group])-{"other"}
               for group in ("controls","variants"))


def compare(data):
    """Verify the two small controls use the same binaries as the full-pack observation."""
    roles={"palette-21-native":("neo","palette-21-client"),
           "palette-21-layerport":("layerport121","palette-21-client"),
           "gearwork-39-palette":("layerport121","gearwork-39-client")}
    if not roles.keys() & data.keys():
        return
    if not roles.keys() <= data.keys():
        raise ValueError("Incomplete color model comparison")
    cases=json.loads(Path(__file__).with_name("cases.json").read_bytes())
    helpers=set()
    for name,(runtime,case) in roles.items():
        row=data[name]
        expected=cases[case]["mods"]+["_menutest"]
        if row["runtime"]!=runtime or sorted(i["key"] for i in row["inputs"])!=sorted(expected):
            raise ValueError("Mismatched color model input "+name)
        helpers.update(i["sha256"] for i in row["inputs"] if i["key"]=="_menutest")
    if len(helpers)!=1 or data["palette-21-layerport"]["loader_sha256"]!=data["gearwork-39-palette"]["loader_sha256"]:
        raise ValueError("Different model probes or LayerPort builds")


def validate(record):
    summary=record["observations"].get("palette")
    if not summary or record.get("kind")!="client-demo-menu" or record.get("exit")!=0 or record.get("errors"):
        raise ValueError("Incomplete color model observation")
    log=record["logs"]["verify.log"]
    if (log["markers"].get("LP_ICONCHECK")!=len(ITEMS)*17 or
            log["markers"].get("LP_PALETTE")!=len(FAMILIES)*17):
        raise ValueError("Incomplete model or GUI log")
    if (summary["loader_sha256"]!=record.get("loader_sha256") or summary["log_sha256"]!=log["sha256"] or
            summary["trial_sha256"]!=record["source_trial_sha256"]):
        raise ValueError("Unmatched color model sources")
    if record["target"]!="1.21.1" or record["runtime"] not in ("layerport121","neo") or (
            record["runtime"]=="neo" and "loader_sha256" in record):
        raise ValueError("Unexpected palette runtime")
    if "icons" not in summary or any(summary["icons"].get(k)!=v for k,v in icon_counts(summary["icons"]).items()):
        raise ValueError("Missing or inconsistent item icon counts")
    expected="inspect" if review(summary) else "verified-menus"
    if record["status"]!=expected or record.get("raw_status",expected)!="verified-menus":
        raise ValueError("Color model issues require review")
    families=summary["families"]
    if set(families)!=FAMILIES:
        raise ValueError("Missing model family")
    controls,variants=Counter(),Counter()
    warned=Counter()
    for key,item in families.items():
        counts=item["variants"]
        if (key.count("{color}")!=1 or item["control"] not in STATES or not set(counts)<=STATES or
                any(type(n)!=int or n<=0 for n in counts.values()) or sum(counts.values())!=len(EXTRA) or
                type(item["warnings"])!=int or not 0<=item["warnings"]<=len(EXTRA)):
            raise ValueError("Invalid color family "+key)
        if len(counts)>1:
            colors=item.get("by_color",{})
            if set(colors)!=set(EXTRA) or Counter(colors.values())!=counts:
                raise ValueError("Missing per-color details "+key)
        elif "by_color" in item:
            raise ValueError("Unexpected per-color details "+key)
        controls[item["control"]]+=1
        variants.update(counts)
        warned[key.split(":")[0]]+=item["warnings"]
    if dict(controls)!=summary["controls"] or dict(variants)!=summary["variants"]:
        raise ValueError("Incorrect model totals")
    warnings=log.get("model_load_warnings",{})
    if (any(n>warnings.get(k,0) for k,n in warned.items()) or
            not sum(warned.values())<=summary["warnings_sampled"]<=summary["distinct_warnings"]<=sum(warnings.values())):
        raise ValueError("Incorrect model warning count")


def report(lab: Path):
    trial=json.loads((lab/"trial.json").read_bytes())
    if trial["status"]!="verified-menus" or trial["exit"]!=0 or trial["errors"]:
        raise ValueError("Expected a clean menu test for the observation")
    log=lab/"verify.log"
    result=summarize(log.read_text(encoding="utf-8",errors="replace"))
    result.update(loader_sha256=trial.get("loader_sha256"),log_sha256=server.sha(log),
                  trial_sha256=server.sha(lab/"trial.json"))
    (lab/"palette.json").write_text(json.dumps(result,indent=2,sort_keys=True)+"\n",encoding="ascii")
    print("Final model samples (diagnostic only)",result["variants"],"red controls",result["controls"],
          "distinct warnings sampled",result["warnings_sampled"],"/",result["distinct_warnings"])
    print("GUI icons",result["icons"]["variants"],"red controls",result["icons"]["controls"])
