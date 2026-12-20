"""Recheck the published machine comparisons and reject corrupted copies in memory."""
from copy import deepcopy
import json
from pathlib import Path
import sys

import evidence


def verify(root):
    names=("grid-20","burner-20","crafts-20","electrical-20","drive-20","feedback-20","power-20","sparse-20")
    records={}
    rejected=0
    for name in names:
        for suffix in ("native","upgrade"):
            key=name+"-"+suffix
            record=json.loads((root/"observations"/(key+".json")).read_bytes())
            evidence.validate(record)
            records[key]=record
    evidence.compare_packs(list(records.values()))

    def reject(key,change):
        nonlocal rejected
        copy=deepcopy(records)
        change(copy[key])
        try:
            evidence.validate(copy[key])
            evidence.compare_packs(list(copy.values()))
        except (AssertionError,ValueError):
            rejected+=1
            return
        raise AssertionError("Alteration was accepted: "+key+" "+change.__name__)

    def observation(name,what,change):
        reject(name,lambda r:change(r["observations"][what]))

    reject("electrical-20-native",lambda r:r.update(java_release="25.0.5"))
    reject("crafts-20-native",lambda r:r.update(runtime="layerport121"))
    reject("burner-20-upgrade",lambda r:r["runs"].pop())
    reject("grid-20-upgrade",lambda r:r["inputs"].pop(0))
    observation("grid-20-native","grid-0",lambda o:o["disk"]["loaded"].pop())
    observation("grid-20-upgrade","grid-1",lambda o:o["disk"]["returned"].clear())
    observation("grid-20-upgrade","grid-1",lambda o:o["cycles"][0]["rpm"].pop())
    observation("electrical-20-upgrade","electrical-1",lambda o:o["disk"]["chests"].update({"createaddition:alternator":1}))
    observation("crafts-20-upgrade","crafts-1",lambda o:o.update(initial_fe=0))
    observation("crafts-20-native","crafts-1",lambda o:o["disk"]["outputs"].clear())
    observation("burner-20-upgrade","burner-1",lambda o:o["lines"]["minecraft:water"].update(source_mb=0))
    observation("burner-20-native","burner-1",lambda o:o["lines"]["createaddition:bioethanol"].update(heat="kindled"))
    observation("burner-20-upgrade","burner-1",lambda o:o["lines"]["minecraft:lava"].update(ticks=11999))
    packet="electrical-20-packets"
    client="crafts-20-jei"
    cc="electrical-20-cc-packets"
    mixed="electrical-20-jei"
    for key in (packet,client,cc,mixed):
        records[key]=json.loads((root/"observations"/(key+".json")).read_bytes())
        evidence.validate(records[key])
    evidence.compare_packs(list(records.values()))
    def alter_both(change):
        def apply(r):
            for boot in range(2):
                change(r["observations"][f"electrical-packet-{boot}"])
        reject(packet,apply)
    alter_both(lambda p:p["visible"].append("electric_motor"))
    alter_both(lambda p:p["recipes"]["charging/channeling"]["result"]["components"].clear())
    alter_both(lambda p:p["recipes"]["charging/copper_block"].update(maxChargeRate=1))
    alter_both(lambda p:p["recipes"]["charging/weathered_cut_copper_slab"].update(energy=100))
    alter_both(lambda p:p["recipes"]["charging/copper_shingle_stairs"].update(input=["minecraft:air"]))
    alter_both(lambda p:p["visible"].__setitem__(0,"absent_item"))
    alter_both(lambda p:p["recipes"]["liquid_burning/biofuel"].update(superheated=False))
    alter_both(lambda p:p["recipes"]["rolling/iron_ingot"]["result"].update(count=1))
    reject(client,lambda r:r.update(events=[s.replace("lava*1000","lava*999") for s in r["events"]]))
    reject(client,lambda r:r.update(events=[s for s in r["events"] if not s.startswith("JEI createaddition:rolling/straw")]))
    reject(cc,lambda r:r.update(inputs=[i for i in r["inputs"] if i["key"]!="cc"]))
    observation(cc,"electrical-packet-0",lambda p:p["visible"].remove("digital_adapter"))
    reject(mixed,lambda r:r.update(events=[s for s in r["events"] if "TX_CODEC session=2" not in s]))
    observation(mixed,"machine",lambda p:p["history"]["entries"].pop())
    observation("drive-20-upgrade","drive-0",lambda p:p["states"][1].update(shaft=128))
    observation("drive-20-native","drive-0",lambda p:p["states"][3].update(reported=64))
    observation("drive-20-upgrade","drive-1",lambda p:p["states"][0].update(energy=0))
    observation("drive-20-upgrade","drive-1",lambda p:p["disk"].update(sheet=0))
    observation("drive-20-native","drive-1",lambda p:p["history"].pop(0))
    observation("drive-20-upgrade","drive-0",lambda p:p["disk"].update(program="0"*64))
    observation("drive-20-upgrade","drive-1",lambda p:p["disk"].update(log="0"*64))
    feedback="feedback-20-upgrade"
    observation(feedback,"feedback-0",lambda row:row["states"][2].update(energy=100))
    observation(feedback,"feedback-0",lambda row:row["states"][3].update(generator=0))
    observation(feedback,"feedback-1",lambda row:row["states"][2].update(press=64))
    observation(feedback,"feedback-1",lambda row:row["states"][3].update(output=48))
    observation(feedback,"feedback-1",lambda row:row["history"].remove("detached 0"))
    observation(feedback,"feedback-1",lambda row:row["history"].remove("loaded -64 64 -48 120 256"))
    observation(feedback,"feedback-1",lambda row:row["disk"].update(sheets=1))
    observation("feedback-20-native","feedback-0",lambda row:row["disk"].update(rpm=0))
    observation("feedback-20-native","feedback-1",lambda row:row.update(clock=True))
    reject(feedback,lambda r:r["logs"]["boot-1.log"]["markers"].pop("LP_FEEDBACK_UNPOWERED"))
    full="connected-21-full"
    for key in ("connected-21-alone","connected-21-native","connected-21-dye","connected-21-dye-native",
                full,full+"-native","connected-20-native"):
        records[key]=json.loads((root/"observations"/(key+".json")).read_bytes())
        evidence.validate(records[key])
    evidence.compare_packs(list(records.values()))
    observation(full,"connected-0",lambda row:row["lanes"][1].__setitem__(2,0))
    observation(full,"connected-0",lambda row:row["rotation"][1].__setitem__(3,128))
    observation(full,"connected-0",lambda row:row["battery"].update(first=0))
    observation(full,"connected-1",lambda row:row["battery"].update(stored=9999999))
    observation(full,"connected-1",lambda row:row["battery"].update(rpm=64))
    observation(full,"connected-1",lambda row:row["disk"]["catalysts"].popitem())
    observation(full,"connected-1",lambda row:row["disk"]["items"].pop())
    reject(full,lambda r:r["inputs"].pop())
    reject(full+"-native",lambda r:r.update(runtime="layerport121"))
    reject(full,lambda r:r["logs"]["boot-1.log"]["markers"].pop("LP_DYE_RELOADED_15"))
    reject("connected-21-alone",lambda r:r.update(status="passed"))
    reject("connected-21-dye",lambda r:r["runs"][1]["errors"].__setitem__(0,r["runs"][1]["errors"][1]))
    reject("connected-21-dye-native",lambda r:r["runs"][1]["errors"].pop())
    power="power-20-upgrade"
    observation(power,"power-0",lambda row:row["states"][1].update(rpm=[16,256]))
    observation(power,"power-0",lambda row:row["states"][3]["entries"][12][2].pop())
    observation(power,"power-0",lambda row:row["states"][4]["manual"].append([40,-32]))
    observation(power,"power-0",lambda row:row["disk"]["tickets"]["entries"].pop())
    observation(power,"power-1",lambda row:row["states"][0]["entries"][0].__setitem__(0,37))
    observation(power,"power-1",lambda row:row["states"][1]["entries"][0][2][0].__setitem__(0,650))
    observation(power,"power-1",lambda row:row["states"][3].update(rpm=[64,0]))
    observation(power,"power-1",lambda row:row["disk"].update(copper=5))
    observation("power-20-native","power-1",lambda row:row["disk"].update(brass=0))
    observation("power-20-native","power-1",lambda row:row["disk"]["tickets"]["manual"].append([40,-32]))
    reject(power,lambda r:r["logs"]["boot-0.log"].update(ticket_totals=[26]))
    reject(power,lambda r:r["logs"]["boot-1.log"]["markers"].pop("LP_TICKET_CENTER_SLEEP"))
    reject(power,lambda r:r["logs"]["boot-1.log"]["markers"].update(LP_TICKET_REMOVED=1))
    packet="power-20-packets"
    for key in ("power-21","power-21-native","power-20-mixed",packet):
        records[key]=json.loads((root/"observations"/(key+".json")).read_bytes())
        evidence.validate(records[key])
    evidence.compare_packs(list(records.values()))
    reject("power-21-native",lambda row:row.update(runtime="layerport121"))
    reject("power-20-mixed",lambda row:row["inputs"].pop())
    reject(packet,lambda row:row["logs"]["boot-1.log"].update(power_packets=[]))
    reject(packet,lambda row:row["inputs"].pop())
    observation(packet,"power-packet-0",lambda row:row["tabs"]["brass_chunk_loader"].update(main=2))
    observation(packet,"power-packet-0",lambda row:row["recipes"]["brass"].update(mirrored=True))
    observation(packet,"power-packet-1",lambda row:row["recipes"]["andesite"].update(count=2))
    observation(packet,"power-packet-0",lambda row:row["andesite"].update(removed=False))
    observation(packet,"power-packet-0",lambda row:row["brass"].update(reward=0))
    observation(packet,"power-packet-0",lambda row:row["brass"].update(cow="FAIL"))
    observation(packet,"power-packet-0",lambda row:row["brass"].update(empty_left=0))
    rail="power-20-rail"
    for key in ("power-21-rail","power-21-rail-native",rail):
        records[key]=json.loads((root/"observations"/(key+".json")).read_bytes())
        evidence.validate(records[key])
    evidence.compare_packs(list(records.values()))
    reject(rail,lambda row:row["logs"]["boot-1.log"].update(railway=[]))
    observation(rail,"railway-0",lambda row:row["station"]["andesite"].__setitem__(0,38))
    observation(rail,"railway-0",lambda row:row["station"].update(name="Plate"))
    observation(rail,"railway-1",lambda row:row["train"]["carriages"].reverse())
    observation(rail,"railway-1",lambda row:row.update(restart=False))
    observation(rail,"railway-0",lambda row:row.update(legacy=False))
    observation("power-21-rail-native","railway-1",lambda row:row.update(bytes=181))
    reject(rail,lambda row:[row["observations"][f"railway-{i}"].update(peer="0"*64) for i in range(2)])
    for key in ("power-21-rail-import","power-21-rail-import-native","power-20-client","power-20-icons"):
        records[key]=json.loads((root/"observations"/(key+".json")).read_bytes())
        evidence.validate(records[key])
    evidence.compare_packs(list(records.values()))
    reject("power-21-rail-import-native",lambda row:[row["observations"][f"railway-{i}"].update(peer="0"*64) for i in range(2)])
    reject("power-20-icons",lambda row:row.update(events=[x.replace("vertices=12","vertices=11") for x in row["events"]]))
    reject("power-20-icons",lambda row:row.update(events=[x for x in row["events"] if not x.startswith("POWER_ICONS ")]))
    observation("sparse-20-upgrade","sparse-0",lambda row:row["disk"]["loaded"].pop())
    observation("sparse-20-upgrade","sparse-1",lambda row:row["disk"]["chest"].pop())
    observation("sparse-20-native","sparse-1",lambda row:row["disk"]["returned"].update({"minecraft:glass":8}))
    observation("sparse-20-upgrade","sparse-1",lambda row:row["cycles"][1]["rpm"].__setitem__(3,0))
    reject("sparse-20-upgrade",lambda row:row["logs"]["boot-1.log"]["markers"].pop("LP_SPARSE_WAIT_2"))
    piston="carpet-moonlight-39"
    records[piston]=json.loads((root/"observations"/(piston+".json")).read_bytes())
    evidence.validate(records[piston])
    observation(piston,"scarpet-0",lambda row:row["carried"][0].__setitem__(3,0))
    observation(piston,"scarpet-1",lambda row:row["carried"].reverse())
    observation(piston,"scarpet-1",lambda row:row.pop("piston_x"))
    observation(piston,"piston-disk",lambda row:row["carried"][3].__setitem__(2,"copper_ingot"))
    reject(piston,lambda row:row["observations"].pop("piston-disk"))
    reject(piston,lambda row:row["logs"]["boot-0.log"]["markers"].pop("LP_PISTON_HEAD_3"))
    reject(piston,lambda row:row["logs"]["boot-1.log"]["markers"].pop("LP_PISTON_CARGO_6_10"))
    reject(piston,lambda row:row["runs"].pop())
    tickets="chunky-tickets-39"
    records[tickets]=json.loads((root/"observations"/(tickets+".json")).read_bytes())
    evidence.validate(records[tickets])
    reject(tickets,lambda r:r["logs"]["boot-0.log"]["chunky_jobs"][0].__setitem__(3,0))
    reject(tickets,lambda r:r["logs"]["boot-0.log"]["chunky_jobs"][1].__setitem__(1,0))
    reject(tickets,lambda r:r["logs"]["boot-1.log"]["chunky_jobs"].pop())
    reject(tickets,lambda r:r["logs"]["boot-1.log"].update(chunky_issues=["cleanup failed"]))
    observation(tickets,"chunky-1",lambda row:row.update(existing=0,generated=25))
    hour="hour-39"
    records[hour]=json.loads((root/"observations"/(hour+".json")).read_bytes())
    evidence.validate(records[hour])
    reject(hour,lambda row:row["inputs"].pop())
    observation(hour,"endurance-0",lambda row:row["rounds"].pop())
    observation(hour,"endurance-0",lambda row:row["rounds"][14].update(natural_s=10))
    observation(hour,"endurance-0",lambda row:row["rounds"][0]["loopback"].update(players=3))
    observation(hour,"endurance-0",lambda row:row["rounds"][-1]["process"].update(peak_rss_mib=0))
    observation(hour,"endurance-1",lambda row:row["rounds"][0]["shipment"].update(received=16))
    observation(hour,"endurance-1",lambda row:row["rounds"][0]["forced"]["positions"].pop())
    pack="gearwork-39-palette"
    for key in (pack,"palette-21-native","palette-21-layerport"):
        records[key]=json.loads((root/"observations"/(key+".json")).read_bytes())
        evidence.validate(records[key])
    evidence.compare_packs(list(records.values()))
    reject(pack,lambda row:row.update(status="verified-menus"))
    reject(pack,lambda row:row["logs"]["verify.log"]["markers"].update(LP_ICONCHECK=492))
    reject("palette-21-native",lambda row:row["inputs"].pop(0))
    reject("palette-21-layerport",lambda row:row.update(loader_sha256="0"*64))
    observation(pack,"palette",lambda row:row["families"].pop("create:item/{color}_seat"))
    observation(pack,"palette",lambda row:row["icons"]["variants"].update(checker=0))
    observation(pack,"palette",lambda row:row["icons"].update(checker_sha256="0"*64))
    observation(pack,"palette",lambda row:row["icons"]["images"][row["icons"]["checker_sha256"]].__setitem__(2,511))
    observation("palette-21-native","palette",lambda row:row.update(warnings_sampled=0))
    print(f"Verified {len(names)} machine comparisons, pistons, electrical packets, JEI, hour run and color controls, rejected {rejected} altered records")


if __name__=="__main__":
    verify(Path(sys.argv[1]) if len(sys.argv)>1 else Path(__file__).resolve().parents[1]/"docs")
