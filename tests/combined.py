"""Mixed original jars in one JVM, a save/restart, explicit reload and network probes."""
import automation
import behavior
import orbs
import status
import wires


def voyager(s,version,boot):
    expedition(s,version,boot,False)


def cross(s,version,boot):
    expedition(s,version,boot,True)


def expedition(s,version,boot,legacy_only):
    import chunky
    import fabric_rules
    import terrain_versions as terrain
    if not boot:
        s.command("forceload add 0 0")
    terrain.loaded(s,{"lab":{"dimension":"overworld","x":0,"z":0}})
    if not boot:
        s.command("fill 0 65 0 15 139 15 tinted_glass hollow",r"Successfully filled",90)
    if not legacy_only:
        fabric_rules.exercise(s,version,boot)
    orbs.check(s,version,boot)
    s.command("reload","Reloading")
    s.await_line(r"Loaded \d+ advancements",90)
    if version=="26.1.2" and (s.path/"mods/dungeons-and-taverns-v4.4.4.jar").is_file():
        import tavern
        tavern.loot(s,boot)
    if any((s.path/"mods").glob("worldedit-forge-*.jar")):
        import editor
        editor.run(s,version,boot)
    if any((s.path/"mods").glob("*AdditionalStructures*.jar")):
        import gearwork
        gearwork.artifact(s,boot,version)
        terrain.treasure(s,boot,loaded_origin=True)
        import towns
        targets=terrain.GROUP+(terrain.REX,terrain.FOUNDRY,terrain.TAVERN)
        if (s.path/"mods"/towns.PACK).is_file():
            towns.exercise(s,boot)
            targets+=(terrain.TOWN,)
        terrain.check(s,version,boot,targets)
    elif any((s.path/"mods").glob("dungeons-and-taverns-*.jar")):
        terrain.treasure(s,boot,loaded_origin=True)
        terrain.check(s,version,boot,(terrain.MVS,terrain.GROUP[1],terrain.TAVERN))
    elif any((s.path/"mods").glob("ctov-*.jar")):
        terrain.probe(s,version,boot)
    else:
        terrain.voyager(s,version,boot)
    if legacy_only:
        status.check(s,version,boot)
        s.command("save-all flush","Saved the game",150)
    else:
        chunky.probe(s,version,boot)
    if version=="26.4" and any((s.path/"mods").glob("*AdditionalStructures*.jar")):
        import json
        data=chunky.thermal(s.path/"world")
        if boot and data!=json.loads((s.path/"thermal-0.json").read_bytes()):
            raise AssertionError("Thermal cave blocks changed at restart")
        (s.path/f"thermal-{boot}.json").write_text(json.dumps(data,indent=2),encoding="ascii")


def probe(s, version, boot):
    behavior.probe(s, version, boot)
    mods = [p.name.lower() for p in (s.path / "mods").glob("*.jar")]
    has = lambda token: any(token in name for name in mods)
    if has("charcoalblock") and has("tinycoal"):
        automation.machines(s, version, boot)
    if has("alternate"):
        wires.exercise(s, version, boot)
    orbs.check(s, version, boot)
    if has("fabric-carpet"):
        s.command("script run print(123456+234567)", r"358023", 8)
        s.command("carpet flippinCactus true", r"flippinCactus.*true")
    status.check(s, version, boot)
    s.command("reload", r"Reloading")
    s.await_line(r"Loaded \d+ advancements",90)
    s.command("save-all flush", "Saved the game", 60)
    # A successful /reload must preserve data pack and command contributions.
    if has("saddles"):
        behavior.craft(s, ["leather", "leather", "leather", "leather",
                           "iron_ingot", "leather", "string", None, "string"])
        behavior.delivery(s, "saddle", "SADDLE_AFTER_RELOAD")
        if has("craftableslimeballs"):
            behavior.craft(s, ["sugar_cane"]*4 + ["water_bucket"] + ["sugar_cane"]*4)
            behavior.delivery(s, "slime_ball", "SLIME_AFTER_RELOAD", count=9)
    if has("alternate"):
        s.command("alternatecurrent", r"Alternate Current is currently disabled")
    s.command("save-all flush", "Saved the game")
