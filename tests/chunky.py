"""Verify pre-generation in the running game and independently on disk."""
import hashlib
import json
import re
import region
import status


def square(world):
    coords=[]
    for x in range(163,168):
        for z in range(147,152):
            part=region.chunk(world,x,z)
            if part.get("Status",part.get("status"))!="minecraft:full":
                raise AssertionError((x,z,"not full"))
            coords.append([x,z])
    return {"chunks":len(coords),"coordinates_sha256":hashlib.sha256(json.dumps(coords).encode()).hexdigest()}


def thermal(world):
    """Confirm real blocks in the 26.4 regression area, independently of log severity."""
    clusters=set()
    occupied=[]
    base=pointed=thermal_slices=0
    for x in range(163,168):
        for z in range(147,152):
            part=region.chunk(world,x,z)
            for section in part["sections"]:
                palette=section.get("block_states",{}).get("palette",[])
                if "dripstone" not in str(palette):
                    continue
                if "terralith:cave/thermal_caves" in section["biomes"]["palette"]:
                    thermal_slices+=1
                for off in range(4096):
                    pos=(x*16+off%16,section["Y"]*16+off//256,z*16+(off//16)%16)
                    block=region.block_name(part,*pos)
                    if block=="minecraft:pointed_dripstone":
                        pointed+=1
                        clusters.add((x,z))
                    elif block=="minecraft:dripstone_block":
                        base+=1
                    else:
                        continue
                    occupied.append((*pos,block))
    if min(base,pointed,len(clusters),thermal_slices)<1:
        raise AssertionError(("Missing thermal cave blocks",base,pointed,len(clusters),thermal_slices))
    return dict(blocks=base,pointed=pointed,chunks=len(clusters),thermal_sections=thermal_slices,
                placement_sha256=hashlib.sha256(json.dumps(sorted(occupied)).encode()).hexdigest())


def probe(s,version,boot):
    world=s.path/"world"
    isolated=version=="1.21.1" and len(list((s.path/"mods").glob("*.jar")))==1
    if not boot:
        # A far-away region with no preceding requests, even on a large pack.
        p=region.overworld(world)/"region/r.5.4.mca"
        if p.exists():
            raise AssertionError("Pre-generation test region already exists")
    else:
        square(world)
    if isolated and not boot:
        # Cancel while a real ticket for a different region is outstanding.
        s.command("chunky start square 4300 4300 128",r"Chunky first ticket",90)
        s.command("chunky cancel","Chunky stopping",90)
        cancelled=s.await_line(r"Chunky cancelled loadTicks=\d+ acquired=\d+ released=\d+",90)
        if not re.search(r"acquired=([1-9]\d*) released=\1\b",cancelled):
            raise AssertionError(cancelled)
        s.command("chunky progress","Chunky idle")
    if version in ("26.1.2","26.4"):
        for cmd in ("world minecraft:overworld","shape square","center 2648 2392","radius 32","selection","start"):
            s.command("chunky "+cmd)
        s.await_line(r"Task finished .*Processed: 25 chunks \(100[.,]00%",300)
    else:
        text=s.command("chunky start square 2648 2392 32","Chunky finished|Chunky failed|Chunky cancelled",480)
        fields=re.search(r"Chunky finished square checked=(\d+) generated=(\d+) existing=(\d+)",text)
        if not fields or list(map(int,fields.groups()))!=([25,0,25] if boot else [25,25,0]):
            raise AssertionError(text)
        stats=re.search(r"loadTicks=(\d+) acquired=(\d+) released=(\d+)",text)
        if not stats or int(stats[1])<int(fields[2]) or stats[2]!=stats[3] or stats[2]!=fields[2]:
            raise AssertionError("Generation did not progress across ticks or left a ticket: "+text)
        s.command("chunky progress","Chunky idle")
    status.check(s,version,boot)
    s.command("save-all flush","Saved the game",150)
    result=square(world)
    if version not in ("26.1.2","26.4"):
        result.update(generated=0 if boot else 25,existing=25 if boot else 0)
    (s.path/f"chunky-{boot}.json").write_text(json.dumps(result,indent=2))
    s.command("say LP_PREGEN_CHECKED",r"\[Server\].*LP_PREGEN_CHECKED")
    if isolated and boot:
        # Server.__exit__ will stop the server with this job still active.
        s.command("chunky start square 6100 6100 128",r"Chunky first ticket",90)
