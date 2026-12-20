"""Exercise Create's actual station and detached train serializers in an isolated world."""
import json
import gzip
import struct
import region
import zipfile

import server


def helper(cache,folder,inputs,peer=None):
    import create_suite
    create,addon=inputs
    profile=cache/"native/neo"
    if not (profile/"libraries").is_dir():
        profile=cache/"profiles/neo-21.1.268"
    if create.name!="create-1.21.1-6.0.10.jar" or not addon.name.startswith("create_power_loader-"):
        raise ValueError("Unexpected railway fixture inputs")
    # Use Create's bundled Catnip and Registrate at compile time only. Matrix
    # has already verified the original Create and Power Loader archives.
    folder.mkdir(parents=True,exist_ok=False)
    extra=[create,addon]
    with zipfile.ZipFile(create) as jar:
        for name in ("ponder-neoforge-1.0.82+mc1.21.1.jar","Registrate-MC1.21-1.3.0+67.jar"):
            target=folder/name
            target.write_bytes(jar.read("META-INF/jarjar/"+name))
            extra.append(target)
    artifact=create_suite.helper(profile,folder,"railcheck","layerport-rail-test-1.0.0.jar",extra=extra)
    if peer is not None:
        disk(peer)
        with zipfile.ZipFile(artifact,"a") as jar:
            jar.writestr(zipfile.ZipInfo("railway-peer.nbt"),peer.read_bytes())
    return artifact


def disk(path):
    if path.stat().st_size>1024*1024:
        raise ValueError("Unexpected railway test save size")
    with gzip.open(path,"rb") as source:
        raw=source.read(1024*1024+1)
    if len(raw)>1024*1024:
        raise ValueError("Uncompressed railway save too large")
    root=region.read_nbt(raw)
    station,train=root["Station"],root["Train"]
    attachments=station["CPLData"]["Attachments"]
    if (station["Name"]!="Plate 车站" or station["Assembling"]!=1 or station["Position"]!=2.5 or
            station["BlockEntityPos"]!=struct.pack(">iii",-37,71,511) or len(attachments)!=2 or
            {a["Type"]:struct.unpack(">iii",a["Pos"]) for a in attachments}!=
            {"ANDESITE":(-38,71,511),"BRASS":(-36,71,511)}):
        raise AssertionError("Station attachment save mismatch")
    if (len(train["Carriages"])!=2 or train["CarriageSpacing"]!=struct.pack(">i",5) or
            train["CPLData"]["CarriageLoaders"]!=[{"andesite":1,"brass":0},{"andesite":0,"brass":1}]):
        raise AssertionError("Train carriage save mismatch")
    return server.sha(path)


def validate(data,boot):
    if type(data["bytes"]) is not int or data["bytes"]<=0 or data["restart"] is not bool(boot):
        raise AssertionError(data)
    if data["station"]!={"andesite":[-38,71,511],"brass":[-36,71,511],"name":"Plate 车站",
                         "position":2.5,"assembling":True}:
        raise AssertionError(data)
    if data["train"]!={"spacing":[5],"carriages":[[True,False],[False,True]],"type":"BRASS"}:
        raise AssertionError(data)


def probe(s,version,boot):
    server.write_marker(s,version,boot)
    dest=s.path/f"railway-{boot}.json"
    (s.path/"railway.json").rename(dest)
    data=json.loads(dest.read_bytes())
    validate(data,boot)
    marker=f"LP_RAILWAY {data['bytes']} {boot}"
    if sum(marker in line for line in s.lines)!=1:
        raise AssertionError("Missing or repeated railway marker")
    data["saved"]=disk(s.path/"railway.nbt")
    with zipfile.ZipFile(s.path/"mods/layerport-rail-test-1.0.0.jar") as jar:
        if "railway-peer.nbt" in jar.namelist():
            import hashlib
            peer=hashlib.sha256(jar.read("railway-peer.nbt")).hexdigest()
            if data.get("peer")!=peer:
                raise AssertionError("Railway peer input not read")
        elif "peer" in data:
            raise AssertionError("Unknown peer")
    upgraded=(s.path/"mods/create_power_loader-2.0.3-mc1.20.1.jar").is_file()
    if data.get("legacy",False) is not upgraded:
        raise AssertionError("Legacy migration not checked")
    if boot:
        before=json.loads((s.path/"railway-0.json").read_bytes())
        if data!=dict(before,restart=True):
            raise AssertionError("Station, train or saved NBT changed on restart")
    dest.write_text(json.dumps(data,indent=2),encoding="utf-8")
    print("Station and train",data,flush=True)
