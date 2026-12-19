"""Independent, read-only NBT checks of the on-disk Create trial after normal shutdown."""
import argparse
import json
from pathlib import Path

import region
import server


def same(actual,expected):
    if actual!=expected:
        raise AssertionError(f"Expected {expected!r}, found {actual!r} in region")
    return actual


def examine(path,kinetic=False,industry=False,addons=False,transfer=None):
    world=path/"world"
    data=region.chunk(world,0,0)
    entities={(entry["x"],entry["y"],entry["z"]):entry for entry in data["block_entities"]}
    same(len(entities),len(data["block_entities"]))
    def read(pos,identifier):
        block=entities[pos]
        same(block["id"],identifier)
        return block
    def stack(tag,identifier,n):
        same(tag["id"],identifier)
        same(tag["count"],n)
        return {"id":identifier,"count":n}
    record={"data_version":same(data["DataVersion"],3955),
            "region_sha256":server.sha(world/"region/r.0.0.mca"),"level_sha256":server.sha(world/"level.dat"),
            "last_update":data["LastUpdate"],"block_entities":len(entities)}
    if kinetic:
        press=read((5,72,3),"create:mechanical_press")
        record["press_rpm"]=same(press["Speed"],128.0)
        record["sheet"]=stack(read((5,70,3),"create:depot")["HeldItem"]["Item"],"create:iron_sheet",1)
    if industry:
        same(read((2,70,5),"create:fluid_tank")["TankContent"],{})
        tank=read((4,70,5),"mekanism:basic_fluid_tank")
        fluid,=tank["fluid_tanks"]
        record["delivered"]=same(fluid["stored"],{"id":"minecraft:water","amount":6000})
        charger=read((5,71,10),"ae2:charger")
        record["charged"]=stack(charger["inv"]["item0"],"ae2:charged_certus_quartz_crystal",1)
        record["ae_power"]=charger["internalCurrentPower"]
        cube=read((5,70,10),"mekanism:basic_energy_cube")
        record["joules"]=cube["energy_containers"][0]["stored"]
        if min(record["joules"],record["ae_power"])<=0:
            raise AssertionError("Lost stored energy")
    if addons:
        for x in (7,11):
            machine=read((x,112,7),"sliceanddice:slicer")
            same(machine["Speed"],-128.0)
            stack(machine["HeldItem"],"farmersdelight:iron_knife",1)
            record[f"damage_{x}"]=same(machine["HeldItem"]["components"]["minecraft:damage"],1)
        record["depot"]=stack(read((7,110,7),"create:depot")["HeldItem"]["Item"],"farmersdelight:cabbage_leaf",2)
        basin=read((11,110,7),"create:basin")
        same(basin["InputItems"]["Items"],[])
        out,=basin["OutputItems"]["Items"]
        record["basin"]=stack(out,"farmersdelight:cabbage_leaf",2)
        extruder=read((3,110,4),"create_mechanical_extruder:mechanical_extruder")
        same(extruder["Speed"],0.0)
        out,=extruder["OutputInventory"]["Items"]
        if not 1<=out["count"]<=64:
            raise AssertionError("Extruder inventory out of range")
        record["extruder"]=stack(out,"minecraft:cobblestone",out["count"])
        record["motor_rpm"]=same(read((8,111,10),"create_new_age:basic_motor")["Speed"],16.0)
    if transfer is not None:
        import digital
        same(transfer["stored"]+transfer["exported"],1)
        computer=read((4,130,6),"computercraft:computer_normal")
        same(computer["ComputerId"],317)
        same((world/"computercraft/computer/317/probe.log").read_text(encoding="ascii").splitlines(),transfer["events"])
        same(read((5,130,6),"create:depot").get("HeldItem"),None)
        saved=digital.stored(world,transfer["stored"])
        same(saved["id"],transfer["id"])
        record["rs"]=saved
        chest=read((10,130,6),"minecraft:chest")
        same(len(chest["Items"]),transfer["exported"])
        if transfer["exported"]:
            record["export"]=stack(chest["Items"][0],digital.SHEET,1)
    return record


def check(path,boot):
    files={key:path/f"{key}-{boot}.json" for key in ("kinetics","industry","extensions")}
    digital=path/f"digital-{boot}.json"
    if not any(f.is_file() for f in files.values()) and not digital.is_file():
        return None
    data=examine(path,*(f.is_file() for f in files.values()),
                 transfer=json.loads(digital.read_bytes()) if digital.is_file() else None)
    if files["extensions"].is_file():
        same(data["extruder"]["count"],json.loads(files["extensions"].read_bytes())["cobblestone"])
    if files["industry"].is_file() and data["joules"]<json.loads(files["industry"].read_bytes())["resumed_j"]:
        raise AssertionError("Cube has less energy on disk than before shutdown")
    return data


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("trial",type=Path,help="Existing stopped test directory with trial.json")
    args=cli.parse_args()
    trial=json.loads((args.trial/"trial.json").read_bytes())
    same(trial["target"],"1.21.1")
    last=len(trial["runs"])-1
    if last<0:
        cli.error("No completed runs")
    result=check(args.trial,last)
    if result is None:
        cli.error("No machine observations for this trial")
    same(result["level_sha256"],trial["runs"][last]["level_sha256"])
    print(json.dumps(result,indent=2))
