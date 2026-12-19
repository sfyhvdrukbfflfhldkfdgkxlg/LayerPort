"""Offline route and mod guide, generated from the same lock as the installer."""
from html import escape

ORIGINS={"we7":"1.7.10","rex12":"1.12.2","arise16":"1.16.5","ctov18":"1.18.2",
         "null19":"1.19.2","terralith":"1.20.1","cl21":"1.21.1","mvs":"1.21.1","dnt":"1.21.1","incend21":"1.21.1","tt26":"26.4"}
ROUTES=(
    ("水井","小型高塔水井","/locate structure mvs:small_tower_well"),
    ("村庄","寻找一座小村落","/locate structure #ctov:small_village"),
    ("酒馆","寻找冒险途中的落脚点","/locate structure #nova_structures:taverns"),
    ("城镇","查找 Towns and Towers 的聚落","/locate structure #towns_and_towers:town"),
    ("空岛","寻找高空生物群系","/locate biome #terralith:skylands"),
    ("地牢","前往铸造厂前请准备装备","/locate structure dungeons_arise:foundry"),
    ("末地","切换到末地坐标系定位","/execute in minecraft:the_end run locate biome #nullscape:all_nullscape_biomes"),
)
def make_guide(target,version,ids,mods,server):
    shared=set(server)
    counts="客户端 "+str(len(ids))+" 个模组　·　服务端 "+str(len(shared))+" 个模组"
    if target=="26.1.2":
        cross=sum(target not in mods[k]["game_versions"] for k in ids)
        counts+=f"　·　其中 {cross} 个原包未标注支持 {target}"
    origins={k:ORIGINS.get(k,target) for k in ids}
    for key in ids:
        if origins[key] not in mods[key]["game_versions"]: raise ValueError((key,origins[key]))
    def mod(key):
        item=mods[key]
        return ('<li><span>'+escape(origins[key])+'</span><div><a href="https://modrinth.com/project/'+
            escape(item["project_id"])+'/version/'+escape(item["release"])+'" target="_blank" rel="noopener noreferrer">'+
            escape(item["name"])+'</a>'+(' · 仅客户端' if key not in shared else ' · 运行依赖' if key in {"crl612","msl612","api612"} else '')+'<small>'+escape(item["filename"])+'</small></div></li>')
    rows="".join(map(mod,sorted(ids,key=lambda k:tuple(map(int,origins[k].split("."))))))
    routes="".join('<article><h3>'+escape(name)+'</h3><div><p>'+escape(hint)+'</p><code>'+escape(command)+
                   '</code></div><button type="button">复制</button></article>' for name,hint,command in ROUTES)
    notes=""
    if "dnt" in ids:
        notes+='<p>酒馆模组使用 1.21.1 的 4.4.4 版。原包缺少流浪商人的奖励函数，不能保证该地图奖励。旧版结构的个别装饰池也可能缺失。</p>'
    if "sodium612" in ids:
        notes+='<p>客户端包含 Sodium 和 Iris，默认关闭光影。未附带光影包，服务器不加载这两个客户端模组。</p>'
    return '''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>八代远行 · 探索手册</title>
<style>
*{box-sizing:border-box}body{margin:0;color:#173c38;background:#f7f5eb;font:16px/1.72 "Microsoft YaHei UI",system-ui,sans-serif}
main,header>div{max-width:980px;margin:auto;padding:32px clamp(18px,5vw,56px)}header{color:#f5f2d9;background:#123d39}
header>div{position:relative;overflow:hidden;padding-block:42px}svg{position:absolute;width:43%;right:2%;bottom:-1px}
h1{font-size:clamp(34px,6vw,60px);letter-spacing:.08em;margin:.22em 0;line-height:1.28}
nav{display:flex;flex-wrap:wrap;gap:8px 26px;margin-top:24px}a{color:#105f55;text-underline-offset:4px}nav a{color:#ffd478}
small{display:block;color:#567572;font:13px/1.65 Consolas,monospace;overflow-wrap:anywhere}
header small{color:#96dbc1;letter-spacing:.15em}h2{font-size:24px;margin:32px 0 8px}h2:first-child{margin-top:0}
p{margin:4px 0}article,li{display:flex;align-items:center;gap:18px;border-bottom:1px solid #cad6c9;padding:14px 0}
h3,li span{margin:0;flex:0 0 80px}h3{font-size:18px}li span{font:bold 14px Consolas,monospace}
article div,li div{min-width:0;flex:1}code{color:#126861;overflow-wrap:anywhere;font-size:14px}
button{color:#164d43;background:#fffcef;border:1px solid #80a39a;border-radius:6px;cursor:pointer;padding:9px 16px}
button:hover,button:focus{background:#dcebdd}ul{padding:0}aside{background:#e8eada;border-left:4px solid #b7964b;padding:12px 16px;margin:16px 0}
@media(max-width:670px){svg{display:none}article,li{gap:9px}h3{flex-basis:40px}li span{flex-basis:58px}button{padding:8px 9px}}
</style>
<header><div><small>LAYERPORT &nbsp; / &nbsp; EXPEDITION</small><h1>八代远行</h1>
Minecraft '''+escape(target)+'''　·　'''+counts+'''　·　Java 25
<nav><a href="#start">第一次启动</a><a href="#route">探索路线</a><a href="#files">原包清单</a></nav>
<svg viewBox="0 0 400 240" aria-hidden="true"><circle cx="266" cy="94" r="52" fill="#ffc85c"/>
<path fill="#467e6d" d="M0 240V182H33V156H70V133H94V108H113V84H139V60H167V83H188V107H214V132H235V158H260V180H400V240Z"/>
<path fill="#dddcb7" d="M94 108H113V84H139V60H167V83H188V107H166V124H145V102H127V119H94Z"/>
<path fill="#255a50" d="M0 240V205H50V184H106V196H150V167H191V142H245V119H289V143H320V175H400V240Z"/>
<path fill="#092d2b" d="M105 240V224H172V205H236V191H271V159H287V108H281V89H294V99H307V89H322V99H334V89H347V108H341V165H359V186H400V240Z"/>
<path fill="#ffc85c" d="M301 123H307V137H301ZM321 123H327V137H321ZM309 165H319V190H309Z"/></svg></div></header>
<main><h2 id="start">第一次启动</h2>
<p>运行 <b>1-HMCL.cmd</b>，登录正版账号并选择 '''+escape(target)+''' 的 LayerPort 版本。开启版本隔离，使用安装目录内的 <code>runtime\\25\\bin\\javaw.exe</code> 运行游戏。</p>
<p>运行 <b>2-Demo.cmd</b> 可进入原版限时试玩。独立服务端入口为 <b>3-Server.cmd</b>，默认仅限本机连接。请先阅读并自行确认 <a href="https://www.minecraft.net/zh-hans/eula">Minecraft EULA</a>。</p>
<aside>请创建新世界，保留原存档备份。此包侧重地形和结构。机械动力请使用独立的 1.21.1 八代工坊。'''+notes+'''</aside>
<h2 id="route">探索路线</h2><p>以下指令供开启命令权限的新世界使用。坐标随种子变化，远处结构请逐一定位，等区块生成后再继续。试玩世界可能没有命令权限。</p>
'''+routes+'''<h2 id="files">原包清单</h2><p>左侧为本次测试采用的来源版本。点击名称可查看上游发行记录。部分原包适用多个游戏版本。</p>
<ul>'''+rows+'''</ul><small>LayerPort '''+escape(version)+''' · 详细文件摘要见 mods.lock.json</small>
</main><script>
document.querySelectorAll("button").forEach(b=>b.onclick=async()=>{
 const code=b.parentNode.querySelector("code");
 try{await navigator.clipboard.writeText(code.textContent);b.textContent="已复制"}
 catch(e){const r=document.createRange();r.selectNodeContents(code);const s=getSelection();s.removeAllRanges();s.addRange(r);b.textContent="按 Ctrl+C"}
 setTimeout(()=>b.textContent="复制",2200)
});
</script></html>'''
