"""Exercise the published executable rather than the compilation classpath. No game downloads."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import zipfile


def require(value, message):
    if not value:
        raise AssertionError(message)


def verify(artifact, root, java):
    binary = artifact.read_bytes()
    with zipfile.ZipFile(io.BytesIO(binary)) as jar:
        for notice in ("LICENSE","THIRD-PARTY-NOTICES.md","licenses/ASM.txt","licenses/Apache-2.0.txt",
                       "licenses/ANTLR-4.txt","licenses/Mixin.txt","licenses/MixinExtras.txt","licenses/Maven-NOTICE.txt"):
            require(len(jar.read(notice))>60,notice)
        dependencies=json.loads(jar.read("libraries.lock.json"))
        for item in dependencies.values():
            path="lib/"+item["url"].rsplit("/",1)[1]
            require(hashlib.sha256(jar.read(path)).hexdigest()==item["sha256"],path)
        for record in jar.read("lib/index").decode().splitlines():
            sha, library = record.split(" ", 1)
            require(hashlib.sha256(jar.read("lib/"+library)).hexdigest() == sha, library)
        with zipfile.ZipFile(io.BytesIO(jar.read("lib/layerport-core.jar"))) as core:
            named = "layerport-api121.jar" in core.namelist()
            common={"org/layerport/v26/LegacyFeatures.class","org/layerport/v121/WorldAccess.class",
                    "org/layerport/v121/StructureSelector.class","org/layerport/v121/LegacyJigsaw.class"}
            specific={
                "layerport-api26.jar":{"NetherFeatures$Glowstone","NetherFeatures$Vines","NetherFeatures$Weeping",
                                       "NetherFeatures$Columns","NetherFeatures$Columns$Substrate"},
                "layerport-api2612.jar":{"LegacyFeatures$Scatter","LegacyFeatures$LiquidSource","Attachment"},
            }
            for entry,features in specific.items():
                if entry not in core.namelist():
                    continue  # Portable builds can omit either optional game adapter.
                with zipfile.ZipFile(io.BytesIO(core.read(entry))) as bridge:
                    required=common | {"org/layerport/v26/"+feature+".class" for feature in features}
                    require(required<=set(bridge.namelist()),"Missing terrain entry in "+entry)
                    other=set.union(*specific.values())-features
                    require(not any("org/layerport/v26/"+feature+".class" in bridge.namelist() for feature in other),
                            "Mixed game versions in "+entry)
                    for name in bridge.namelist():
                        require(name.endswith(".class") and name.startswith(("org/layerport/v121/","org/layerport/v26/")),
                                "Unexpected bridge content in "+entry+" "+name)
                        contents=bridge.read(name)
                        require(int.from_bytes(contents[6:8],"big")==69 and b"net/neoforged/" not in contents,
                                "Unexpected class version or platform dependency "+name)
            if named:
                api=json.loads(core.read("neo-api-1.21.1.json"))
                require("coremods-7.0.3.jar" in api,"Missing runtime enum extension dependency")
                with zipfile.ZipFile(io.BytesIO(core.read("layerport-api121.jar"))) as bridge:
                    require(all(p.startswith("org/layerport/v121/") for p in bridge.namelist()),"Unexpected bundled upstream API")
                    require({"org/layerport/v121/ArchiveAccess.class","org/layerport/v121/StructureAnchor.class"}
                            <=set(bridge.namelist()),"Missing template or archive support")
                    require(all(int.from_bytes(bridge.read(p)[6:8],"big")==65 for p in bridge.namelist()),
                            "Wrong 1.21.1 adapter class version")
            targets = json.loads(core.read("games.json"))
            release = core.read("layerport.version").decode()
    def run(*args, fail=False):
        result = subprocess.run([java, "-Dfile.encoding=UTF-8", "-jar", str(artifact), *args],
                                cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=40)
        log = result.stdout.decode("utf-8", errors="replace")
        require((result.returncode != 0) == fail, log)
        return log
    versions = run("versions")
    require(targets.get("26.1.2",{}).get("java")==25,"Missing Java 25 target for 26.1.2")
    for v in targets:
        require(v in versions, versions)
        client = root / "客户端 with spaces"
        info = ("--target", v, "--dir", str(client))
        run("install-client", *info)
        profile = client / "versions" / f"{v}-LayerPort-{release}"
        graph = json.loads((profile/(profile.name+".json")).read_bytes())
        require(graph["inheritsFrom"] == v and graph["id"] == profile.name, graph)
        require(graph["mainClass"] == "io.layerport.boot.Boot", graph)
        args = graph.get("minecraftArguments","").split() if "legacyArgs" in targets[v] else graph["arguments"]["game"]
        require(args[-2:] == ["--layerportTarget", v], args)
        require(graph["libraries"] == [{"name": "io.layerport:layerport:"+release}], graph)
        library = client/"libraries"/"io"/"layerport"/"layerport"/release/artifact.name
        require(library.read_bytes() == binary, library)
        server = root / ("dedicated " + v)
        run("install-server","--target",v,"--dir",str(server))
        require((server/"mods").is_dir() and (server/artifact.name).read_bytes() == binary, server)
        for file in ("start-layerport.cmd","start-layerport.sh"):
            body = (server/file).read_text(encoding="ascii")
            require(" server --target "+v+" -- nogui" in body, body)
        require(not (server/"eula.txt").exists(), "auto-accepted EULA")
    run("install-client", *info)
    for token in ("bad", "abc&whoami"):
        run("install-server", "--target", token, "--dir", str(root/"unknown"), fail=True)
    instance = root / "named 1.21.1"
    install = ("install-server", "--target", "1.21.1", "--dir", str(instance), "--neo-api", "auto")
    run(*install, fail=not named)
    run("install-client","--target","1.21.1","--dir",str(client),"--neo-api","auto",fail=not named)
    if named:
        profile = client/"versions"/f"1.21.1-LayerPort-{release}-API121"
        graph = json.loads((profile/(profile.name+".json")).read_bytes())
        require(graph["arguments"]["game"] == ["--layerportNeoApi","--layerportTarget","1.21.1"],graph)
        run(*install)
        for file in ("start-layerport.cmd","start-layerport.sh"):
            body = (instance/file).read_text(encoding="ascii")
            require("server --target 1.21.1 --neo-api auto -- nogui" in body, body)
        game=root/"独立 实例"/".minecraft"
        dedicated=game.parent/"server"
        for side,folder in (("client",game),("server",dedicated)):
            run("install-"+side,"--dir",str(folder),"--target","1.21.1","--neo-api","auto","--portable")
        installed=game/"versions"/profile.name/(profile.name+".json")
        require(json.loads(installed.read_bytes())["arguments"]["game"]==
                ["--layerportNeoApi","--layerportPortable","--layerportTarget","1.21.1"],"bad portable arguments")
        bat=(dedicated/"start-layerport.cmd").read_text(encoding="ascii")
        require(bat.count("%~dp0")==1 and 'cd /d "%~dp0"' in bat and
                r'..\runtime\21\bin\java.exe' in bat and r"-Dlayerport.java25=%CD%\..\runtime\25" in bat and
                "-Dlayerport.offline=true" in bat,"relative nested launcher paths")
    run("install-server","--target","1.21.1","--dir",str(root/"bad-pack"),"--portable",fail=True)
    run("install-client","--target","26.4","--dir",str(client),"--portable",fail=True)
    run("install-server","--target","26.4","--dir",str(instance),"--neo-api","auto",fail=True)
    script = server/"start-layerport.cmd"
    script.write_bytes(b"keep local customizations")
    run("install-server","--target",v,"--dir",str(server),fail=True)
    require(script.read_bytes() == b"keep local customizations","overwritten script")
    require(not list(root.rglob("eula.txt")), "unexpected EULA")
    print(f"Packaged install checks passed for {len(targets)} server and client profiles, API121={named}")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("artifact", type=Path)
    cli.add_argument("--java", default="java")
    args = cli.parse_args()
    with tempfile.TemporaryDirectory(prefix="layerport-pkg-") as path:
        verify(args.artifact.resolve(), Path(path), args.java)
