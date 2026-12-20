"""Build the offline player reference exclusively from the locked pack inputs."""
from html import escape
import re


ORIGINS={"we7":"1.7.10","rex12":"1.12.2","arise16":"1.16.5","ctov18":"1.18.2","null19":"1.19.2",
         "terralith":"1.20.1","extruder20":"1.20.1","ender20":"1.20.1","createadd":"1.20.1","power20":"1.20.1",
         "chunk26":"26.4","crl26":"26.4","tt26":"26.4"}
VERSIONS=["1.7.10","1.12.2","1.16.5","1.18.2","1.19.2","1.20.1","1.21.1","26.4"]
ITEMS={
    "cr21":("机械动力","用齿轮、传送带与机械压床搭建加工线。按住 W 查看思索。"),
    "createadd":("机械动力工艺与附加","使用 1.20.1 Forge 1.3.3 原包。用发电机给电动机供电，连接电脑调速。不要混装同名的 1.21.1 版本。"),
    "connected":("机械动力互联","用红石控制反向离合器和变速箱，也可通过离心离合器设定传动所需的最低转速。"),
    "power20":("机械动力区块加载器","使用 1.20.1 Forge 2.0.3 原包。对恶魂使用空壳，再接入转轴。实测安山 64 RPM 保持 1 个区块，黄铜 256 RPM 保持 25 个。"),
    "dye21":("染料仓库","提供 16 种颜色，配合互联的风扇染色催化剂。"),
    "moon21":("月光库","支持 Supplementaries 的方块、物品与资源加载。"),
    "supp21":("锦致装饰","制作旗帜和烛台。与染料仓库配合，提供额外的颜色。"),
    "suppsquared21":("锦致装饰扩展","提供金色烛台和染色联动资源。"),
    "mek":("通用机械","用机器加工矿物，搭配管道传输物品、流体和电力。"),
    "ae":("应用能源 2","用 ME 网络集中存储物品，设置输入、输出总线。"),
    "guideme":("指南","为游戏内手册提供页面和导航。"),
    "fd21":("农夫乐事","种植食材、使用砧板和厨锅制作料理。"),
    "kff":("Kotlin 运行库","为使用 Kotlin 的模组提供运行环境。"),
    "slice":("切片与切丁","把切配食材接入机械动力产线。"),
    "jet":("机械动力喷气背包","把飞行装备带入工坊。"),
    "cc":("电脑工艺","使用可编程计算机、海龟与外设进行自动化。"),
    "rs":("精致存储","用控制器和存储磁盘管理仓库。"),
    "mechanical":("机械扩展库","供机械类附属模组调用的公共组件。"),
    "extruder20":("机械挤出机","使用 1.20.1 Forge 原包。用 JEI 查五条配方，做圆石时要设过滤。"),
    "incend21":("下界重塑","前往下界，寻找火山地形、堡垒和特殊战利品。"),
    "newage":("机械动力新生代","搭建线圈与转子，尝试电力生产。"),
    "jei21":("物品管理器","在物品栏内搜索配方与用途。"),
    "mezz":("配置库","为模组提供设置和配置界面。"),
    "ender20":("末影传输","使用 1.20.1 Forge 原包。在两端设置相同频道，跨区块传送动力、物品和流体。"),
    "ferrite":("内存优化","减少部分游戏数据的内存占用。"),
    "we7":("创世神","使用 /we6 查看旧版编辑引擎开放的命令。支持范围有限。"),
    "rex12":("额外结构","从旧版建筑模板生成营地、遗迹等地标。"),
    "arise16":("当城堡兴起","探索大型地牢和铸造厂。原包有缺失的装饰连接池。"),
    "ctov18":("村庄大修","在不同群系寻找风格不同的村落与哨站。"),
    "null19":("末地地形","改变末地外岛地貌。此发行文件同时支持多个 1.19 小版本。"),
    "terralith":("主世界地形","探索高山、峡谷和空岛等新群系。"),
    "msl21":("结构支持库","为 Moog 系列建筑提供配置与加载支持。"),
    "mvs":("旅行者建筑","探索巡游塔和古迹。原包同时面向 1.21.1 和 26.4。"),
    "chunk26":("区块预生成","通过独立 Java 25 运行原版选区与任务引擎。用 /chunky 查看命令。"),
    "c21":("地毯端","用 /carpet 探索游戏规则及脚本。"),
    "crl26":("村镇配置库","在 config/towns_and_towers 管理结构开关和间距。"),
    "tt26":("城镇与高塔","来自 26.3 和 26.4 发行线，提供村镇、哨站与建筑模板。"),
    "sodiumI":("钠","客户端地形渲染优化。"),
    "irisN":("光影加载","默认不加载光影。兼容性依赖显卡、驱动与光影包。")
}


def make_guide(here,version,ids,common,mods):
    if set(ITEMS)!=set(ids) or len(ids)!=len(set(ids)):
        raise ValueError("Update the player guide for this mod list")
    tiles=[]
    for key in ids:
        src=ORIGINS.get(key,"1.21.1")
        item=mods[key]
        if src not in item["game_versions"] or not re.fullmatch(r"[a-zA-Z0-9]{6,12}",item["release"]):
            raise ValueError(key)
        name,note=map(escape,ITEMS[key])
        row={k:escape(str(x),quote=True) for k,x in item.items()}
        loaders=" · ".join(escape(s) for s in item["loaders"])
        url="https://modrinth.com/project/"+row["project_id"]+"/version/"+row["release"]
        side="两端" if key in common else "仅客户端"
        terms=escape(" ".join([item["name"],item["version"],src,item["filename"],name,note,side,loaders]),quote=True)
        tiles.append(f'''<details data-src="{src}" data-side="{side}" data-terms="{terms}">
<summary><span class="src">{src}</span><span class="name"><b>{name}</b><small>{row["name"]}</small></span>
<span class="note">{note}</span><span class="side">{side}</span></summary>
<div class="record"><span>发行版本</span><strong>{row["version"]}</strong><span>原包标注生态</span><div>{loaders}</div>
<span>原始文件</span><code>{row["filename"]}</code><span>SHA-256</span><code>{row["sha256"]}</code>
<span>来源</span><a rel="noopener noreferrer" target="_blank" href="{url}">打开 Modrinth 发行记录 ↗</a></div></details>''')
    page=(here/"packguide.html").read_text(encoding="utf-8")
    return (page.replace("@VERSION@",version).replace("@CLIENT@",str(len(ids))).replace("@SERVER@",str(len(common)))
            .replace("@OPTIONS@","".join(f"<option>{v}</option>" for v in VERSIONS))
            .replace("@ROWS@","\n".join(tiles)))
