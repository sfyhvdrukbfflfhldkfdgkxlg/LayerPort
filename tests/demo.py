"""Independent, read-only checks on isolated local demo save files and client observations."""
import re
import json
import zipfile

import region
import server


def read_world(lab):
    world=lab/"saves/Demo_World"
    if {p.parent.name for p in (lab/"saves").glob("*/level.dat")}!={"Demo_World"}:
        raise AssertionError("Expected exactly one demo level")
    data=region.template((world/"level.dat").read_bytes())["Data"]
    player=data["Player"]
    if (data["DataVersion"]!=3955 or data["LevelName"]!="Demo World" or data["GameType"]!=0 or
            data["allowCommands"] or data["Time"]<=0 or player["Dimension"]!="minecraft:overworld"):
        raise AssertionError("Expected a 1.21.1 survival demo without commands")
    return {"level_sha256":server.sha(world/"level.dat"),"data_version":data["DataVersion"],
            "time":data["Time"],"survival":data["GameType"]==0,"commands":bool(data["allowCommands"]),
            "dimension":player["Dimension"]}


def rendering(lab):
    data=(lab/"verify.log").read_text(encoding="utf-8",errors="replace")
    found=re.findall(r"OpenGL debug message: .*type=ERROR.*",data)
    migrations=re.findall(r"legacy optional air stack -> empty compound, total=(\d+)",data)
    traces=[]
    for event in data.splitlines():
        name=re.search(r"LP_GL_CALL ([a-zA-Z0-9_$.]+:\d+)",event)
        if name and name[1] not in traces and len(traces)<28:
            traces.append(name[1])
    return dict(hidden="LP_MENU_WINDOW hidden" in data,integrated="Stopping server" in data and
                "All dimensions are saved" in data, migrated_legacy_air=int(migrations[-1]) if migrations else 0,
                air_inputs=data.count("LP_ITEM_TRACE air"),invalid_stack_errors=data.count("Tried to load invalid item"),
                gl_errors=len(found),glsl_versions=re.findall(r"incorrect GLSL version:\s*(\d+)",data),
                gl_api_errors=sum("source=API" in line for line in found),
                gl_callers=traces,
                **read_world(lab))


def verify_ponder(events):
    if not {"CLICK menu.playdemo","CLICK demo.help.later",
            "SCREEN net.createmod.ponder.foundation.ui.PonderUI",
            "SCENE id=create:mechanical_press location=create:mechanical_press total=471 keys=3"}.issubset(events):
        raise AssertionError("Did not enter the expected demo tutorial")
    if not any(re.fullmatch(r"DEMO local ticks=\d+",s) for s in events):
        raise AssertionError("No demo level confirmation")
    frames=[re.fullmatch(r"FRAME (\w+) tick=(\d+) (\d+)x(\d+) colors=(\d+) delta=(\d+) sha256=([0-9a-f]{64})",s)
            for s in events if s.startswith("FRAME ")]
    if not all(frames) or [m[1] for m in frames]!=["world","ingot","stroke","sheet","belts"] or \
            len({m[7] for m in frames})!=5:
        raise AssertionError("Incomplete frames")
    if any(int(m[3])*int(m[4])<640*360 or int(m[5])<64 or (i>0 and int(m[6])<50)
           for i,m in enumerate(frames)):
        raise AssertionError("Empty frame or unchanged central region")
    def in_order(ts):
        return all(a<b for a,b in zip(ts,ts[1:]))
    if not in_order([int(m[2]) for m in frames]) or frames[-1][2]!="471":
        raise AssertionError("Unexpected frame order")
    edges=[re.fullmatch(r"(UP|DOWN) tick=(\d+) offset=([0-9.]+)",s) for s in events if s.startswith(("DOWN ","UP "))]
    if not all(edges) or [m[1] for m in edges]!=["DOWN","UP"]*3 or not in_order([int(m[2]) for m in edges]):
        raise AssertionError("Incomplete press cycles")
    if any((m[1]=="DOWN" and float(m[3])<0.7) or (m[1]=="UP" and float(m[3])>0.05) for m in edges):
        raise AssertionError("Incorrect stroke length")
    end,=[s for s in events if s.startswith("RESULT ")]
    result=re.fullmatch(r"RESULT rendered ticks=471 frames=(\d+) cycles=3 maxStroke=([0-9.]+)",end)
    if not result or int(result[1])<40 or float(result[2])<0.7:
        raise AssertionError("Unexpected tutorial result "+end)
    return [int(m[2]) for m in edges]


def live(lab,events):
    coord,=[s for s in events if s.startswith("PLACED ")]
    match=re.fullmatch(r"PLACED x=(-?\d+) y=(-?\d+) z=(-?\d+)",coord)
    if not match:
        raise ValueError("Malformed machine position")
    x,y,z=map(int,match.groups())
    world=lab/"saves/Demo_World"

    def at(x,y,z):
        chunk=region.chunk(world,x//16,z//16)
        obj,=[a for a in chunk["block_entities"] if (a["x"],a["y"],a["z"])==(x,y,z)]
        return obj

    press=at(x,y+2,z)
    depot=at(x,y,z)
    gear=at(x+1,y+2,z+1)
    if (press["id"]!="create:mechanical_press" or press["Speed"]!=128 or gear["Speed"]!=-128 or
            depot["id"]!="create:depot" or depot["HeldItem"]["Item"]!={"id":"create:iron_sheet","count":1}):
        raise AssertionError("Wrong saved machine output")
    saved={"depot":[x,y,z],"sheet":depot["HeldItem"]["Item"],"press_rpm":press["Speed"],
           "gear_rpm":gear["Speed"],"region_sha256":server.sha(world/f"region/r.{x//512}.{z//512}.mca")}
    if any(line.startswith("EXTRUDER ") for line in events):
        extra=at(x+3,y+1,z)
        out,=extra["OutputInventory"]["Items"]
        if extra["id"]!="create_mechanical_extruder:mechanical_extruder" or extra["Speed"]!=128 or \
                out["id"]!="minecraft:basalt" or not 1<=out["count"]<=64:
            raise AssertionError("Invalid persistent basalt production")
        saved["extruder"]={"rpm":extra["Speed"],"product":out["id"],"count":out["count"]}
    if any(line.startswith("TX_") for line in events):
        tx,=[line for line in events if line.startswith("TX_PLACED ")]
        coord=re.fullmatch(r"TX_PLACED x=(-?\d+) y=(-?\d+) z=(-?\d+)",tx)
        if not coord: raise AssertionError("Invalid transmitter position")
        pos=list(map(int,coord.groups()))
        tile=at(*pos)
        if tile["id"]!="createendertransmission:item_transmitter" or tile["NeoForgeData"]["channel"]!=3:
            raise AssertionError("Transmitter channel was not saved")
        saved["transmitter"]={"position":pos,"channel":tile["NeoForgeData"]["channel"]}
    if ("TX_RETURN title" in events or any(s.startswith("JEI createaddition:") for s in events)) and any(s.startswith("JEI ") for s in events):
        path=lab/"config/jei/world/local/Demo_World/lookupHistory.json"
        data=json.loads(path.read_bytes())
        if not data or data[0]!={"version":1}:
            raise AssertionError("JEI history header")
        saved["history"]={"entries":data[1:],"sha256":server.sha(path)}
    if "CLICK selectWorld.backupJoinConfirmButton" in events:
        archive,=(lab/"backups").glob("*.zip")
        with zipfile.ZipFile(archive) as z:
            if z.testzip() is not None or not any(name.startswith("Demo_World/region/") and name.endswith(".mca")
                    for name in z.namelist()):
                raise AssertionError("Corrupt or missing overworld backup data")
            first=region.template(z.read("Demo_World/level.dat"))["Data"]
        second=region.template((world/"level.dat").read_bytes())["Data"]
        if first["WorldGenSettings"]["seed"]!=second["WorldGenSettings"]["seed"] or \
                any(first[k]!=second[k] for k in ("LevelName","DataVersion","GameType","allowCommands")):
            raise AssertionError("Backup is from a different world")
        saved["backup"]={"sha256":server.sha(archive),"entries":len(z.namelist()),
                         "first_tick":first["Time"],"second_tick":second["Time"]}
    verify_live(events,saved)
    return saved


def verify_history(events,saved):
    history=saved["history"]
    expected=sorted(s.split()[1] for s in events if s.startswith("JEI "))
    rows=history["entries"]
    mixed=any(s.startswith("createaddition:") for s in expected) and any(
        s.startswith("create_mechanical_extruder:") for s in expected)
    if (len(expected)!=(10 if mixed else 5) or len(set(expected))!=len(expected) or
            not re.fullmatch(r"[a-f0-9]{64}",history["sha256"]) or sorted(r["recipe"] for r in rows)!=expected or
            any(r["recipeType"]!=r["recipe"].split("/")[0] or r["bookmarkType"]!="RECIPE" for r in rows)):
        raise AssertionError("Saved JEI history differs from the rendered recipes")


def verify_rejoin(events):
    observed=[s for s in events if s.startswith(("TX_CODEC ","TX_RELEASED ","TX_RETURN ","CLICK menu.playdemo"))]
    n=10 if any(s.startswith("JEI createaddition:") for s in events) else 5
    if observed!=["CLICK menu.playdemo",f"TX_CODEC session=1 recipes={n}","TX_RELEASED maps=30","TX_RETURN title",
                  "CLICK menu.playdemo",f"TX_CODEC session=2 recipes={n} channel=3","TX_RELEASED maps=30","TX_RETURN title"]:
        raise AssertionError("Missing or out-of-order world re-entry checks")


def verify_live(events,saved):
    if any(s.startswith("TX_CODEC ") for s in events):
        verify_rejoin(events)
        if "CLICK selectWorld.backupJoinConfirmButton" in events:
            backup=saved["backup"]
            if not (0<backup["first_tick"]<backup["second_tick"] and backup["entries"]>=2 and
                    re.fullmatch(r"[a-f0-9]{64}",backup["sha256"])):
                raise AssertionError("Unexpected demo backup or world tick")
    if "transmitter" in saved or any(line.startswith("TX_") for line in events):
        tx=saved["transmitter"]
        screens=[re.fullmatch(r"TX_SCREEN channel=(\d+) colors=(\d+) sha256=([0-9a-f]{64})",s)
                 for s in events if s.startswith("TX_SCREEN ")]
        x,y,z=tx["position"]
        needed={f"TX_PLACED x={x} y={y} z={z}","TX_USE hand=main phase=0","TX_USE hand=main phase=2",
                "TX_CONFIRM channel=3","TX_APPLIED channel=3"}
        if not all(screens) or [m[1] for m in screens]!=["0","3"] or tx["channel"]!=3 or \
                len({m[3] for m in screens if int(m[2])>=64})!=2 or not needed.issubset(events):
            raise AssertionError("Incomplete transmitter screen changes")
    if any(s.startswith("JEI createaddition:") for s in events):
        verify_crafts_pages(events)
        if "history" in saved:
            verify_history(events,saved)
    if any(s.startswith("JEI create_mechanical_extruder:") for s in events):
        verify_pages(events)
    pages=[s for s in events if s.startswith("JEI ")]
    if any(not s.startswith(("JEI createaddition:","JEI create_mechanical_extruder:")) for s in pages) or (
            len({s.split("sha256=")[-1] for s in pages})!=len(pages)):
        raise AssertionError("Unknown or repeated JEI frame")
    if "extruder" in saved:
        line,=[line for line in events if line.startswith("EXTRUDER ")]
        match=re.fullmatch(r"EXTRUDER rpm=128 recipes=6 samples=(\d+) min=(-?[\d.]+) max=(-?[\d.]+) item=minecraft:basalt",line)
        checked=saved["extruder"]
        if not match or int(match[1])<20 or float(match[3])-float(match[2])<0.2499 or checked["rpm"]!=128 or \
                checked["product"]!="minecraft:basalt" or not 1<=checked["count"]<=64:
            raise AssertionError("Incomplete animated extruder observations")
    if not {"CLICK menu.playdemo","CLICK demo.help.later","SERVER rpm=0","CLIENT rpm=0","SERVER rpm=128",
            "FEED rpm=128 gear=-128 item=minecraft:iron_ingot","CLIENT item=create:iron_sheet"}.issubset(events):
        raise AssertionError("Incomplete integrated server test")
    frames=[re.fullmatch(r"FRAME (\w+) tick=(\d+) (\d+)x(\d+) colors=(\d+) delta=(\d+) sha256=([0-9a-f]{64})",s)
            for s in events if s.startswith("FRAME ")]
    if not all(frames) or [m[1] for m in frames]!=["world","running","ingot","stroke","sheet","stopped","restored"] or \
            len({m[7] for m in frames})!=7 or any(int(a[2])>=int(b[2]) for a,b in zip(frames,frames[1:])):
        raise AssertionError("Missing or repeated machine frame")
    if any(int(m[3])*int(m[4])<640*360 or int(m[5])<64 or (i>0 and int(m[6])<50)
           for i,m in enumerate(frames)):
        raise AssertionError("Empty frame or unchanged central region")
    engine,=[s for s in events if s.startswith("FLYWHEEL ")]
    engine=re.fullmatch(r"FLYWHEEL backend=(\S+) before=(\d+)",engine)
    result,=[s for s in events if s.startswith("RESULT ")]
    result=re.fullmatch(r"RESULT rpm=128 frames=(\d+) peak=([0-9.]+) visuals=(\d+)",result)
    drawn=any(e.startswith("RENDER restored ") and " shader=true " in e and
              int(e.rsplit("heads=",1)[-1])>=25 for e in events)
    if (not engine or not result or (int(result[3])<=int(engine[2]) and not drawn) or int(result[1])<25 or
            float(result[2])<0.5 or saved["press_rpm"]!=128 or saved["gear_rpm"]!=-128 or
            saved["sheet"]!={"id":"create:iron_sheet","count":1}):
        raise AssertionError("Bad drive or client visualization result")
    if not any(re.fullmatch(r"MADE item=create:iron_sheet ticks=[1-9]\d*",s) for s in events):
        raise AssertionError("Missing server press output")
    checks=[s for s in events if s.startswith("BUFFER ")]
    if checks:
        check,=checks
        if not re.fullmatch(r"BUFFER factory=\S+ initialized=(?:true|false) retained=true",check):
            raise AssertionError("Corrupt buffer state")


def verify_power_icons(events):
    results=[s for s in events if s.startswith("POWER_ICONS ")]
    atlas="392477d413dab349e211f0c7c5f8afa98ec6e60fccc8cde70a88e142213c4a2b"
    if len(results)!=1 or not re.fullmatch("POWER_ICONS tiles=3 vertices=12 atlas="+atlas+r" mesh=[a-f0-9]{64}",results[0]):
        raise AssertionError(("Incomplete Power Loader mesh checks",results))
    return results[0]


def verify_crafts_pages(events):
    expected={
        "rolling/iron_ingot":("minecraft:iron_ingot*1","createaddition:iron_rod*2"),
        "rolling/straw":("minecraft:bamboo*1","createaddition:straw*1"),
        "charging/copper_block":("minecraft:exposed_copper*1","minecraft:copper_block*1"),
        "liquid_burning/lava":("createaddition:straw*1,minecraft:lava*1000,minecraft:lava_bucket*1",""),
        "liquid_burning/biofuel":("createaddition:bioethanol*1000,createaddition:bioethanol_bucket*1,createaddition:straw*1","")}
    rows=[re.fullmatch(r"JEI createaddition:([a-z_/]+) in=(\S+) out=(\S*) colors=(\d+) sha256=([0-9a-f]{64})",s)
          for s in events if s.startswith("JEI createaddition:")]
    if len(rows)!=len(expected) or not all(rows) or len({m[5] for m in rows})!=len(rows):
        raise AssertionError("Expected five distinct Crafts & Additions JEI frames")
    if [m[1] for m in rows]!=list(expected):
        raise AssertionError("Unexpected Crafts & Additions recipe ids")
    for m in rows:
        if int(m[4])<64 or (m[2],m[3])!=expected[m[1]]:
            raise AssertionError("Incorrect JEI slots or blank page "+m[0])


def verify_pages(events):
    rows=[re.fullmatch(r"JEI create_mechanical_extruder:extruding/(\w+) in=(\S+) out=(\S+) colors=(\d+) sha256=([0-9a-f]{64})",s)
          for s in events if s.startswith("JEI create_mechanical_extruder:")]
    if len(rows)!=5 or not all(rows) or len({m[5] for m in rows if int(m[4])>=64})!=5:
        raise AssertionError("Expected five rendered JEI extrusion pages")
    expected={"basalt":"minecraft:blue_ice*1","cobblestone":"minecraft:water*1000",
              "stone":"minecraft:water*1000","limestone":"create:honey*1000","scoria":"create:chocolate*1000"}
    if {m[1] for m in rows}!=set(expected): raise AssertionError("JEI recipe ids")
    for m in rows:
        namespace="create" if m[1] in ("limestone","scoria") else "minecraft"
        required=["minecraft:lava*1000",expected[m[1]]]
        if m[1]=="basalt":
            required.append("minecraft:soul_soil*1")
        if sorted(m[2].split(","))!=sorted(required) or \
                m[3]!=namespace+":"+m[1]+"*1":
            raise AssertionError("JEI ingredient mismatch "+m[0])


def verify_renderer(events,sodium,iris,shaders):
    rows=[re.fullmatch(r"RENDER (\w+) chunks=(\d+) iris=(true|false) shader=(true|false) marks=(\d+) heads=(\d+)",s)
          for s in events if s.startswith("RENDER ")]
    if not sodium:
        if rows or iris or shaders:
            raise AssertionError("Unexpected rendering mods")
        return
    if not all(rows) or [a[1] for a in rows]!=["world","running","ingot","stroke","sheet","stopped","restored"]:
        raise AssertionError("Missing world rendering checks")
    for i,entry in enumerate(rows):
        if (i and int(entry[2])<=0) or (entry[3]=="true")!=iris or (entry[4]=="true")!=shaders or \
                (int(entry[5])!=192 if shaders else int(entry[5])>=185):
            raise AssertionError("Inconsistent renderer data "+str(entry))
    if not any("visuals=0" in s for s in events if s.startswith("RESULT ")):
        return
    if not shaders or int(rows[-1][6])-int(rows[0][6])<25:
        raise AssertionError("No direct draw calls or instanced visuals")
