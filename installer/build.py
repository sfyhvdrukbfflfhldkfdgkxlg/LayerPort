"""Build the Windows installer from verified upstream inputs. No game or mod files are embedded."""
import argparse
import base64
import gzip
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(ROOT / "tests"))
import client

RES = ROOT / "src/main/resources"
VERSION = (ROOT/"VERSION").read_text(encoding="ascii").strip()
LOADER = f"layerport-{VERSION}.jar"
ID = f"1.21.1-LayerPort-{VERSION}-API121"
HOME = ".minecraft/versions/" + ID
LIB = ".minecraft/libraries/io/layerport/layerport/" + VERSION + "/" + LOADER
MC = ".minecraft/versions/1.21.1/1.21.1"
TARGET = "1.21.1"
PACK = "gearwork-39"


def read(path):
    return json.loads(path.read_bytes())


def digest(path, algorithm="sha256"):
    with path.open("rb") as f:
        return hashlib.file_digest(f, algorithm).hexdigest()


def checked(path, expected, size=None):
    if size is not None and path.stat().st_size != size:
        raise ValueError(f"{path.name} size mismatch")
    if digest(path, "sha1" if len(expected)==40 else "sha256") != expected:
        raise ValueError(f"{path.name} digest mismatch")


def text(value):
    return value.replace("\r\n","\n").replace("\n","\r\n").encode("utf-8")


def catalog(seed, binary, instance=False, expedition=None):
    target=expedition or TARGET
    package={"26.4":"expedition-26-towns","26.1.2":"expedition-2612-cross"}[target] if expedition else PACK
    base_version=f".minecraft/versions/{target}/{target}"
    identifier=f"{target}-LayerPort-{VERSION}" if expedition else ID
    home=".minecraft/versions/"+identifier
    plan = {}
    local = set()
    # Read only files mentioned by the fixed upstream locks. Do not scan an
    # installed game directory, configuration, world or launcher account.
    def input_file(name,source):
        return seed/(name if instance else source)

    if instance and read(seed/"Gearwork.json").get("pack")!=package:
        raise ValueError("This source tree requires a "+package+" installation")

    def add(name, kind, size, sha, **extra):
        if (PurePosixPath(name).is_absolute() or ".." in name.split("/") or "\\" in name
                or ":" in name or name.lower() in local or not re.fullmatch(r"[a-f0-9]{64}",sha)):
            raise ValueError(name)
        local.add(name.lower())
        plan[name] = dict(path=name, kind=kind, size=size, sha=sha, **extra)

    def generated(name, value, mutable=False):
        add(name,"initial" if mutable else "fixed",len(value),hashlib.sha256(value).hexdigest(),
            data=base64.b64encode(value).decode("ascii"))

    def upstream(name, src, entry):
        f = input_file(name,src)
        expected = entry.get("sha256") or entry["sha1"]
        checked(f, expected, entry.get("size"))
        if not entry["url"].startswith("https://"):
            raise ValueError(entry["url"])
        add(name,"download",f.stat().st_size,expected if len(expected)==64 else digest(f),
            source=src,url=entry["url"])

    if os.name!="nt" or client.native_suffix()!=":natives-windows":
        raise ValueError("Build on x64 Windows")
    with zipfile.ZipFile(binary) as jar:
        with zipfile.ZipFile(io.BytesIO(jar.read("lib/layerport-core.jar"))) as core:
            if "layerport-api121.jar" not in core.namelist():
                raise ValueError("Build the API121 variant first")
            if expedition:
                adapter="layerport-api2612.jar" if target=="26.1.2" else "layerport-api26.jar"
                if adapter not in core.namelist():
                    raise ValueError(f"Missing game adapter for {target}")
            for name in ("neo-api-1.21.1.json","neo-client-1.21.1.json","games.json"):
                if json.loads(core.read(name)) != read(RES/name):
                    raise ValueError("Binary and sources differ at "+name)
        if f"Implementation-Version: {VERSION}".encode() not in jar.read("META-INF/MANIFEST.MF"):
            raise ValueError("Wrong LayerPort version")
    binary_hash = digest(binary)
    for name in (LIB, "server/"+LOADER):
        add(name,"embedded",binary.stat().st_size,binary_hash)
    with tempfile.TemporaryDirectory() as stage:
        for side,folder in (("client",".minecraft"),("server","server")):
            extra=[] if expedition else ["--neo-api","auto","--portable"]
            subprocess.run(["java", "-Dfile.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-jar", str(binary),
                            "install-"+side, "--target",target,*extra,"--offline","--dir",folder], cwd=stage,check=True)
            for path in sorted((Path(stage)/folder).rglob("*")):
                if path.is_file():
                    name = path.relative_to(stage).as_posix()
                    if name in plan:
                        checked(path,binary_hash)
                    elif expedition and name=="server/start-layerport.cmd":
                        generated(name,text('@echo off\nsetlocal DisableDelayedExpansion\ncd /d "%~dp0" || exit /b 1\n'
                            '"..\\runtime\\25\\bin\\java.exe" -Xms384m -Xmx2640m --enable-native-access=ALL-UNNAMED '
                            '-Dfile.encoding=UTF-8 -Dlayerport.offline=true "-Dlayerport.cache=..\\cache" '
                            '-jar '+LOADER+' server --target '+target+' -- nogui\n'
                            'if errorlevel 1 (\n  if /i not "%~1"=="--no-pause" pause\n  exit /b 1\n)\n'))
                    elif expedition and name.endswith(".json") and name.startswith(home+"/"):
                        profile=read(path)
                        if profile["id"]!=identifier or profile["inheritsFrom"]!=target: raise ValueError(profile)
                        profile["arguments"]["jvm"]=["-Dlayerport.cache=../../../cache","-Dlayerport.offline=true"]
                        generated(name,(json.dumps(profile,indent=2)+"\n").encode())
                    else:
                        generated(name, path.read_bytes())

    runtime = read(HERE/"platform.lock.json")
    for v in ("21","25"):
        info=runtime[v]
        filename=info["filename"]
        path="cache/downloads/"+filename
        upstream(path,"java/"+filename,info)
        with zipfile.ZipFile(input_file(path,"java/"+filename)) as z:
            for item in z.infolist():
                if item.is_dir():
                    continue
                prefix = filename[:-4]+"/"
                if not item.filename.startswith(prefix):
                    raise ValueError(item.filename)
                with z.open(item) as data:
                    sha = hashlib.file_digest(data,"sha256").hexdigest()
                add("runtime/"+v+"/"+item.filename[len(prefix):],"member",item.file_size,
                    sha,archive=path,entry=item.filename)
    launcher=runtime["hmcl"]
    upstream(launcher["filename"],"launchers/"+launcher["filename"],launcher)

    cases=read(ROOT/"tests/cases.json")
    mods=read(ROOT/"tests/mods.lock.json")
    if cases[package]["target"]!=target: raise ValueError(package)
    common=cases[package]["mods"]
    renderer={"26.4":set(),"26.1.2":{"sodium612","iris612"},"1.21.1":{"sodiumI","irisN"}}[target]
    ids=cases[package+"-client"]["mods"] if renderer else common
    if (len(set(ids))!=len(ids) or len(set(common))!=len(common) or not set(common)<=set(ids) or
            set(ids)-set(common)!=renderer or (renderer and cases[package+"-client"]["target"]!=target)):
        raise ValueError("Recheck client-only and server-only dependencies")
    packmods=[]
    for key in ids:
        item=mods[key]
        source="mods/"+item["filename"]
        clientpath=home+"/"+source
        upstream(clientpath,source,item)
        if key in common:
            add("server/"+source,"copy",item["size"],item["sha256"],source=clientpath)
        packmods.append({**item,"server":key in common})
    modlist=json.dumps(packmods,ensure_ascii=False,indent=2)+"\n"
    generated("mods.lock.json",modlist.encode("utf-8"))
    if expedition:
        from expedition import make_guide
        generated("0-探索手册.html",text(make_guide(target,VERSION,ids,mods,common)))
    else:
        from packguide import make_guide
        generated("0-工坊手册.html",text(make_guide(HERE,VERSION,ids,common,mods)))

    games=read(RES/"games.json")
    game=games[target]
    upstream(base_version+".json","game/"+target+"/version.json",
             dict(url=game["manifest"],sha1=game["manifest"].split("/")[-2]))
    info=read(input_file(base_version+".json","game/"+target+"/version.json"))
    for v in (("1.18.2","1.19.2","1.20.1","1.21.1",target) if expedition else ("1.18.2","1.19.2","1.20.1",target)):
        for name, entry in games[v]["files"].items():
            if v!=target and name not in ("client_mappings.txt","mcp.zip"):
                continue
            src=f"game/{v}/{name}"
            upstream(base_version+".jar" if name=="client.jar" else "cache/"+src,src,entry)
            if expedition and name=="client.jar":
                # Named 26.x access rules consult both sides even on the dedicated server.
                add("cache/"+src,"copy",entry["size"],entry["sha256"],source=base_version+".jar")
    if expedition:
        for entry in read(RES/"runtime-libraries.json").values():
            path="libraries/"+entry["file"]
            upstream("cache/"+path,path,entry)
    classpath = [LIB,base_version+".jar"]
    for lib in info["libraries"]:
        art=lib.get("downloads",{}).get("artifact")
        if not art or not client.allowed(lib):
            continue
        if ":natives-" in lib["name"] and not lib["name"].endswith(client.native_suffix()):
            continue
        dest=".minecraft/libraries/"+art["path"]
        upstream(dest,"client-libs/"+art["path"],art)
        classpath.append(dest)
    index=info["assetIndex"]
    src = "indexes/"+index["id"]+".json"
    upstream(".minecraft/assets/"+src,"test-assets/"+src,index)
    assets = read(input_file(".minecraft/assets/"+src,"test-assets/"+src))
    for obj in assets["objects"].values():
        sha=obj["hash"]
        rel=sha[:2]+"/"+sha
        dest=".minecraft/assets/objects/"+rel
        if dest not in plan:
            upstream(dest,"test-assets/objects/"+rel,
                     dict(url="https://resources.download.minecraft.net/"+rel,sha1=sha,size=obj["size"]))
    for side in (() if expedition else ("","-client")):
        entries=read(RES/"neo-api-1.21.1.json")
        if side:
            entries.update(read(RES/"neo-client-1.21.1.json")["overrides"])
        for entry in entries.values():
            src="profiles/neo-21.1.268"+side+"/"+entry["file"]
            file=input_file("cache/"+src,src)
            checked(file,entry["sha256"])
            add("cache/"+src,"profile",file.stat().st_size,entry["sha256"],source=src)

    # Working directory is the isolated instance. Java @files keep even long classpaths
    # below cmd.exe's command length limit and make the installed folder movable.
    cp=";".join("../../../"+path for path in classpath)
    args=["-Xms384m","-Xmx3072m","-Dfile.encoding=UTF-8","-Dlayerport.offline=true",
          "-Dorg.lwjgl.system.SharedLibraryExtractPath=natives","-cp",cp,
          "io.layerport.boot.Boot","--layerportNeoApi","--layerportPortable",
          "--layerportTarget",TARGET,"--version",TARGET,"--gameDir",".",
          "--assetsDir","../../assets","--assetIndex",index["id"],
          "--demo","--disableMultiplayer","--disableChat","--username","Player",
          "--userType","legacy","--accessToken","","--width","1068","--height","600"]
    if expedition:
        args=["-Xms384m","-Xmx2500m","-XX:StackShadowPages=32","--enable-native-access=ALL-UNNAMED",
              "--add-exports","java.base/jdk.internal.misc=ALL-UNNAMED","-Dfile.encoding=UTF-8",
              "-Dlayerport.cache=../../../cache","-Dlayerport.offline=true",
              "-Dorg.lwjgl.system.SharedLibraryExtractPath=natives/lwjgl","-Djava.library.path=natives/java",
              "-Djna.tmpdir=natives/jna","-Dio.netty.native.workdir=natives/netty","-cp",cp,
              "io.layerport.boot.Boot","--layerportTarget",target,"--version",target,"--gameDir",".",
              "--assetsDir","../../assets","--assetIndex",index["id"],"--demo","--offlineDeveloperMode",
              "--disableMultiplayer","--disableChat","--username","Player","--accessToken","","--width","1068","--height","600"]
    generated(home+"/demo.args",text("".join('"'+a+'"\n' for a in args)))
    bat='@echo off\nsetlocal DisableDelayedExpansion\ncd /d "%~dp0" || exit /b 1\n'
    generated("1-HMCL.cmd",text(bat+'set "JAVA_HOME=%CD%\\runtime\\21"\nset "PATH=%JAVA_HOME%\\bin;%PATH%"\n'
                +'start "" "%JAVA_HOME%\\bin\\javaw.exe" -jar "'+launcher["filename"]+'"\n'))
    vm="25" if expedition else "21"
    generated("2-Demo.cmd",text(bat+'cd /d "'+home.replace("/","\\")+'" || exit /b 1\n'
              +'"..\\..\\..\\runtime\\'+vm+'\\bin\\java.exe" @demo.args\nif errorlevel 1 (\n  if /i not "%~1"=="--no-pause" pause\n  exit /b 1\n)\n'))
    generated("3-Server.cmd",text(bat+'if /i "%~1"=="--no-pause" (\n  call "server\\start-layerport.cmd" --no-pause\n) else (\n  call "server\\start-layerport.cmd"\n)\nexit /b %errorlevel%\n'))
    if expedition:
        with zipfile.ZipFile(input_file(base_version+".jar","game/"+target+"/client.jar")) as z:
            world_version=json.loads(z.read("version.json"))["world_version"]
        options=f'version:{world_version}\nlang:zh_cn\nrenderDistance:5\npreferredGraphicsBackend:"opengl"\n'
    else:
        options="version:3955\nlang:zh_cn\nrenderDistance:6\n"
    generated(home+"/options.txt",text(options+"simulationDistance:5\nmaxFps:60\nonboardAccessibility:false\n"),True)
    generated("server/server.properties",text("server-ip=127.0.0.1\nonline-mode=true\n"
              "server-port=25565\nenable-rcon=false\nenable-query=false\nmotd="+("Expedition" if expedition else "Gearwork")+" - LayerPort\n"
              "view-distance=6\nsimulation-distance=5\nuse-native-transport=false\n"),True)
    guide=(HERE/("Expedition.txt" if expedition else "Guide.txt")).read_text(encoding="utf-8")
    guide=guide.replace("@ID@",identifier).replace("@CLIENT@",str(len(ids))).replace("@SERVER@",str(len(common)))
    guide=guide.replace("@VERSION@",VERSION)
    if target=="26.1.2":
        guide+="\n客户端额外加载 Sodium 与 Iris。未附带光影包。独立服务端不加载渲染模组。\n"
        guide+="酒馆 4.4.4 原包缺少流浪商人奖励函数。旧结构的个别装饰池可能缺失，详见探索手册。\n"
    generated("0-使用说明.txt",b"\xef\xbb\xbf"+text(guide))
    generated("Gearwork.json",(json.dumps(dict(pack=package,id=identifier,target=target,
              loader_sha256=binary_hash,client=len(ids),server=len(common)),indent=2)+"\n").encode())
    return dict(id=identifier, pack=package,version=VERSION,loader=LIB,clientJar=base_version+".jar",
                client=len(ids),server=len(common),files=list(plan.values()))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    mode=parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--cache",type=Path,help="Local verified game, runtimes, API profiles, assets and mod cache")
    mode.add_argument("--instance",type=Path,help="Reconstruct from the catalogued game inputs of a completed Gearwork install")
    parser.add_argument("--check",action="store_true",help="Validate the input catalog and existing instance fingerprint, without building an EXE")
    parser.add_argument("--loader",type=Path,default=ROOT/"dist"/LOADER)
    parser.add_argument("--expedition",choices=["26.4","26.1.2"])
    parser.add_argument("--jar",action="store_true",help="Build a Java 8+ setup JAR with the same locked instance")
    parser.add_argument("--out",type=Path)
    a=parser.parse_args()
    binary=a.loader.resolve()
    seed=(a.instance or a.cache).resolve()
    data=catalog(seed,binary,instance=bool(a.instance),expedition=a.expedition)
    payload=json.dumps(data,ensure_ascii=False,separators=(",",":")).encode()
    fingerprint=hashlib.sha256(payload).hexdigest()
    print(len(data["files"]),"files",sum(i["size"] for i in data["files"]),"bytes")
    print("Catalog SHA-256",fingerprint)
    if a.check:
        if a.instance and (seed/".gearwork-install").read_text(encoding="ascii")!=fingerprint:
            raise ValueError("The installed catalog does not match these sources and loader")
        return
    stem=("Expedition-"+a.expedition if a.expedition else "Gearwork"+str(data["client"]))
    if a.jar:
        import setup_jar
        setup_jar.build(payload,binary,(a.out or ROOT/"dist"/(stem+"-Setup.jar")).resolve())
        return
    packed=gzip.compress(payload,mtime=0)
    out=(a.out or ROOT/"dist"/(stem+"-Setup.exe")).resolve()
    out.parent.mkdir(parents=True,exist_ok=True)
    compiler=Path(os.environ["WINDIR"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    refs=("System.Web.Extensions","System.IO.Compression","System.IO.Compression.FileSystem",
          "System.Windows.Forms","System.Drawing")
    with tempfile.TemporaryDirectory() as temp:
        (Path(temp)/"catalog.gz").write_bytes(packed)
        shutil.copyfile(binary,Path(temp)/"loader.jar")
        subprocess.run([str(compiler),"/nologo","/optimize+","/define:ICON_WRITER","/codepage:65001",
                        "/r:System.Drawing.dll","/out:IconWriter.exe",str(HERE/"Brand.cs")],cwd=temp,check=True)
        subprocess.run([str(Path(temp)/"IconWriter.exe"),"gearwork.ico"],cwd=temp,check=True)
        subprocess.run([str(compiler),"/nologo","/optimize+","/target:winexe","/platform:x64",
                        "/utf8output","/codepage:65001","/resource:catalog.gz,catalog","/win32icon:gearwork.ico",
                        "/resource:loader.jar,loader","/out:Gearwork-Setup.exe","/win32manifest:"+str(HERE/"app.manifest"),
                        *["/r:"+ref+".dll" for ref in refs],*map(str,sorted(HERE.glob("*.cs")))],
                       cwd=temp,check=True)
        shutil.copyfile(Path(temp)/"Gearwork-Setup.exe",out)
    sha=digest(out)
    out.with_suffix(".exe.sha256").write_text(f"{sha}  {out.name}\n",encoding="ascii")
    print(sha,out)


if __name__=="__main__":
    main()
