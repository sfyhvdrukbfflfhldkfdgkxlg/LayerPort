"""Verify the Gearwork 39 Windows delivery against online and offline installations and the archived game runs."""
import argparse
import base64
import hashlib
import io
import json
from pathlib import Path
import re
import stat
import sys
import zipfile

import evidence
import receipt
from receipt import read, require, sha


ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/"docs/installation-39.json"
PACK="gearwork-39"
VERSION="0.1.0-alpha.6"
STEM="Gearwork39-Setup"


def fingerprint(listing):
    body=json.dumps(listing,sort_keys=True,separators=(",",":")).encode("ascii")
    return dict(files=len(listing),manifest_sha256=hashlib.sha256(body).hexdigest())


def api_files(jar,catalog):
    """List the files created only when locally assembling both NeoForge profiles."""
    with zipfile.ZipFile(jar) as setup, zipfile.ZipFile(io.BytesIO(setup.read("setup/loader.jar"))) as loader, \
            zipfile.ZipFile(io.BytesIO(loader.read("lib/layerport-core.jar"))) as core:
        tools=json.loads(core.read("neo-tools-1.21.1.json"))
        client=json.loads(core.read("neo-client-1.21.1.json"))
    inputs,derived,logs={},{},set()
    for side in ("server","client"):
        folder="cache/profiles/neo-21.1.268"+("-client" if side=="client" else "")+"/"
        for row in tools["dependencies"]+(client["dependencies"] if side=="client" else []):
            name=folder+row["file"]
            expected=[row["size"],row["sha256"]]
            if name in catalog:
                require(catalog[name]==expected,"Inconsistent API input "+name)
            else:
                inputs[name]=expected
        # NeoSetup copies these from the installation and the pinned installer.
        mc=folder+"libraries/net/minecraft/"+side+"/1.21.1-20240808.144430/"+side+"-1.21.1-20240808.144430-"
        derived[mc+"mappings.txt"]="cache/game/1.21.1/"+side+"_mappings.txt"
        derived[mc+"unpacked.jar"]=(".minecraft/versions/1.21.1/1.21.1.jar" if side=="client"
                                     else "cache/bundler/versions/1.21.1/server-1.21.1.jar")
        derived[folder+"tools/"+side+".lzma"]=(folder+"installer.jar","data/"+side+".lzma")
        for suffix in ("slim.jar","slim.jar.cache","extra.jar.cache"):
            derived[mc+suffix]=None
        for task in tools["tasks"][:2]:
            args=task["args"]
            derived[folder+args[args.index("--output")+1]]=None
        logs.update(folder+f"processor-{i}.log" for i in range(1,len(tools["tasks"])+1))
    require((len(inputs),len(derived),len(logs))==(46,16,10),"Unexpected API build plan")
    return inputs,derived,logs


def check_api_build(root,listing,inputs,derived,logs):
    """Compare deterministic files separately from the ten processor logs."""
    extras=set(inputs)|set(derived)|logs
    require(all(name in listing and listing[name][0]>0 for name in extras),"Incomplete API build")
    for name,expected in inputs.items():
        require(listing[name]==expected,"Different API tool "+name)
    for name,source in derived.items():
        if isinstance(source,tuple):
            with zipfile.ZipFile(root/source[0]) as installer:
                blob=installer.read(source[1])
            require(listing[name]==[len(blob),hashlib.sha256(blob).hexdigest()],"Incorrect patch "+name)
        elif source:
            require(listing[name]==listing.get(source),"Incorrect copy "+name)
    return dict(inputs=fingerprint({k:listing[k] for k in inputs}),
                intermediates=fingerprint({k:listing[k] for k in derived}),
                logs=fingerprint({k:listing[k] for k in logs}),
                full=fingerprint(listing))


def inventory(root,jar,*,online=False):
    """Check all catalog entries (even initial settings) and fingerprint the extra generated runtime files."""
    require(not root.is_symlink() and not getattr(root.lstat(),"st_file_attributes",0)&stat.FILE_ATTRIBUTE_REPARSE_POINT,
            "Linked instance")
    root=root.resolve(strict=True)
    with zipfile.ZipFile(jar) as archive:
        raw=archive.read("setup/catalog.json")
    plan=json.loads(raw)
    require(plan["pack"]==PACK and plan["version"]==VERSION and
            (root/".gearwork-install").read_bytes()==hashlib.sha256(raw).hexdigest().encode("ascii"),
            "Instance was installed from another plan")
    catalog={entry["path"]:[entry["size"],entry["sha"]] for entry in plan["files"]}
    inputs,derived,logs=api_files(jar,catalog) if online else ({},{},set())
    extras=set(inputs)|set(derived)|logs
    listing={}
    for path in root.rglob("*"):
        info=path.lstat()
        require(not path.is_symlink() and not getattr(info,"st_file_attributes",0)&stat.FILE_ATTRIBUTE_REPARSE_POINT,
                "Unexpected link in installed directory")
        if path.is_dir():
            continue
        require(path.is_file(),"Expected a regular file")
        name=path.relative_to(root).as_posix()
        if name not in catalog and name not in extras:
            require(name==".gearwork-install" or re.fullmatch(
                r"cache/(?:bundler/.+\.jar|profiles/neo-21\.1\.268(?:-client)?/build\.lock|runtime/[a-f0-9]{64}\.jar)",
                name),"Unexpected non-package data "+name)
        listing[name]=[info.st_size,sha(path)]
    for name,expected in catalog.items():
        require(listing.get(name)==expected,"Installation differs at "+name)
    if online:
        build=check_api_build(root,listing,inputs,derived,logs)
        return fingerprint({k:v for k,v in listing.items() if k not in extras}),build
    return fingerprint(listing)


def snapshot(root,jar,out):
    result=inventory(root,jar)
    with out.open("xb") as file:
        file.write((json.dumps(result,sort_keys=True)+"\n").encode("ascii"))
    print("Verified clean installation",result,flush=True)


def processor_logs(root):
    """Keep raw digests and compare complete lines without exposing absolute QA paths."""
    prefixes={str(root),root.as_posix(),str(root).replace("\\","\\\\"),root.as_uri()}
    result={}
    for side in ("","-client"):
        for step in range(1,6):
            name=f"cache/profiles/neo-21.1.268{side}/processor-{step}.log"
            raw=(root/name).read_bytes()
            content=raw
            for prefix in sorted(prefixes,key=len,reverse=True):
                content=content.replace(prefix.encode("utf-8"),b"<instance>")
            lines=content.splitlines()
            require(lines,"Empty API processor log")
            result[name]=dict(size=len(raw),sha256=hashlib.sha256(raw).hexdigest(),
                              relative_sha256=hashlib.sha256(content).hexdigest(),lines=len(lines),
                              sorted_sha256=hashlib.sha256(b"\n".join(sorted(lines))).hexdigest())
    return result


def compare_logs(downloads):
    sets={}
    for fmt in ("exe","jar"):
        details=downloads[fmt].get("processor_logs",{})
        listing={name:[item["size"],item["sha256"]] for name,item in details.items()}
        require(fingerprint(listing)==downloads[fmt]["build"]["logs"],"Changed API processor logs")
        for item in details.values():
            require(item["lines"]>0 and all(evidence.HASH.fullmatch(item[key]) for key in
                    ("sha256","relative_sha256","sorted_sha256")),"Incomplete processor log digest")
        sets[fmt]=details
    require(sets["exe"].keys()==sets["jar"].keys(),"Missing API processor log")
    for name,a in sets["exe"].items():
        b=sets["jar"][name]
        require(a["lines"]==b["lines"] and a["sorted_sha256"]==b["sorted_sha256"],
                "Different API processor output "+name)


def verify_guide(plan):
    """Check the offline guide and mod list that a player receives against the locked releases."""
    files={row["path"]:row for row in plan["files"]}
    require(len({name.casefold() for name in files})==len(plan["files"]),"Overlapping Windows paths")
    local={}
    for name,row in files.items():
        if row["kind"] in {"fixed","initial"}:
            content=base64.b64decode(row["data"],validate=True)
            require(len(content)==row["size"] and hashlib.sha256(content).hexdigest()==row["sha"],
                    "Bad bundled settings or text "+name)
            local[name]=content.decode("utf-8-sig")
    guide=local["0-工坊手册.html"]
    manual=local["0-使用说明.txt"]
    require(VERSION in guide and plan["id"] in manual and "0-使用说明.txt" in guide,
            "Incorrect guide version or instructions")
    mods=json.loads(local["mods.lock.json"])
    cases=read(ROOT/"tests/cases.json")
    server=set(cases[PACK]["mods"])
    expected={evidence.LOCK[key]["filename"]:(evidence.LOCK[key],key in server)
              for key in cases[PACK+"-client"]["mods"]}
    require(len(mods)==len(expected) and {row["filename"] for row in mods}==set(expected),
            "Wrong list of installed mods")
    links=set(re.findall(r'href="(https://modrinth\.com/[^"]+)"',guide))
    releases=set()
    fields=("name","slug","project_id","version","release","game_versions","loaders",
            "license","filename","url","sha256","sha512","size")
    for row in mods:
        locked,on_server=expected[row["filename"]]
        require(row["server"] is on_server and all(row[k]==locked[k] for k in fields),
                "Incorrect mod metadata or side "+row["filename"])
        releases.add("https://modrinth.com/project/"+locked["project_id"]+"/version/"+locked["release"])
    require(links==releases,"Offline guide links differ from installed releases")
    props=set(local["server/server.properties"].splitlines())
    require({"server-ip=127.0.0.1","online-mode=true","enable-rcon=false","enable-query=false"}<=props,
            "Unexpected server defaults")
    require(not any("eula=true" in text.lower() for name,text in local.items() if name.endswith((".cmd",".sh"))),
            "Unexpected EULA setting in launcher")


def verify_installers(folder,data):
    """Compare both installers without executing either of them."""
    import expedition_receipt
    expedition_receipt.verify_installers(folder,data,setup=STEM,pack=PACK)
    sys.path.insert(0,str(ROOT/"installer"))
    try:
        from setup_jar import embedded_catalog
    finally:
        sys.path.pop(0)
    binary=(folder/(STEM+".exe")).read_bytes()
    windows_version=VERSION.replace("-alpha.",".")
    identity=re.findall(rb'<assemblyIdentity\s+name="LayerPort\.Gearwork"\s+version="([^"]+)"',binary)
    require(identity==[windows_version.encode("ascii")],"Incorrect Windows assembly identity")
    require(("FileVersion\0\0"+windows_version+"\0").encode("utf-16le") in binary or
            ("FileVersion\0"+windows_version+"\0").encode("utf-16le") in binary,"Incorrect Windows file version")
    with zipfile.ZipFile(folder/(STEM+".jar")) as archive:
        raw=archive.read("setup/catalog.json")
        loader=archive.read("setup/loader.jar")
        require(("Implementation-Version: "+VERSION) in archive.read("META-INF/MANIFEST.MF").decode().splitlines(),
                "Incorrect Java installer version")
        require(not any(n.lower().endswith(".exe") for n in archive.namelist()),"Nested EXE in installer")
    require(raw==embedded_catalog(binary) and loader in binary,"EXE and JAR payloads differ")
    plan=json.loads(raw)
    verify_guide(plan)
    paths={plan["loader"],"server/layerport-"+VERSION+".jar"}
    embedded=[r for r in plan["files"] if r["kind"]=="embedded"]
    require(plan["version"]==VERSION and {r["path"] for r in embedded}==paths and
            all(r["size"]==len(loader) and r["sha"]==data["instance"]["loader_sha256"] for r in embedded),
            "Wrong embedded game loaders")
    require(not any({"eula.txt","world","saves","accounts.json","hmcl.json"} & set(Path(r["path"]).parts)
                    for r in plan["files"]),"Personal data in installation plan")


def verify_runtimes(data,folder=None):
    """Tie the four Java smoke tests to this catalog and a single setup JAR."""
    runtimes=data.get("java_installer",{})
    require(set(runtimes)=={"8","17","21","25"},"Incomplete Java installer matrix")
    meta=data["instance"]
    desc=(f'{meta["pack"]} {meta["id"]} {data["catalog_sha256"]} client={meta["client"]} '
          f'server={meta["server"]} files={data["files"]} bytes={data["bytes"]}\n')
    for major,run in runtimes.items():
        match=re.match(r"(?:1\.)?(\d+)(?:\.|$)",run["release"])
        require(match and match[1]==major and run["sha256"]==data["jar_sha256"],"Wrong Java test build")
        info,check=run["tests"]
        require([info["action"],check["action"]]==["--info","--verify"] and
                info["log_sha256"]==hashlib.sha256(desc.encode("utf-8")).hexdigest(),
                "Wrong Java installer description")
        for test in (info,check):
            require(test["exit"]==0 and evidence.HASH.fullmatch(test["log_sha256"]),"Failed Java installer check")
            if folder:
                log=folder/("java"+major+test["action"][1:]+".log")
                require(sha(log)==test["log_sha256"],"Changed installer runtime log")
                if test is check:
                    require(re.search(r"(?m)^\s*100%\s+校验通过\b",log.read_text(encoding="utf-8")),
                            "Missing Java verification output")


def verify(data):
    meta=data["instance"]
    require(meta["id"]=="1.21.1-LayerPort-"+VERSION+"-API121" and
            (meta["pack"],meta["client"],meta["server"])==(PACK,39,37),"Wrong Gearwork profile")
    require(data["exe_sha256"]==data["setup_sha256"] and
            re.fullmatch("[a-f0-9]{64}",data["jar_sha256"]) and data["jar_sha256"]!=data["exe_sha256"],
            "Wrong installer identities")
    require(data["source"]=="offline" and data["verified"]==["jar","exe"] and
            data["rejected"]==["overwrite","extra-mod","altered-demo-args"],"Incomplete cross-format checks")
    require(data.get("copy_verified")==["exe","jar"],"Offline EXE copy was not cross-checked")
    verify_runtimes(data)
    measured={key:data[key] for key in ("instance","jar_sha256","exe_sha256","catalog_sha256","files",
                                        "bytes","source","verified","rejected")}
    report=(json.dumps(measured,indent=2,sort_keys=True)+"\n").encode("utf-8")
    require(hashlib.sha256(report).hexdigest()==data["format_result_sha256"],"Changed format test result")
    require([call.get("diagnostic") for call in data["copy"]["calls"]]==
            [None,None,"已有安装完成的实例","清单外的模组","demo.args",None],"Wrong EXE rejection reasons")
    clean=data["clean"]
    require(clean["jar"]==clean["exe"] and clean["jar"]["files"]>data["files"] and
            re.fullmatch("[a-f0-9]{64}",clean["jar"]["manifest_sha256"]),"Clean installations differ")
    require(set(data.get("downloads",{}))=={"exe","jar"},"Incomplete online installation tests")
    for fmt,download in data["downloads"].items():
        verify_download(data,download,fmt)
    compare_logs(data["downloads"])
    for group in ("inputs","intermediates"):
        require(data["downloads"]["exe"]["build"][group]==data["downloads"]["jar"]["build"][group],
                "Online API builds differ in "+group)
    guards=data.get("guards",{})
    for key in ("catalog_sha256","exe_sha256","jar_sha256"):
        require(guards.get(key)==data[key],"Wrong installation guard build for "+key)
    require(guards.get("loader_sha256")==meta["loader_sha256"],"Wrong installation guard loader")
    base={"nonempty":"安装目录非空","incomplete-source":"离线来源缺少"}
    require(guards.get("rejected")=={
        "jar":{**base,"missing-source":"--source DIR","same-directory":"两个独立的来源和目标目录",
               "wrong-catalog":"安装清单与当前安装器不匹配"},
        "exe":{**base,"missing-source":"离线来源缺少","same-directory":"为新实例选择独立目录",
               "wrong-catalog":"安装版本不同"}},"Missing or incorrect guard diagnostics")
    probes={"setup-demo-press-39":"client-demo-live","setup-dedicated-39":"gearwork.probe",
            "gearwork-39-tests":"create_suite.probe","gearwork-39-protocol":"create_suite.packets",
            "carpet-moonlight-39":"fabric_rules.probe","chunky-tickets-39":"chunky.probe",
            "carpet-rules-39":"fabric_rules.probe","hour-39":"endurance.pack"}
    for name,probe in probes.items():
        record=read(ROOT/"docs/observations"/(name+".json"))
        require(record["id"]==name and record["loader_sha256"]==meta["loader_sha256"] and
                record["target"]=="1.21.1" and record["runtime"]=="layerport121" and
                record.get("java_release") and record.get("probe",record.get("kind"))==probe and
                record["status"]==("verified-live" if name=="setup-demo-press-39" else "passed"),
                "Wrong release evidence "+name)
        if probe=="fabric_rules.probe":
            keys=["c21","moon21","supp21"] if name=="carpet-moonlight-39" else ["c21"]
            require(len(record["runs"])==2 and sorted(i["key"] for i in record["inputs"])==keys,
                    "Wrong piston test")
        if name=="chunky-tickets-39":
            require(len(record["runs"])==2 and
                    [i["key"] for i in record["inputs"]]==["chunk26"],"Wrong Chunky test")
        if probe in ("gearwork.probe","chunky.probe"):
            require("pregen-disk" in record["observations"],"Missing chunk save check")
        evidence.validate(record)
    receipt.verify(data)


def verify_download(data,download,fmt):
    other="exe" if fmt=="jar" else "jar"
    require(evidence.HASH.fullmatch(download.get("install_log_sha256","")),"Missing download log")
    require(download["source"]=="download" and download["installed_by"]==fmt and
            download["verified"]==[fmt,other] and download["clean"]==data["clean"]["jar"],
            "Online and offline installations differ")
    for key in ("instance","catalog_sha256","exe_sha256","jar_sha256"):
        require(download[key]==data[key],"Wrong download build for "+key)
    build=download.get("build",{})
    for group,count in (("inputs",46),("intermediates",16),("logs",10),("full",download["clean"]["files"]+72)):
        record=build.get(group,{})
        require(record.get("files")==count and evidence.HASH.fullmatch(record.get("manifest_sha256","")),
                "Incomplete API build measurement "+group)


def collect(folder,formats,copy,online_exe,online_jar,guards):
    import server
    import setup_formats
    jar=folder/(STEM+".jar")
    data=read(formats/"format-result.json")
    verify_installers(folder,data)
    data["java_installer"]=read(formats/"runtimes/report.json")
    verify_runtimes(data,formats/"runtimes")
    source=copy/"复用测试 Copy"
    measured=receipt.collect(folder/(STEM+".exe"),source,formats/"profile/verified.json",copy/"copy.json")
    command=[server.vm("1.21.1"),"-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-jar",jar]
    verified=setup_formats.run(command,"--verify",source)
    require(re.search(r"(?m)^\s*100%\s+校验通过\b",verified),"JAR did not verify the offline EXE copy")
    data["copy_verified"]=["exe","jar"]
    print("Verified offline EXE copy with both installers",flush=True)
    for key in ("instance","catalog_sha256","files","bytes"):
        require(data[key]==measured[key],"Installed profiles disagree on "+key)
    data.update(measured)
    result=(formats/"format-result.json").read_bytes().replace(b"\r\n",b"\n")
    data["format_result_sha256"]=hashlib.sha256(result).hexdigest()
    data["clean"]={"jar":read(formats/"clean.json"),"exe":inventory(source,jar)}
    data["guards"]=read(guards/"guards.json")
    require(online_exe!=online_jar,"Separate online installations required")
    data["downloads"]={}
    for fmt,online in (("exe",online_exe),("jar",online_jar)):
        download=read(online/"report.json")
        verify_download(data,download,fmt)
        require(sha(online/"install.log")==download["install_log_sha256"],"Changed installation log")
        require(inventory(online/"Gearwork39",jar,online=True)==(download["clean"],download["build"]),
                "Changed online installation")
        download["processor_logs"]=processor_logs(online/"Gearwork39")
        data["downloads"][fmt]=download
        print("Rechecked download and API build for",fmt,flush=True)
    verify(data)
    return data


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--installers",type=Path)
    cli.add_argument("--formats",type=Path)
    cli.add_argument("--copy",type=Path)
    cli.add_argument("--online-exe",type=Path,help="Online EXE lab created by setup_formats.py --download-exe")
    cli.add_argument("--online-jar",type=Path,help="Online JAR lab created by setup_formats.py --download-jar")
    cli.add_argument("--guards",type=Path,help="Rejected installs from setup_formats.py --guards")
    cli.add_argument("--snapshot",type=Path,help="Clean JAR installation, before HMCL or gameplay")
    args=cli.parse_args()
    if args.snapshot:
        if not args.installers or not args.formats or args.copy or args.online_exe or args.online_jar or args.guards:
            cli.error("Supply --installers and --formats with --snapshot")
        snapshot(args.snapshot,args.installers/(STEM+".jar"),args.formats/"clean.json")
    elif args.formats or args.copy or args.online_exe or args.online_jar or args.guards:
        labs=(args.installers,args.formats,args.copy,args.online_exe,args.online_jar,args.guards)
        if not all(labs):
            cli.error("Supply --installers, --formats, --copy, --online-exe, --online-jar and --guards together")
        data=collect(*(lab.resolve() for lab in labs))
        OUT.write_bytes((json.dumps(data,indent=2,sort_keys=True,ensure_ascii=False)+"\n").encode("utf-8"))
    else:
        data=read(OUT)
        verify(data)
        if args.installers:
            verify_installers(args.installers,data)
