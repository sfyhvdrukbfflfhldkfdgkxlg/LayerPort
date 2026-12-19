"""Black-box Create, Crafts & Additions, Mekanism and Applied Energistics 2 interop on MC 1.21.1."""
import json

import kinetics
from behavior import expect, wait_ticks
from kinetics import put, block, number


def charge(s):
    return int(number(block(s, "5 70 10"), "stored"))


def place(s):
    # All configuration is applied through game commands. Never write a result slot or a target tank.
    for pos, part in (
        ("3 70 4", "create:cogwheel[axis=x]"),
        ("3 70 5", "create:mechanical_pump[facing=east]"),
        ("2 70 5", "create:fluid_tank"),
        ("4 70 5", "mekanism:basic_fluid_tank"),
        ("4 70 10", "createaddition:alternator[facing=west]"),
        ("5 70 10", "mekanism:basic_energy_cube[facing=up]"),
        ("5 71 10", "ae2:charger[facing=north]"),
        ("6 71 10", "hopper[facing=west]"),
    ):
        put(s, pos, part)
    wait_ticks(s, 15)
    # A command-placed cube has no ports enabled. Enable energy output in front and input elsewhere.
    s.command("data merge block 5 70 10 {component_config:{config0:[I;4,1,1,1,1,1],eject0:1b}}",
              "Modified block data")
    s.command('data merge block 2 70 5 {TankContent:{Fluid:{id:"minecraft:water",amount:6000}}}',
              "Modified block data")
    s.command("item replace block 6 71 10 container.0 with ae2:certus_quartz_crystal")
    wait_ticks(s, 55)
    expect(s, 'if data block 5 71 10 {inv:{item0:{count:1,id:"ae2:certus_quartz_crystal"}}}', "UNPOWERED_AE2")
    expect(s, "unless data block 6 71 10 Items[0]", "HOPPER_DELIVERY")
    expect(s, "unless data block 5 70 10 energy_containers[0]", "CUBE_EMPTY")
    expect(s, 'if data block 2 70 5 {TankContent:{Fluid:{id:"minecraft:water",amount:6000}}}', "NO_PUMP_FLOW")
    expect(s, "unless data block 4 70 5 fluid_tanks[0]", "TANK_EMPTY")
    put(s, "2 70 4", "create:creative_motor[facing=east]{ScrollValue:128}")
    put(s, "3 70 10", "create:creative_motor[facing=east]{ScrollValue:128}")
    wait_ticks(s, 350)


def validate(s):
    expect(s, "unless data block 2 70 5 TankContent.Fluid", "SOURCE_DRAINED")
    expect(s, 'if data block 4 70 5 {fluid_tanks:[{stored:{amount:6000,id:"minecraft:water"}}]}',
           "MEK_WATER_6000")
    expect(s, 'if data block 5 71 10 {inv:{item0:{count:1,id:"ae2:charged_certus_quartz_crystal"}}}',
           "CHARGED_AE2")
    pump = block(s, "3 70 5")
    report = {"pump_rpm": number(pump, "Speed"), "water_mb": int(number(block(s, "4 70 5"), "amount")),
              "ae_power": number(block(s, "5 71 10"), "internalCurrentPower"),
              "cube_j": charge(s)}
    if report["pump_rpm"] != -128 or report["ae_power"] <= 0 or report["cube_j"] <= 0:
        raise AssertionError(report)
    return report


def machines(s, version, boot):
    if not boot:
        place(s)
    else:
        wait_ticks(s, 30)
    report = validate(s)
    if boot:
        previous = json.loads((s.path/f"industry-{boot-1}.json").read_bytes())
        if report["cube_j"] < previous["resumed_j"]:
            raise AssertionError("Mekanism storage lost on restart")
    put(s, "3 70 10", "air")
    wait_ticks(s, 40)
    report["disconnected_j"] = charge(s)
    wait_ticks(s, 40)
    if charge(s) != report["disconnected_j"] or number(block(s, "4 70 10"), "Speed") != 0:
        raise AssertionError("Generation after motor removal")
    put(s, "3 70 10", "create:creative_motor[facing=east]{ScrollValue:128}")
    wait_ticks(s, 60)
    report["resumed_j"] = charge(s)
    if report["resumed_j"] <= report["disconnected_j"]:
        raise AssertionError("No current after reconnection")
    s.command("say LP_INDUSTRY_OK", r"\[Server\].*LP_INDUSTRY_OK")
    s.command("save-all flush", "Saved the game")
    (s.path/f"industry-{boot}.json").write_text(json.dumps(report,indent=2))


def probe(s, version, boot):
    kinetics.probe(s, version, boot)
    machines(s, version, boot)


def mixed(s, version, boot):
    """Same save, including independent crafting, entity, Mixin and packet status probes."""
    import combined
    combined.probe(s, version, boot)
    kinetics.machines(s, version, boot)
    if any(p.name.lower().startswith("mekanism-") for p in (s.path/"mods").glob("*.jar")):
        machines(s, version, boot)
