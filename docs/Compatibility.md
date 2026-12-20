# 兼容性实测

先看[八代工坊的玩法与边界](Gearwork.md)和[离线检索页](Report.html)。检索页支持按原包的作者标注版本与生态、目标游戏、运行环境、模组名及测试范围筛选。多个条件必须由同一输入文件满足。点击记录可查看日志统计、文件摘要、实测读数和局限。建议用浏览器从本地打开，直接在代码托管网页预览时脚本可能不执行。

[机器可读索引](compatibility.json)按场景组织，[表格](compatibility.csv)按每次运行的原始顶层 JAR 展开。[模组锁](../tests/mods.lock.json)还包含对照、候选和失败的版本，**出现于锁文件并不代表通过**。每份记录均列出本次输入，测试用辅助模组单独标注。早期失败保留在数据库中，重新验证使用新的记录。索引中的版本与构建摘要用于区分同版本实验的不同代码快照。

## 先看这一组结果

[26.1.2 八代远行](../installer/Expedition-26.1.2.md)有三份整包实测。独立服务端在[两次启动](observations/setup-expedition-2612-server-alpha5.json)中复核了八处自然生成点，旧 WorldEdit 编辑、钥匙和村庄配置保存在同一世界。[安装后试玩](observations/setup-expedition-2612-client-alpha5.json)默认关闭光影，[光影试验](observations/expedition-2612-shader-alpha5.json)在独立副本中给两个实际世界帧写入识别标记。试验使用游戏自带的试玩模式。另有[酒馆单项](observations/tavern-2612-keys-alpha5.json)，记录 1.21.1 酒馆的钥匙、守卫者装备与昼夜附魔。

当前 [33 包组合](Gearwork.md)在 1.21.1 中混用[两个 1.20.1 Forge 机械附属](Forge-1.20.1.md)、[仅面向 26.3 和 26.4 的大型村庄模组](Towns-26.md)与下界大型扩展 Incendium。[探索包](Expedition-26.md)另外试验以 26.4 作为游戏版本。二者的支持范围和结果分开记录。

| 测试 | 实际确认的行为 | 限制 |
|---|---|---|
| [同一服务端的八代内容](observations/gearwork-33.json) | 31 个服务端原包，核对生成结构、世界编辑、传动、供电、物品和流体、下界战利品及重启 | 首轮同时生成多个远端区块时曾落后约 42 秒 |
| [旧版机械附属串联](observations/gearwork-33-transfer.json) | 三批各产出 15 个圆石，通过频道 4 运达 128 格外的箱子，重启后累计 45 个 | 隔离工作区，固定滤材和转速 |
| [此前的 32 包](observations/gearwork-32.json) | 30 个服务端原包，重开同一世界。核对八代内容、工厂、网络存储、编辑历史、结构、群系和预生成 | 只有测试种子和列明的机器。连续定位远处结构时游戏曾单次落后约 25 秒 |
| [原生工业对照](observations/gearwork-base-native.json)与[相同输入的 LayerPort](observations/gearwork-base.json) | 两端都测 18 个工业原包。动力、能量、液体、脚本与存储跨重启保留 | 原生端未混入其不支持的跨年代模组 |
| [原始 64 项 GameTest](observations/gearwork-33-tests.json) | 在大包上执行机械动力原始注册、结构和断言，与[原生清单](observations/create-tests-native.json)一致 | 压力测试中批量放置会导致短时滞后 |
| [跨加载器联动](observations/carpet-piston.json) | Fabric 脚本拆轴并重建，128 格外压床响应。更新开关与六组活塞试验有[原生 Fabric 对照](observations/carpet-piston-native.json) | 仅覆盖这些规则和调用点 |
| [网络包及过滤器](observations/gearwork-33-protocol.json) | 5 个通道 6 组序列化结果和过滤菜单与[原生执行](observations/protocol-runtime-native.json)一致 | 同一测试进程的编解码、逻辑和回环状态，未进行多人登录 |
| [工业场景客户端](observations/live-gearwork-33.json)与[光影客户端](observations/shader-gearwork-33.json) | 官方单人试玩中同时观察服务端计算、客户端接收、动画、成品、停转、恢复、存盘及退出 | 单一显卡与自编测试光影，未验证其他光影包或一般性能 |
| [26.4 八代探索包](observations/expedition-26-towns.json) | 15 个原包共存，村庄配置、双世界地形、结构、生成任务和重启均通过 | 探索包与 1.21.1 工业包独立，机械动力未迁入 |
| [26.4 混合世界](observations/voyager-26-mixed.json) | 26.4 Fabric API、结构库、Carpet、Chunky 与 1.21.1 NeoForge Clumps 等同服。生成水井、预生成 25 个区块、核对活塞、火把、经验值和重启 | 使用 Fabric 版结构库。与同版原生 NeoForge 对照的水井位置和 34 个方块相同。未加载 Create |

## 按目标与方向查看

| 目标游戏 | 直接启动和存档 | 有原包的独立证据 |
|---|---|---|
| 26.4 | [服务端两轮](observations/empty-26.4.json) | [混合原包](observations/modern-legacy-xp.json)、[1.21.1 NeoForge](observations/pickup-21-on-26.json)、[1.21.1 Fabric](observations/pickup-fabric-21-on-26.json)、[1.20.1 Forge](observations/pickup-forge-20-on-26.json)、[1.20.1 Fabric](observations/pickup-fabric-20-on-26.json) 经验球合并与修补 |
| 1.21.1 | [服务端两轮](observations/empty-1.21.1.json) | [八代工坊](Gearwork.md)、[1.7.10 编辑引擎](observations/editor-7.json)、[1.12.2 遗迹](observations/rex-natural.json)、[1.16.5 大型地牢](observations/foundry-natural.json)、[1.18.2 至 1.20.1 的世界生成](observations/terrain-overworld.json)、[26.4 任务引擎](observations/chunky-26-on-21.json) |
| 1.20.1 | [服务端两轮](observations/empty-1.20.1.json) | [Terralith 和 Structory 结构与群系](observations/worldgen.json) |
| 1.19.2 | [服务端两轮](observations/empty-1.19.2.json) | [客户端仅类型校验](observations/client-empty-1.19.2.json)。该版本的 Nullscape 在 1.21.1 中另测 |
| 1.18.2 | [服务端两轮](observations/empty-1.18.2.json) | [客户端仅类型校验](observations/client-empty-1.18.2.json)。该版本的 CTOV 在 1.21.1 中另测 |
| 1.16.5 | [服务端两轮](observations/empty-1.16.5.json) | [客户端仅类型校验](observations/client-empty-1.16.5.json)。旧版 Alternate Current 在[工业组合](observations/factory-1.16.json)中测试 |
| 1.12.2 | [服务端两轮](observations/empty-1.12.2.json) | [客户端仅类型校验](observations/client-empty-1.12.2.json)。[同版 WorldEdit](observations/editor-12-classic-engine.json)和[1.7.10 编辑引擎](observations/editor-7-on-12-engine.json)在服务端运行。Additional Structures 在较新版本另测 |
| 1.7.10 | [服务端两轮](observations/empty-1.7.10.json) | [同版 WorldEdit](observations/editor-7-classic-engine.json)。[客户端仅类型校验](observations/client-empty-1.7.10.json)。旧配方和 WorldEdit 在高版本另测 |

一个来源游戏的某个原包跨版本成功，不能推断该来源版本作为目标时支持整个生态。多个发行版本共用一份原包时，检索页同时展示作者标注的范围，以及当次加载器能可靠判断的源版本和生态。相同文件的不同发行标记不会增加安装的 JAR 数量。

## 如何阅读一份记录

- `passed` 表示该场景的服务端断言、退出与存档检查通过。具体要查看 `probe`、`scope`、`runs` 和 `observations`。只有两次启动并验证同一世界的记录可用于重启结论。
- `verified-types` 和 `verified-registries` 表示类型或注册测试。`verified-graphics-probe` 是离屏测试，`verified-menus` 检查实际界面，`verified-ponder` 和 `verified-live` 分别进入单人世界操作教学或机器。
- `failed` 记录失败和历史阻断。`inspect` 表示出现错误、可疑画面或其他需要人工复核的问题。报告保留部分警告、错误样本、事件计数与原日志摘要。未将没有异常栈当成功能证据。
- `layerport` 为独立核心，`layerport121` 使用另行生成的 NeoForge 游戏 API 环境。`neo`、`neo26`、`fabric` 和 `fabric26` 是原生运行时对照。原生结果不计入加载器成功案例。
- `python tests/evidence.py` 校验全部测量摘要、原包身份、关键断言和索引一致性。`python tests/dashboard.py --check` 校验离线检索页。新的真实游戏复跑参见[测试方法](Testing.md)。
