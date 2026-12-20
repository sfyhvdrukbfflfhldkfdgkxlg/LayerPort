# 以 Minecraft 26.4 为目标的探索测试

这里记录独立加载器的 Java 25 服务端实验与本机试玩客户端实验。想玩机械动力请使用 [1.21.1 八代工坊](Gearwork.md)。二者使用不同游戏版本、实例目录和存档。所有原包都按[输入锁](../tests/mods.lock.json)校验。每份记录的 `loader_sha256` 指向执行这项实验时的构建，单项结果来自不同的开发快照。

## alpha.5 服务端复测

使用[远行 26.4 的 15 个原包](observations/expedition-26-towns-alpha5.json)启动两次，用时分别为 72.125 秒、70.500 秒。两次检查覆盖八个自然生成点。重启后复查了旧 WorldEdit 的 36 个平面方块、81 个球体方块和保护箱，Chunky 的 25 个预生成区块与磁盘坐标摘要一致。Carpet 的六组活塞测试分别将目标方块留在或移到 X 坐标 5、6、5、6、5、5。这里只替换隔离测试环境的加载器，26.4 原始安装包仍保留首发版本。

## 已完成的独立场景

| 原包来源 | 26.4 中核查的行为 | 限制 |
|---|---|---|
| 1.7.10 和 1.12.2 | [WorldEdit 6.1.1](observations/editor-7-26.json) 和 [1.12.2 编辑引擎](observations/editor-12-26.json)分别执行建球、平台替换、历史操作、容器保护与存盘 | 仅通过 `we6` 入口和限制区域的方块操作接入。两版没有同时放在一个世界 |
| 1.12.2 | [Additional Structures](observations/landmarks-26.json) 在 X 0、Z 48 自然生成小型地标。按模板比对 7 个橡树叶位置 | 没有穷举所有模板、材质和旧群系 |
| 1.16.5 | [When Dungeons Arise](observations/foundry-26.json) 自然生成 225 个部件。第一块模板匹配 2,952 个方块 | 缺失的旧式装饰池仍有警告 |
| 1.12.2 与 1.16.5 | [两包同存](observations/excavation-26.json)，验证手工放置的神庙、宝箱、刷怪笼、头颅、幻术师、蜂箱与蜜蜂的持久化 | 手工放置和自然定位分别记录 |
| 1.18.2 | [CTOV](observations/ctov-26.json) 自然生成丛林村庄 99 个部件，核对首模板 2,094 个方块。另用战利品表填充容器并重启 | 该轮战利品有 50 支箭和各两件弓、弩、铁剑，抽取数量可能变化 |
| 1.19.2 | [Nullscape](observations/null-26.json) 在末地 X −736、Z −704 验证暗影之地的群系标识 | 源发行覆盖多个 1.19 小版本 |
| 1.20.1 | [Terralith](observations/terra-26.json) 在主世界 X −1152、Z 512 读回 `terralith:skylands_autumn` | 单独生成的区域无法证明其余地物全部安全 |
| 1.21.1 | [NeoForge](observations/pickup-21-on-26.json) 和 [Fabric](observations/pickup-fabric-21-on-26.json) 的 Clumps 分别验证合并、存盘、拾取、修补和剩余经验 | 不包含 1.21.1 的机械动力。后者有[独立失败记录](observations/create-26-core.json) |
| 26.4 | [Dungeons and Taverns 6.2.0](observations/tavern-26.json) 和[原生 NeoForge 对照](observations/tavern-26-native.json)在 X 112、Z 128 生成相同的 12 部件酒馆，核对 1,234 个方块 | 该模组的[发行页](https://modrinth.com/mod/dungeons-and-taverns/version/xIZY0Uqm)注明多个目标版本，测试使用指定的原包 |

WorldEdit 的旧目标也进行了 [1.7.10 同版本](observations/editor-7-classic-engine.json)、[1.12.2 同版本](observations/editor-12-classic-engine.json)和 [1.7.10 到 1.12.2](observations/editor-7-on-12-engine.json)测试。通过旧式命令入口接入原始 `EditSession`，关服后解析区块中的 81 个铁块和 36 个金块，并核对受保护的箱子。

## 混合场景暴露的差异

[9 个原包的组合](observations/voyager-tavern.json)通过两轮启动。测试覆盖 Fabric 结构库、Carpet、预生成、经验合并、编辑器、村庄、水井和酒馆。[八个来源版本的 13 包组合](observations/expedition-unsafe-thermal.json)进一步加入旧地牢、地标、末地与主世界地形。alpha.2 的两次进程都能结束，但首次预生成时记录 14 条不安全地形读取错误，因此结论为 **待核查**。

排查时先修复了[进入模组初始化之前的数据视图](observations/expedition-before-views.json)，又在独立测试目录[关闭空服自动暂停](observations/expedition-before-pause.json)。最后的地形错误发生在 `terralith:cave/thermal/dripstone`。新版对地物放置的区块范围有限制，见 [Minecraft 26.4 的世界生成说明](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)。在同一资源上连续执行按层选点和水平散布，使半径为 2 的地物可能越出 3×3 区块范围。只定位空岛的单包测试没有经过这些区块。这个场景与 1.21.1 工坊的独立存档结果分开记录。

## 热泉修复与十五包实测

alpha.3 保留向上扫描得到的顶面坐标，去掉同一类钟乳石在扫描后再次散布的步骤。识别条件限定到有指定放置顺序、半径分布和群系过滤的配置。可对照[作者的新版本](https://modrinth.com/datapack/terralith/version/2.6.5%2B26.3)。[原 13 包复测](observations/expedition-26.json)在相同位置通过两次启动，16 个抽查区块中记录到 1,827 个滴水石块和 294 个滴水石锥。原来出现读取越界的记录仍保留。

[15 个原始模组合用](observations/expedition-26-towns.json)又加入了 26.4 版 Cristel Lib 与 Towns and Towers。结合旧地形迁移视图加载结构。服务器检查主世界、末地、村庄、战利品、历史编辑引擎、区块预生成和重载。热泉样本中有 1,840 个滴水石块和 289 个滴水石锥，两次读回的布局摘要一致。两种组合的方块数量不能直接用来比较兼容程度。

[26.4 试玩客户端](observations/demo26-expedition.json)使用相同 15 个原包和一个只供测试的观察模组，进入新世界并正常保存。还分别测了[默认配置](observations/demo26-towns.json)和[自定义配置](observations/demo26-towns-config.json)。自定义时村庄间距从 51 变成 34，最小间隔从 12 变成 14，森林村庄关闭。服务端对照见[自定义村庄](observations/towns-direct-config.json)与[战利品测试](observations/towns-direct-loot.json)。只覆盖这两个模组用到的资源包与配置逻辑。

## 红石更新顺序

[1.21.1 Fabric](observations/wire-26-fabric.json) 和 [NeoForge 发行文件](observations/wire-26-neo.json) 的 Alternate Current 在 26.4 分别运行，比较四种更新顺序和关闭模组的对照。五个投掷器向同一木桶投料，核对实际入桶顺序、断线、复电和重启。NeoForge 原包发布页含 1.21.1，内嵌版本约束上界却排除了该版本。此处从 1.21 的映射解析，保留原始约束。

其他测试包括 [1.16.5](observations/wire-26-f16.json)、[1.18.2](observations/wire-26-f18.json)、[1.19.2](observations/wire-26-f19.json) 和 [1.20.1 Fabric](observations/wire-26-f20.json)。[1.20.1 Forge](observations/wire-26-g20.json) 的旧实现没有相同的顺序选项，仅核查自身支持的行为，包括重启后恢复内存开关。以上测试分开装入各个版本，避免同一模组 ID 冲突。

## 复现输入

在完整构建下使用 Java 25。按照[测试说明](Testing.md)准备独立测试目录。服务端启动需要操作者已同意 Minecraft 协议。每次运行使用新的测试目录。

```powershell
python tests/matrix.py fetch expedition-26 expedition-26-towns current-26-fabric current-26-neo
python tests/matrix.py run voyager-tavern --lab .build/runs/tavern --accept-eula
python tests/matrix.py run expedition-26 expedition-26-towns --lab .build/runs/expedition --accept-eula
python tests/matrix.py run current-26-fabric current-26-neo --lab .build/runs/wires --accept-eula
```

测试使用独立回环端口、固定种子、真实 `reload` 与 `save-all flush`、两次完整启动和关服后读取存档。`tests/combined.py` 发起跨模组操作，`tests/terrain_versions.py` 比对定位与区块记录。请核查 `trial.json` 的状态、两份启动日志和位置记录。
