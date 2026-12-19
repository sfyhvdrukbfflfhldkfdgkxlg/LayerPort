# 八代远行 26.1.2

这是一套独立的 Windows x64 探索整合包。客户端 15 个原始 JAR，服务端 13 个。游戏使用 Java 25。机械动力、通用机械、应用能源和工业生产线请使用 [1.21.1 八代工坊](../docs/Gearwork.md)。

## 安装

1. 下载 `Expedition-26.1.2-Setup.jar` 或 `Expedition-26.1.2-Setup.exe`，用发布页面的 SHA-256 清单核对文件。两种安装器使用同一份清单。JAR 可用桌面版 Java 8 或更高版本打开，推荐 64 位 Java 21。EXE 需要 .NET Framework 4.8。安装器没有代码签名。
2. 选择一个新的空目录。安装器从清单指定的上游获取游戏、运行时、HMCL 和模组。保留安装根目录下的 `0-使用说明.txt`、`0-探索手册.html` 和 `mods.lock.json`。请让 1.21.1、26.4、26.1.2 各自使用独立世界，先备份原存档。
3. 通过 `1-HMCL.cmd` 使用正版登录。选择 `26.1.2-LayerPort-0.1.0-alpha.4`、版本隔离和实例里的 `runtime\25\bin\javaw.exe`。运行 HMCL 自身的 Java 21 单独存放。
4. `2-Demo.cmd` 启动游戏自带的限时试玩。测试用的观察器和光影包不随实例安装。客户端已含 Sodium、Iris，可先用默认设置进入新世界。
5. `3-Server.cmd` 启动本机独立服务端。首次启动请自行阅读和确认 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)。保持正版验证，默认监听本机。关服时输入 `stop` 并等待进程退出。内存有限时建议错开运行客户端和服务端。

在安装器所在目录也可以用 PowerShell 安装和校验。把示例目录换成自己的空目录。

```powershell
Get-FileHash .\Expedition-26.1.2-Setup.jar -Algorithm SHA256
java -jar .\Expedition-26.1.2-Setup.jar --info
java -jar .\Expedition-26.1.2-Setup.jar --install 'D:\Games\Expedition-26.1.2'
java -jar .\Expedition-26.1.2-Setup.jar --verify 'D:\Games\Expedition-26.1.2'
```

## 哪些原包跨了版本

按[锁定版本](../tests/mods.lock.json)的发行范围计算，9 个原包没有标注 26.1.2。MVS 同时列出了 1.21.1 和 26.1.2，另有 3 个依赖库与 2 个仅客户端模组支持本目标。表中版本是这次选用的来源。部分平台在同一份 JAR 中提供多套元数据。

| 来源 | 原包与版本 | 验证重点 |
| --- | --- | --- |
| 1.7.10 Forge | WorldEdit 6.1.1 | 由 `we6` 接入编辑引擎，方块替换、撤销与存盘 |
| 1.12.2 Forge | Additional Structures 2.5.0 | 旧模板调色板、自然地标和手工放置 |
| 1.16.5 Forge | When Dungeons Arise 2.1.47 | 铸造厂拼图、附着实体、蜂箱和生物属性 |
| 1.18.2 | CTOV 2.9.4 | 小村庄和战利品 |
| 1.19.2 | Nullscape 1.2.2 | 末地群系。原包文件名带 1.19.3，发行记录也列出 1.19.2 |
| 1.20.1 | Terralith 2.5.4 | 主世界空岛、地表与树木生成 |
| 1.21.1 NeoForge | Clumps 19.0.0.1、Dungeons and Taverns 4.4.4 | 经验合并、酒馆、钥匙、装备和附魔 |
| 26.4 | Towns and Towers 1.13.13 | 搭配 26.1.2 的 Cristel Lib 3.1.13，检查结构集合与村庄 |
| 覆盖目标的发行件 | Moog's Voyager Structures 5.2.1、Moog's Structure Lib 4.1.1、Fabric API 0.155.5 | 水井、结构模板、资源和生命周期 |
| 26.1.2 客户端 | Sodium 0.9.2、Iris 1.11.4 | 客户端初始化、区块渲染与测试光影 |

## 实机复核

| 场景 | 观测结果 |
| --- | --- |
| [安装与启动器](../docs/installation-2612.json) | 两种安装器使用同一份 5,611 项清单，1,436,601,716 字节。联网安装与离线复制各展开 5,717 个文件。逐文件核对时仅扫描耗时不同。HMCL 解析了两个版本条目、108 个库和一个加载器条目。 |
| [安装版服务端](../docs/observations/setup-expedition-2612-server.json) | 两次启动就绪用时 108.219 秒、98.625 秒。八处自然地标均在已生成区块中复查。17 把钥匙、4 个附着点与村庄配置重启后相同，经验球两次都合成 23 点。 |
| [默认试玩](../docs/observations/setup-expedition-2612-client.json) | 观察 102 刻，两个世界帧均有 9 个可见区块。Iris 已加载，光影关闭。退出后在试玩世界中读到完整区块。 |
| [单独启用测试光影](../docs/observations/expedition-2612-shader.json) | 观察 103 刻，可见区块从 4 个变到 9 个，两个世界帧均读出全部 192 个识别标记。运行时额外加载测试观察器和光影包。 |
| [酒馆单项](../docs/observations/tavern-2612-keys.json) | 取得 17 把钥匙，其中 15 把带自定义模型。穿戴光合作用附魔胸甲的守卫者在夜间保持 100 点损伤，白天降至 99 点。 |

服务端和两次客户端实测日志都没有错误标记，警告和早期失败单独保存在报告中。就绪时间来自本机两次实际运行，未控制系统负载，不能用于跨加载器性能排名。

新建一个允许指令的独立世界。每条定位指令执行后请等待附近区块完成加载。坐标随种子变化。打开探索手册可复制更多指令。

```text
/locate structure #nova_structures:taverns
/locate structure #towns_and_towers:town
/locate biome #terralith:skylands
/execute in minecraft:the_end run locate biome #nullscape:all_nullscape_biomes
/loot give @s loot nova_structures:keys/all_keys
```

领取钥匙前请预留 17 个空位。将两把未改模型的钥匙和 15 把具名钥匙放进空箱，保存退出后重新检查。自动测试直接读回区块内的名称、组件和模型编号。

## 已知限制

- [Dungeons and Taverns 4.4.4](https://modrinth.com/mod/dungeons-and-taverns/version/BYUUUeZA) 两项隐藏进度引用不存在的 `minecraft:root`。该哈希对应的转换将它们挂在原包已有的 `nova_structures:root` 下，保留原触发条件和奖励引用。源文件缺少 `nova_structures:choose_wander`，流浪商人地图奖励不可用。未穷举商人、保险库和战斗行为。
- When Dungeons Arise 的铸造厂交叉走廊 <code>foundry_corridor_crossing_2</code> 有两处拼接点指向缺失的 <code>foundry_corridor_gears</code>，这两个位置可能没有齿轮装饰。实际生成会记录警告。其他装饰池和铸造厂主体仍可生成，详见[来源对照](../docs/Research.md)。WorldEdit 只开放已接入的编辑功能。旧 Forge 配置界面、整套平台 API、其他整合包存档和任意新增模组都不在本次验证范围内。
- 试玩和本地服务端不能代替正版账号多人实测。正式联机、长期运行、第三方光影和 Android 启动器仍需独立验证。详细记录按加载器 SHA-256 区分构建，见[实测浏览器](../docs/Report.html)。

## 复现安装器

按[主说明](../README.md)生成包含三个游戏适配器的完整加载器。准备相同版本的本机缓存，或以未改动的本机实例为输入。下面的示例只读取实例。

```powershell
python installer/build.py --expedition 26.1.2 --instance 'D:\Games\Expedition-26.1.2' --loader dist/layerport-0.1.0-alpha.4.jar --out dist/Expedition-26.1.2-Setup.exe
python installer/setup_jar.py --setup dist/Expedition-26.1.2-Setup.exe --loader dist/layerport-0.1.0-alpha.4.jar --out dist/Expedition-26.1.2-Setup.jar
python tests/setup_formats.py --jar dist/Expedition-26.1.2-Setup.jar --exe dist/Expedition-26.1.2-Setup.exe --info-only
python tests/expedition_receipt.py --instance 'D:\Games\Expedition-26.1.2'
```

最后一条命令用于尚未进入过游戏的原始目录，检查全部文件，扫描报告只排除耗时字段 `discoveryMs`。已玩过的目录请使用安装器的 `--verify`。本机重建的完整加载器与 JAR 安装器均逐字节一致。Windows 自带 C# 编译器每次会写入编译时间和模块 GUID，EXE 摘要可随构建变化。下载文件请核对本次发布清单中的原始摘要。

完整实例应由安装器在本地生成。请勿上传游戏文件、模组、账号、存档、日志或已接受协议的文件。
