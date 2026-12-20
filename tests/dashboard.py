"""Build the standalone, offline Chinese evidence browser from the canonical records."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

HERE=Path(__file__).resolve().parent
ROOT=HERE.parent
DOCS=ROOT/"docs"


def read(path):
    return json.loads(path.read_bytes())


def packages():
    selected=re.findall(r'^PACK = "(gearwork-\d+)"$',(ROOT/"installer/build.py").read_text(encoding="utf-8"),re.M)
    gearwork,=selected
    cases=read(HERE/"cases.json")
    result=[]
    for name,label in (("expedition-2612-cross","远行"),(gearwork,"工坊"),("expedition-26-towns","远行")):
        client_case=cases.get(name+"-client",cases[name])
        client=client_case["mods"]
        server=cases[name]["mods"]
        target=cases[name]["target"]
        if (client_case["target"]!=target or not set(server)<=set(client)
                or len(client)!=len(set(client)) or len(server)!=len(set(server))):
            raise ValueError("Invalid pack inputs "+name)
        result.append(dict(name=name,label=label+" "+target,target=target,client=client,server=server))
    return result


def assemble():
    lock=read(HERE/"mods.lock.json")
    packs=packages()
    rows=read(DOCS/"compatibility.json")
    known={key for pack in packs for key in pack["client"]}
    for row in rows:
        path=DOCS/row["file"]
        if (not re.fullmatch(r"[a-z0-9._+-]+",row["id"]) or
                row["file"]!="observations/"+row["id"]+".json" or
                hashlib.sha256(path.read_bytes()).hexdigest()!=row["sha256"]):
            raise ValueError("Invalid evidence link "+row["id"])
        detail=read(path)
        if not all(detail[k]==row[k] for k in ("target","status","runtime","scope","limitations","id")):
            raise ValueError(row["id"])
        origins={}
        for mod in detail["inputs"]:
            if mod["role"]!="original":
                continue
            key=mod["key"]
            known.add(key)
            if lock[key]["sha256"]!=mod["sha256"]:
                raise ValueError("Unpinned input "+key)
            origins[key]=[mod.get("detected_source"),mod.get("detected_kind"),mod.get("detected_skipped",False)]
        if sorted(origins)!=sorted(row["originals"]):
            raise ValueError("Mismatched original inputs")
        row["origins"]=origins
        row["ready"]=[x["ready_s"] for x in detail.get("runs",[])]
        logs=list(detail["logs"].values())
        row["lags"]=[x for log in logs for x in log.get("behind_ms",[])]
        row["warnings"]=sum(log["warnings"] for log in logs)
        row["errors"]=sum(log["errors"] for log in logs)
        obs=detail["observations"]
        metrics=[]
        for log in logs:
            for name,count in sorted(log.get("empty_template_pools",{}).items()):
                metrics.append(f"空或缺失的拼图池 · {name} · 该日志记录 {count} 次")
            for name,count in sorted(log.get("model_load_warnings",{}).items()):
                metrics.append(f"模型加载警告 · {name} · {count} 次")
        for name,log in sorted(detail["logs"].items()):
            for action,ticks,acquired,released in log.get("chunky_jobs",[]):
                state={"finished":"完成","cancelled":"取消","shutdown":"关服"}[action]
                metrics.append(f"Chunky {state} · {name} · 加载 {ticks} 刻 · 申请 {acquired} 张票，释放 {released} 张")
        if "palette" in obs:
            labels={"missing":"缺失模型","absent":"未注册","baked":"常规模型","custom":"自定义渲染","missing_particle":"粒子纹理缺失"}
            icons={"checker":"黑紫棋盘格","blank":"空白","other":"其他图案"}
            for key,label in (("variants","扩展色"),("controls","红色对照")):
                for state,count in sorted(obs["palette"]["icons"][key].items()):
                    metrics.append(f"{label}物品图标 · {icons[state]} {count} 个")
                for state,count in sorted(obs["palette"][key].items()):
                    metrics.append(f"{label} · {labels[state]} {count} 项")
        if row["status"]=="passed" and "gametests" in obs:
            metrics.append("Create GameTest 通过 "+str(len(obs["gametests"]))+" 项")
        if "assembly-0" in obs:
            output=obs["assembly-0"]["output"]["after"]
            count=output.get("create:precision_mechanism",0)
            metrics.append(f'精密构件装配 · 16 张金板产出 {count} 个精密构件和 {sum(output.values())-count} 个副产物')
        if row["status"]=="verified-exploration":
            scene=obs["demo26"]
            metrics.append(f'{row["target"]} 试玩进入世界 · 观察 {scene["end"]-scene["start"]} 刻 · 落盘状态 {scene["status"]}')
            if "rendering" in obs:
                rendering=obs["rendering"]
                metrics.append("Sodium 后一帧可见区块 "+str(rendering["visible"][-1])+
                               (" · Iris 已加载" if rendering["iris"] else ""))
                if rendering["shaders"]:
                    metrics.append("测试光影标记 "+ " / ".join(map(str,rendering["markers"])))
            if "towns-demo" in obs:
                towns=obs["towns-demo"]
                forest="开启" if towns["forest"] else "关闭"
                metrics.append(f'村庄间距 {towns["placement"]["spacing"]} · 最小间隔 {towns["placement"]["separation"]} · 森林村庄{forest}')
        if row["status"]=="passed" and "keys-disk" in obs:
            keys=obs["keys-disk"]
            metrics.append(f'重启后读取 {len(keys)} 把钥匙 · 其中 {sum(k["model"]!=0 for k in keys)} 把使用自定义模型')
            if "sunlight-0" in obs:
                light=obs["sunlight-0"]
                metrics.append(f'光合作用附魔 · 夜间损伤 {light["night"]} · 白天损伤 {light["day"]}')
        if row["status"]=="verified-live":
            machine=obs["machine"]
            metrics.append(f'压床 {machine["press_rpm"]:g} RPM · 齿轮 {machine["gear_rpm"]:g} RPM · 存档中有 {machine["sheet"]["count"]} 张铁板')
            events=detail["events"]
            if "extruder" in machine:
                output=machine["extruder"]
                metrics.append(f'Forge 挤出机 {output["rpm"]:g} RPM · 落盘 {output["count"]} 个玄武岩')
            for namespace,label in (("create_mechanical_extruder","挤出"),("createaddition","电力")):
                shown=sum(s.startswith(f"JEI {namespace}:") for s in events)
                if shown:
                    metrics.append(f'JEI 显示 {shown} 页{label}配方 · 逐页读取可见槽位')
            for event in events:
                if match:=re.fullmatch(r"TX_CODEC session=2 recipes=(\d+) channel=(\d+)",event):
                    metrics.append(f'重进同一世界 · 读回 {match[1]} 条配方 · 频道 {match[2]}')
                if match:=re.fullmatch(r"TX_SAVE session=(\d+) ms=(\d+)",event):
                    metrics.append(f'第 {match[1]} 次退出保存 · {int(match[2])/1000:.3f} 秒')
            if "transmitter" in machine:
                metrics.append(f'传输器界面切换频道 · 重新打开并存档，内部编号 {machine["transmitter"]["channel"]}')
            if "TX_RELEASED maps=30" in events:
                metrics.append('停止集成服务器后检查了 30 张频道表，均无残留条目')
            frames=[int(v[1]) for line in events if (v:=re.search(r"^RESULT rpm=\S+ frames=(\d+)",line))]
            marks=[int(v[1]) for line in events if (v:=re.search(r"^RENDER .* shader=true marks=(\d+)",line))]
            if frames:
                metrics.append(f'实际记录 {frames[-1]} 帧 · OpenGL API 错误 {obs["demo"]["gl_api_errors"]} 次')
            if marks:
                metrics.append(f'光影读回 {len(marks)} 次 · 每次最少命中 {min(marks)} 个标记')
        if "transmitter-packet-1" in obs:
            metrics.append('传输器机械合成 3 种 · 切换区块加载器配置，网络配方 4 → 3')
        if "extrusion-1" in obs:
            batch=obs["extrusion-1"]
            metrics.append(f'五种产物共 {sum(batch["items"].values())} 个 · 重启后漏斗取出 {batch["extracted"]} 个圆石')
        if "forced-1" in obs and row["target"]=="1.21.1":
            counts=" → ".join(str(len(v["forced"])) for v in obs["forced-0"]+obs["forced-1"])
            metrics.append(f'随转速、重启和拆除变化的强加载区块数 {counts}')
        if "inferno-1" in obs:
            metrics.append(f'下界重启后保留了 {len(obs["inferno-1"]["artifacts"])} 种特殊战利品')
        if "industry-1" in obs and "ae_power" in obs["industry-1"]:
            industry=obs["industry-1"]
            metrics.append(f'重启后储水 {industry["water_mb"]:,} mB · AE2 读数 {industry["ae_power"]:g} AE')
        if "hives-disk" in obs:
            hives=obs["hives-disk"]["hives"]
            metrics.append(f'关服后核对 {len(hives)} 个蜂箱中的 {sum(hives.values())} 只蜜蜂')
        if "transmission-1" in obs:
            tx=obs["transmission-1"]
            metrics.append(f'传输 {tx["items"]} 件物品及 {tx["water_mb"]:,} mB 水')
        if "scarpet-1" in obs and "restart" in obs["scarpet-1"]:
            sc=obs["scarpet-1"]
            metrics.append(f'脚本断轴 {sc["halt"]:g} → 恢复 {sc["restart"]:g} RPM')
        if "piston-disk" in obs:
            barrels=obs["piston-disk"]["carried"]
            metrics.append(f'活塞搬运后核对区块存档 · {len(barrels)} 个木桶 · {sum(b[3] for b in barrels)} 件物品')
        if "chunky-1" in obs:
            metrics.append(f'重查 {obs["chunky-1"]["chunks"]} 个完整区块')
        if "towns-1" in obs:
            metrics.append(f'村镇配置间距 {obs["towns-1"]["placement"]["spacing"]} 区块 · {len(obs["towns-1"]["barrels"])} 个战利品桶')
        if "anchors-1" in obs:
            metrics.append(f'复读 {len(obs["anchors-1"])} 个朝向的挂钟')
        if "locations-1" in obs:
            sites=[(name,s) for row0 in obs["locations-1"].values() for name,s in row0.get("starts",{}).items()]
            if sites:
                metrics.append(f'{len(sites)} 座自然建筑 · {sum(s["pieces"] for _,s in sites)} 个部件')
            for name,s in sites:
                if "blocks" in s:
                    metrics.append(f'{name} · 首个模板匹配 {s["blocks"]["matched"]:,} 个方块')
        if "editor-1" in obs:
            metrics.append(f'编辑球体 {obs["editor-1"]["sphere"]} 格 · 平台 {obs["editor-1"]["plate"]} 格')
        if "endurance-0" in obs and obs["endurance-0"]["natural_seconds_per_round"]:
            measures=obs["endurance-0"]["rounds"]
            seconds=sum(m["natural_s"] for m in measures)
            if seconds:
                metrics.append(f'{seconds:.1f} 秒自然运行 · {sum(m["natural_ticks"] for m in measures)/seconds:.3f} TPS')
            if len(measures)>1 and all(m.get("process") and m.get("gc") for m in measures):
                row["windows"]=[dict(tps=m["natural_tps"],ticks=m["natural_ticks"],
                    rss=m["process"]["rss_mib"],heap=m["gc"]["last_after_mib"],
                    gc=m["gc"]["pauses"],seconds=m["natural_s"]) for m in measures]
                if "endurance-1" in obs and obs["endurance-1"]["rounds"]:
                    after=obs["endurance-1"]["rounds"][-1]
                    metrics.append(f'重启后再次观察 {after["natural_s"]:.1f} 秒 · {after["natural_ticks"]} 刻')
                    if "shipment" in after:
                        metrics.append(f'挤出机经末影传输累计送达 {after["shipment"]["received"]} 个圆石 · 逐轮核对存档')
        if "network-0" in obs:
            packets=obs["network-0"]["packets"]
            metrics.append(f'{len({p["channel"] for p in packets})} 个通道 · {len(packets)} 组网络编解码')
        row["metrics"]=metrics
    mods={k:{field:lock[k][field] for field in ("name","version","filename","game_versions","loaders",
                       "license","release","slug","sha256")} for k in sorted(known)}
    return dict(packs=packs,records=rows,mods=mods)


def render():
    template=(HERE/"dashboard.html").read_text(encoding="utf-8")
    if template.count("%%CATALOG%%")!=1:
        raise ValueError("Missing data marker")
    # JSON goes in a non-executable script node. Never interpolate mod text into HTML.
    payload=json.dumps(assemble(),ensure_ascii=False,separators=(",",":"),sort_keys=True)
    return template.replace("%%CATALOG%%",payload.replace("<",r"\u003c").replace(">",r"\u003e").replace("&",r"\u0026")).encode("utf-8")


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--check",action="store_true")
    args=cli.parse_args()
    html=render()
    target=DOCS/"Report.html"
    if args.check:
        if target.read_bytes()!=html:
            sys.exit("Evidence browser is stale. Run python tests/dashboard.py")
    else:
        target.write_bytes(html)
    print("Offline evidence browser",len(html),"bytes",hashlib.sha256(html).hexdigest())
