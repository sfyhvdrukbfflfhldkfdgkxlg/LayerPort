"""Verify independent Windows installers against a fresh disposable copy, without starting the game."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile


def decode(message):
    try:
        return message.decode("utf-8").strip()
    except UnicodeDecodeError:
        return message.decode("gb18030","replace").strip()


def run(cmd, *args, expected_error=None):
    raw=subprocess.run([*cmd,*args],stdout=subprocess.PIPE,stderr=subprocess.PIPE,stdin=subprocess.DEVNULL)
    output,diagnostic=decode(raw.stdout),decode(raw.stderr)
    log="\n".join([output,diagnostic]).strip()
    if expected_error is None:
        if raw.returncode:
            raise RuntimeError(log[-580:])
        if diagnostic:
            print(diagnostic,file=sys.stderr)
    elif not raw.returncode or expected_error not in log:
        raise AssertionError((expected_error,raw.returncode,log[-580:]))
    # A launcher may print e.g. JAVA_TOOL_OPTIONS to stderr before reporting the catalog on stdout.
    return output


def check_guards(lab,jar,exe,catalog_sha):
    """Exercise refused installs with no network and only QA-owned files."""
    empty=lab/"空来源"
    empty.mkdir()
    report={}
    for fmt,cmd in (("jar",jar),("exe",exe)):
        results={}
        def reject(name,root,source,reason):
            run(cmd,"--install",root,"--offline",*(["--source",source] if source else []),
                expected_error=reason)
            if (root/"Gearwork.json").exists():
                raise AssertionError("An incomplete installation was marked ready")
            results[name]=reason
        occupied=lab/(fmt+" 非空")
        occupied.mkdir()
        preserve=occupied/"keep.txt"
        preserve.write_bytes(b"keep this file")
        reject("nonempty",occupied,empty,"安装目录非空")
        reject("same-directory",occupied,occupied,
               "两个独立的来源和目标目录" if fmt=="jar" else "为新实例选择独立目录")
        if list(occupied.iterdir())!=[preserve] or preserve.read_bytes()!=b"keep this file":
            raise AssertionError("Changed occupied directory")
        mismatched=lab/(fmt+" 旧版")
        mismatched.mkdir()
        marker=mismatched/".gearwork-install"
        marker.write_bytes(b"0"*64)
        reject("wrong-catalog",mismatched,empty,
               "安装清单与当前安装器不匹配" if fmt=="jar" else "安装版本不同")
        if list(mismatched.iterdir())!=[marker] or marker.read_bytes()!=b"0"*64:
            raise AssertionError("Changed unrelated installation")
        partial=lab/(fmt+" 未完成")
        reject("missing-source",partial,None,"--source DIR" if fmt=="jar" else "离线来源缺少")
        reject("incomplete-source",partial,empty,"离线来源缺少")
        if (partial/".gearwork-install").read_bytes()!=catalog_sha.encode("ascii") or any(empty.iterdir()):
            raise AssertionError("Invalid resume marker or input changed")
        print(fmt,"guard checks passed",sorted(results),flush=True)
        report[fmt]=results
    return report


def check_download(lab,fmt,jar,exe,install_log):
    """Verify one completed fresh download using both installer entry points."""
    import gearwork_receipt as gearwork
    root=lab/"Gearwork39"
    cmds={"exe":exe,"jar":jar}
    order=[fmt,"exe" if fmt=="jar" else "jar"]
    raw=install_log.read_bytes()
    if not re.search(r"(?m)^\s*100%\s+安装完成\b",decode(raw)):
        raise AssertionError("Missing online completion log")
    jar_file=Path(jar[-1])
    exe_file=Path(exe[0])
    with zipfile.ZipFile(jar_file) as archive:
        payload=archive.read("setup/catalog.json")
    for item in order:
        verified=run(cmds[item],"--verify",root)
        if not re.search(r"(?m)^\s*100%\s+校验通过\b",verified):
            raise AssertionError("Missing verification result from "+item)
        print("Verified download with",item,flush=True)
    clean,build=gearwork.inventory(root,jar_file,online=True)
    report=dict(source="download",installed_by=fmt,verified=order,install_log_sha256=hashlib.sha256(raw).hexdigest(),
                instance=gearwork.read(root/"Gearwork.json"),clean=clean,build=build,
                catalog_sha256=hashlib.sha256(payload).hexdigest(),
                exe_sha256=gearwork.sha(exe_file),jar_sha256=gearwork.sha(jar_file))
    plan=json.loads(payload)
    if report["instance"]["id"]!=plan["id"] or report["instance"]["pack"]!=gearwork.PACK:
        raise AssertionError("Unexpected installed profile")
    with (lab/"report.json").open("xb") as file:
        file.write((json.dumps(report,sort_keys=True,indent=2)+"\n").encode("ascii"))
    print("Downloaded via",fmt,"and verified both formats",clean,flush=True)


def check_runtimes(lab,jar,desc):
    """Exercise the installer under each Java major before the game modifies its QA copy."""
    import server
    root=lab/"测试 Install"
    meta=json.loads((lab/"format-result.json").read_bytes())
    identity=server.sha(jar)
    if (identity!=meta["jar_sha256"] or json.loads((root/"Gearwork.json").read_bytes())!=meta["instance"] or
            (lab/"clean.json").exists() or (root/"server/world").exists()):
        raise ValueError("Use the matching clean offline JAR fixture before running installed.py")
    folder=lab/"runtimes"
    folder.mkdir()
    report={}
    for target in ("1.12.2","1.20.1","1.21.1","26.4"):
        major=str(server.GAMES[target]["java"])
        java=server.vm(target)
        release=server.java_runtime(target,java)
        cmd=[java,"-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8","-jar",jar]
        calls=[]
        for action,extra in (("--info",[]),("--verify",[root])):
            raw=run(cmd,action,*extra)
            path=folder/("java"+major+action[1:]+".log")
            with path.open("xb") as f:
                f.write((raw+"\n").encode("utf-8"))
            if (action=="--info" and raw!=desc or
                    action=="--verify" and not re.search(r"(?m)^\s*100%\s+校验通过\b",raw)):
                raise ValueError("Unexpected installer result on "+release+" "+action)
            calls.append(dict(action=action,exit=0,log_sha256=server.sha(path)))
        report[major]=dict(release=release,sha256=identity,tests=calls)
        print("Verified JAR --info and --verify on Java",release,flush=True)
    with (folder/"report.json").open("xb") as out:
        out.write((json.dumps(report,indent=2,sort_keys=True)+"\n").encode("ascii"))


def check(args):
    with zipfile.ZipFile(args.jar) as archive:
        if any(s.lower().endswith(".exe") for s in archive.namelist()):
            raise ValueError("Unexpected embedded EXE")
        payload=archive.read("setup/catalog.json")
        catalog=json.loads(payload)
        loader=hashlib.sha256(archive.read("setup/loader.jar")).hexdigest()
    jar=[args.java,"-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8",
         "-jar",args.jar.resolve()]
    exe=[args.exe.resolve()]
    desc=run(jar,"--info")
    if run(exe,"--info")!=desc or hashlib.sha256(payload).hexdigest() not in desc:
        raise AssertionError("Catalog mismatch")
    print(desc,flush=True)
    if args.info_only:
        return
    if not args.lab:
        raise ValueError("Supply a new --lab, or use --info-only")
    lab=args.lab.resolve()
    if args.runtimes:
        return check_runtimes(lab,args.jar.resolve(),desc)
    lab.mkdir(parents=True,exist_ok=False)
    if args.guards:
        digest=hashlib.sha256(payload).hexdigest()
        report=dict(catalog_sha256=digest,loader_sha256=loader,
                    jar_sha256=hashlib.sha256(args.jar.read_bytes()).hexdigest(),
                    exe_sha256=hashlib.sha256(args.exe.read_bytes()).hexdigest(),
                    rejected=check_guards(lab,jar,exe,digest))
        (lab/"guards.json").write_bytes((json.dumps(report,sort_keys=True,indent=2,ensure_ascii=False)+"\n").encode("utf-8"))
        return
    if args.download:
        root=lab/"Gearwork39"
        cmds={"exe":exe,"jar":jar}
        with (lab/"install.log").open("xb") as log:
            subprocess.run([*cmds[args.download],"--install",root],stdout=log,stderr=subprocess.STDOUT,
                           stdin=subprocess.DEVNULL,check=True)
        check_download(lab,args.download,jar,exe,lab/"install.log")
        return
    root=lab/"测试 Install"
    source=["--source",args.source.resolve(),"--offline"] if args.source else []
    run(jar,"--install",root,*source)
    meta=json.loads((root/"Gearwork.json").read_bytes())
    version=root/".minecraft/versions"/meta["id"]
    if meta["loader_sha256"]!=loader or meta["id"]!=catalog["id"]:
        raise AssertionError("Unexpected installed loader")
    if any(p.exists() for p in (root/"server/eula.txt",root/"server/world",root/"hmcl.json",
                                root/"accounts.json",version/"saves")):
        raise AssertionError("Unexpected user files")
    for cmd in (jar,exe):
        run(cmd,"--verify",root)
    run(jar,"--install",root,*source,expected_error="已有完整实例")
    extra=root/"server/mods/extra-test-only.jar"
    with extra.open("xb") as out:
        out.write(b"unexpected archive")
    try:
        run(jar,"--verify",root,expected_error="清单之外的模组")
    finally:
        extra.rename(lab/"extra-test-only.txt")
    demo=version/"demo.args"
    original=demo.read_bytes()
    try:
        demo.write_bytes(original+b"changed")
        run(jar,"--verify",root,expected_error="demo.args")
    finally:
        demo.write_bytes(original)
    run(jar,"--verify",root)
    run(exe,"--verify",root)
    report={
        "instance":meta,
        "jar_sha256":hashlib.sha256(args.jar.read_bytes()).hexdigest(),
        "exe_sha256":hashlib.sha256(args.exe.read_bytes()).hexdigest(),
        "catalog_sha256":hashlib.sha256(payload).hexdigest(),
        "files":len(catalog["files"]),
        "bytes":sum(f["size"] for f in catalog["files"]),
        "verified":["jar","exe"],
        "rejected":["overwrite","extra-mod","altered-demo-args"],
        "source":"offline" if args.source else "download"
    }
    (lab/"format-result.json").write_text(json.dumps(report,indent=2,sort_keys=True)+"\n",encoding="utf-8")
    print("Both formats verified. Altered args, extra mod and overwrite rejected.",flush=True)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--jar",type=Path,required=True)
    cli.add_argument("--exe",type=Path,required=True)
    cli.add_argument("--java",default="java")
    cli.add_argument("--info-only",action="store_true")
    cli.add_argument("--lab",type=Path)
    cli.add_argument("--source",type=Path)
    download=cli.add_mutually_exclusive_group()
    download.add_argument("--runtimes",action="store_true",help="Check Java 8, 17, 21 and 25 on the clean offline --lab before gameplay")
    download.add_argument("--guards",action="store_true",help="Check offline input errors without creating a playable instance")
    for fmt in ("exe","jar"):
        download.add_argument("--download-"+fmt,action="store_const",const=fmt,dest="download",
                              help="Install Gearwork 39 online via "+fmt+" and audit with both formats")
    args=cli.parse_args()
    if (args.download or args.guards or args.runtimes) and (args.info_only or args.source):
        cli.error("Do not combine this test mode with --source or --info-only")
    check(args)
