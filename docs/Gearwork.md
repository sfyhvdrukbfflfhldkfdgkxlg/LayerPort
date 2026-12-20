# 八代工坊 · Gearwork

这是一套以机械动力为中心的 **Minecraft Java 1.21.1** 实验整合包。工坊 39 的客户端含 **39 个原包**，独立服务端含 **37 个**。前置库计入文件数。各地的村庄、地牢和地形来自不同年代的内容模组。工业系统可以在同一个存档里传动、供电、加工、搬运和存储物品。八个版本指的是纳入测试的模组来源，实际运行的是一个 1.21.1 世界。

## 开始游玩

1. 已有完整本机实例时，直接打开 `Gearwork39`，双击 `0-工坊手册.html` 可离线查看来源版本、功能及启动提示。另行安装时，运行 `Gearwork39-Setup.exe` 或 `Gearwork39-Setup.jar`，选择新的空目录。仅支持 Windows x64。EXE 需要 .NET Framework 4.8，JAR 需要带 Swing 的 Java 8 或更高版本。请给下载、解压和创建新世界留足空间，建议至少 4 GB。联网安装会从各自的发布源下载文件，在本机构建游戏 API 并验证 SHA-256。不要改动旧存档。
2. 运行 `1-HMCL.cmd` 并用自己的正版账户登录，游戏目录选实例里的 `.minecraft`，版本选 `1.21.1-LayerPort-0.1.0-alpha.6-API121`。建议启用[版本隔离](https://docs.hmcl.net/launcher/isolation.html)，选择 `runtime\21\bin\javaw.exe`，给游戏分配 3 至 4 GB 内存。第一次进入可能需要数分钟。
3. 如只想先检查机器能否启动，双击 `2-Demo.cmd` 可进 Minecraft 自带的[限时试玩](https://www.minecraft.net/en-us/free-trial)。不读取登录凭据，禁用多人游戏和聊天。请选择新世界。试玩本身的时间和模式限制保留。
4. 单独开服用 `3-Server.cmd`。安装器不代为同意协议。阅读 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula) 并同意后，按服务端提示处理 `server\eula.txt`。服务端默认监听 `127.0.0.1`，启用正版验证，禁用 RCON 和查询。输入 `stop` 存盘关服。
5. 退出游戏后可以用安装器中的「校验已有实例」复查二进制、依赖、资源和模组。游戏会改写 `options.txt` 和 `server.properties`，校验不覆盖它们，也不读档案、账号和世界。若要换模组请使用新实例。文件锁会拒绝在变更模组组合后直接打开旧世界。

## 八个来源版本的实测

| 原始游戏版本 | 代表性原包 | 在同一世界里做过的检查 |
|---|---|---|
| 1.7.10 | [WorldEdit 6.1.1](https://modrinth.com/mod/worldedit/version/CW7JWsgU) | 用真实 EditSession 创建 81 格球体，撤销、重做、填充替换 36 格平台，拒绝覆盖箱子，重启复核 |
| 1.12.2 | [Rex's Additional Structures 2.5.0](https://modrinth.com/mod/additional-structures/version/stoSMZ1p) | 转换 183 个模板，按原包生成分支找自然生成的丛林倒木。另放置玛雅神庙，复核 15 个方块实体和 4 份战利品表引用 |
| 1.16.5 | [When Dungeons Arise 2.1.47](https://modrinth.com/mod/when-dungeons-arise/version/OGv8ukkd) | 自然生成 225 个拼图部件的铸造厂。首块模板按旋转核对 6 种材料共 2,952 个方块，抽取宝藏，重启读档 |
| 1.18.2 | [ChoiceTheorem's Overhauled Village 2.9.4](https://modrinth.com/mod/ct-overhaul-village/version/mL9oaPkZ) | 自然生成 132 个部件的沼泽村庄。对照原模板检查村庄及道路的预留高度，读取实体方块，复核布局 |
| 1.19.2 | [Nullscape 1.2.2](https://modrinth.com/mod/nullscape/version/M1tAEtbt) | 在末地 `(-736, -704)` 的存档区块中找到 `nullscape:shadowlands`。文件名含 1.19.3，原发行记录同时明确包含 1.19.2 |
| 1.20.1 | [Terralith 2.5.4](https://modrinth.com/mod/terralith/version/WeYhEb5d) | 转换原包数据和叠加层，在主世界 `(-1152, 512)` 存档中找到 `terralith:skylands_autumn` |
| 1.20.1 | [机械挤出机与末影传输](Forge-1.20.1.md) | 使用两款 Forge 原包，实际过滤圆石、加工铁板、远程送水、断轴和恢复 |
| 1.21.1 | [Incendium 5.4.4](https://modrinth.com/datapack/incendium/version/7mVvV9Th) | 到下界定位废弃塔，保存并核对鞘翅、钻石镐的模型以及鞘翅属性 |
| 1.21.1 | [机械动力 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61)、通用机械、应用能源 2、精致存储、CC:Tweaked 等 | 转速、负载、加工、发电、充能、抽水、库存、脚本、无线通道、渲染、菜单与教学 |
| 26.4 | [Chunky 1.5.120](https://modrinth.com/mod/chunky/version/clZl7fXX)、[Moog's Voyager Structures 5.2.1](https://modrinth.com/mod/moogs-voyager-structures/version/HR51fyq3) | 用 26.4 专版区块任务引擎生成 25 个区块，重启复跑识别全部 25 个。MVS 是作者同时发布给 1.21.1 至 26.4 的通用大包，核对自然水井和原生 26.4 对照 |
| 26.4 | [Towns and Towers 1.13.13](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) 和 [Cristel Lib 3.1.13](https://modrinth.com/mod/cristel-lib/version/v197aEhs) | 仅发布给 26.3 和 26.4。村庄包的 837 个模板保留原始字节。实测自然村庄、配置、战利品和展示框。另有[原生 26.4 交叉验证](Towns-26.md) |

桌面版含前置库与客户端渲染依赖。表中按每个版本选主要项目。前置库、测试辅助模组、小配方和嵌套依赖不用于补足来源版本数。完整清单随实例保存为 `mods.lock.json`，列出文件名、许可证标识、发布链接、支持版本和摘要。项目的 [测试输入锁](../tests/mods.lock.json) 还含未装入此包的对照和失败用例。

## 39 包的组合与限制

相对工坊 33，电力附属改用 Forge 1.20.1 版 Create Crafts & Additions。它与机械挤出机、末影传输和 Power Loader 共用同一套 1.21.1 游戏 API。新增的 Create Connected、Dye Depot、Moonlight、Supplementaries 和 Supplementaries Squared 使用锁定原包。客户端额外包含 Sodium 和 Iris。请使用新实例与新世界，避免同时加载两个版本的同名附属。

[活塞专项测试](observations/carpet-moonlight-39.json)在 Carpet、Moonlight 和 Supplementaries 三个原包下驱动链条、黏液块和蜂蜜块。两排相邻木桶各装 7 个铜锭和 11 个铁锭。分别关闭和开启 `movableBlockEntities`，推动后查询槽位，再在重启和关服后核对区块存档。移动中的突然卸载和其他版本的模组组合仍未覆盖。

### 两种安装器的校验

[安装回执](installation-39.json)列出 EXE、JAR、加载器和文件清单的 SHA-256。两份安装器的清单包含 4,911 项，共 2,078,801,420 字节。重新从已安装的实例生成清单，摘要相同。在 Java 8u514、17.0.21.1、21.0.13.1 和 25.0.5.1 上分别运行安装 JAR 的 `--info` 和 `--verify`，均能读取同一清单并校验完整实例。运行游戏仍需随包提供的 Java 21。

EXE 和 JAR 各自拒绝了五种输入，包括非空目录、相同的来源和目标、错误的清单标记、离线缺少来源和离线来源不完整。两种图形界面均能识别安装器旁边的 `Gearwork39` 实例。实际安装、交叉校验和拒绝错误输入的试验通过命令行执行。

EXE 首次联网安装曾意外中断。复测前将两个未写完的临时分片移到实例外保留记录，随后用相同清单、相同目标和原命令重试，未提供本地来源。恢复后完成下载和两端 API 构建，并通过两种安装器的校验。若安装中断，请先确认原安装进程已退出，再用相同安装器和目录重试。选择其他版本时请另建空目录。

JAR 另从空目录联网安装，未提供本地来源。两份联网实例各有 5,032 个文件。两种安装器都能校验对方的实例。4,960 个共用文件、46 个构建依赖和 16 个中间文件均逐字节一致。其余 10 份处理器日志中，6 份原文相同，2 份仅实例路径不同，另 2 份的输出顺序不同。每套日志共 16,445 行。替换实例路径后逐份排序对照，所有行及重复次数一致。

离线测试在含中文和空格的新目录中进行。先用 JAR 安装并运行服务端和试玩，再用 EXE 从这份带世界、协议标志和测试助手的实例离线复用。新副本没有带入存档、协议同意标志、运行日志或测试模组。两种安装器均拒绝覆盖已完成的实例，并能查出额外模组及改动过的 `demo.args`。恢复试验文件后，两种格式均校验通过。

### 安装后的独立服务端

[首次安装版服务端记录](observations/setup-39-jar-server.json)来自 `3-Server.cmd` 和安装器提供的 Java 21.0.13.1。首次创建自然世界用时 132.188 秒，重启同一世界用时 86.453 秒。两轮退出码均为 0，日志未发现错误。以下读数来自这台测试机，首次远距离生成新地形时有明显停顿。

| 检查 | 首轮 | 重启后 |
| --- | --- | --- |
| 远端压床与传动轴 | 128 格外压出铁板，拆轴停机，接回恢复到 128 RPM | 再次检查停机和恢复，接收 9 件物品与 6,000 mB 水，另一频道保持空闲 |
| 区块预生成 | 25 个新区块，分布在 339 个游戏刻，申请和释放各 25 张票 | 已有 25 个区块，未重新生成或申请票 |
| 最大落后时间 | 31.373 秒 | 2.691 秒 |

关服后直接读取区块文件，四个移动木桶均保有原物品和数量，六只蜂的重力属性均为 0.08。还核对了村庄木桶、物品展示框、下界鞘翅和钻石镐。

[最终安装版复测](observations/setup-dedicated-39.json)在另一个新目录中从 `3-Server.cmd` 启动，两次就绪分别用了 97.594 秒和 60.922 秒，最大落后时间分别为 25.295 秒和 2.028 秒。首轮生成 25 个新区块用了 289 个游戏刻，申请和释放各 25 张临时票。重启后识别了全部 25 个已有区块，无需再次申请。两轮均正常退出，关服读盘复核了区块、木桶库存、蜂箱和跨区块传输。两次试验的后台负载不同，不能用就绪耗时计算加速比例。

[早期候选版](observations/setup-39-watchdog-failure.json)曾在区块任务中触发 120 秒服务端看门狗。alpha.6 保留相同的测试时限，逐刻检查区块的完整状态。[独立区块任务测试](observations/chunky-tickets-39.json)另测了活动中取消、重启复用和带任务关服。两次中断都释放了当时唯一的临时区块票。

### 一小时连续运行

[37 个服务端原包的长测](observations/hour-39.json)在无人登录的自然世界里连续观察 30 轮。共记录 72,053 个自然游戏刻，平均 20.000 TPS。挤出机产出的 453 个圆石均送达 128 格外的箱子。重启后两个工作区继续运行，箱内累计达到 469 个。[性能记录](Performance.md#39-包工坊)列出了启动时间、峰值内存、GC 暂停与测试限制。

### Create 自动测试与协议

完整的 37 个服务端原包加测试辅助模组运行了 [Create 的 64 项 GameTest](observations/gearwork-39-tests.json)，本轮全部通过，包括使用随机配方的精密构件测试。单轮结果不能保证随机配方每次都成功。

[协议实测](observations/gearwork-39-protocol.json)覆盖 5 个频道的 6 个数据包，包括移除列车、列车提示、轨道图请求、工具箱和两次筛选器设置。在本机模拟玩家的菜单中，白名单允许铁并拒绝铜，切换为黑名单后结果相反。数据包长度、摘要和筛选结果均与[原生 NeoForge 记录](observations/protocol-runtime-native.json)一致。

### 安装版客户端

[首次试玩记录](observations/setup-39-jar-demo.json)来自 `2-Demo.cmd` 和隔离的测试观察器。压床以 128 RPM 运转，12 个游戏刻后产出铁板。客户端读到铁板，拆轴后测得 0 RPM，接回后恢复。挤出机的存档含 24 个玄武岩。另核对了 Power Loader 的 3 个图标和 12 个网格顶点。

实际打开了 10 个 JEI 配方页面，电力和挤出机各 5 个。将传输器从频道 0 改为 3，返回主菜单再进入同一世界后，频道仍为 3，10 条配方均能读回。两次退出保存分别用了 3.517 秒和 7.955 秒。

[最终安装版试玩](observations/setup-demo-press-39.json)再次测得 128 RPM 压床在 12 刻后产出铁板，挤出机完成全行程，存档中读到 12 个玄武岩。两次试玩的世界时间分别为 762 刻和 549 刻，玄武岩数量是各自退出时的库存。复测仍能打开 10 页配方，重进后读回频道 3 和全部 10 条配方。两次保存分别用时 3.055 秒和 8.309 秒。

本次使用 Sodium 与 Iris，未启用外部光影。驱动在探测 GLSL 4.60 和 4.50 时报告了两次编译失败，未记录 OpenGL API 调用错误。测试覆盖上述机器、界面和读档，不包含正版账号登录或远程联机。

### 扩展色物品的显示问题

**部分 Dye Depot 扩展色物品在界面中显示黑紫棋盘格。** [工坊 39](observations/gearwork-39-palette.json)在隐藏的试玩主菜单里调用游戏的物品绘制接口。16 个扩展色共 464 个图标均与同一黑紫棋盘格的像素摘要一致。29 个红色对照均有可见图案，且没有一个与棋盘格相同。测试没有逐一放置世界中的方块。

| 原包 | 检查的物品 | 受影响的扩展色图标 |
|---|---|---:|
| Refined Storage | 控制器、线缆、网格、输入器、输出器等 21 类 | 336 |
| Create | 邮箱、座椅、桌布、工具箱、阀门手轮 | 80 |
| Supplementaries | 遮阳篷、彩旗 | 32 |
| Supplementaries Squared | 袋子 | 16 |

资源加载时有 496 条模型警告。除物品外，还有 16 个手轮方块模型和 16 个工具箱盖模型。另有 6 个红色对照的粒子纹理查询也返回缺失标志，但实际图标有内容。两个指标分开记录。

[精简 LayerPort](observations/palette-21-layerport.json)和[原生 NeoForge 21.1.268](observations/palette-21-native.json)均使用上述四个模组、Dye Depot、Moonlight 与同一观察器。两组也各有 464 个扩展色图标显示棋盘格。三个测试均列为待核查。若需要可靠识别这些物品，可优先使用已验证的红色变体。

## 33 包的历史实测结果

[一小时生产线与重启](observations/hour-33.json)在 30 个自然观测窗口累计运行 3,602.999 秒、72,060 刻。挤出机经频道 4 向 128 格外送达 454 个圆石，每轮与产出累计数一致。重启后自动恢复强加载，下一轮累计达到 469 个。压床、6,000 mB 水、发电和 AE2 充能的磁盘读数也已复核。详见[性能与内存](Performance.md#33-包工坊)。这是零玩家测试。

[两轮服务器测试](observations/gearwork-33.json)使用 31 个原始模组。两次进程分别在 112.735 和 66.344 秒就绪，均正常退出。挤出机产出 23 个圆石。末影传输在 128 格外带动压床，接收 9 张铁板和 6,000 mB 水。Chunky 首次生成 25 个区块，重启识别全部 25 个。验证涵盖下界塔楼及专属物品。连续生成远处地牢、村庄及下界区块时，最大落后 41.876 秒，重启后最大为 2.435 秒。建议逐个前往远处结构，一次只生成一个选区。

[联网安装副本](observations/setup-dedicated-33.json)从空目录安装，独立服务端两轮就绪分别用时 86.407 秒和 51.859 秒，均正常退出。[安装版试玩](observations/setup-demo-press-33.json)核对转速、压床、成品、挤出机和末影传输器。退出后存档里有 1 张铁板和 9 个玄武岩，传输器频道为 3。[普通客户端](observations/live-gearwork-33.json)和[测试光影](observations/shader-gearwork-33.json)也分别检查了五个实际渲染的挤出配方和落盘的 JEI 历史。

[机械动力自带 64 项测试](observations/gearwork-33-tests.json)全部通过。[本机协议检查](observations/gearwork-33-protocol.json)比对了五个通道中的六种载荷与两种物品过滤模式，尚未验证两位正版玩家的远程登录。[混合生产线](observations/gearwork-33-transfer.json)将挤出机、漏斗、频道 4 和 128 格外的箱子串起来。三轮各产生 15 个圆石，重启后的箱子总数为 45 个。

[同一进程再次进入](observations/gearwork-33-rejoin.json)覆盖游戏的备份提示。选「备份并进入」后，备份的 32 个条目通过 ZIP 校验，原存档时间为第 462 刻，第二次退出为第 569 刻。核对世界设置、配方归属和频道。实际游戏如出现此提示，建议保留备份。

[安装验证摘要](installation.json)可核对安装器、原包清单、加载器和 HMCL。Gearwork33 的清单含 4,899 个文件，共 2,027,366,827 字节。使用有 EULA、日志和存档的测试副本离线安装时，复制检查确认接收端为干净实例。再次安装到已有实例会退出。验证也能识别额外的模组文件和改动过的启动参数。

## 32 包的历史实测结果

[一小时长测](observations/hour-32.json)中，同一构建的 30 个服务端原包在 30 个自然观测窗口运行 3,602.768 秒，推进 72,056 刻。每轮通过了机械冲压、水和能量传输、AE2 充能及磁盘检查。第二个进程从存档自动加载两个工作区，又完成一轮。仅使用本机零玩家测试。详见[性能与内存](Performance.md#32-包工坊)。

[独立服务端](observations/gearwork-32.json)使用 30 个原包，在主世界建立两间相隔 128 格的工坊，并用相同存档启动第二个 JVM。两次分别在 95.969 和 71.422 秒后就绪。集中生成远处区块时曾落后约 25 秒。两次均正常关服，日志无 ERROR 或 FATAL。

- 传动、冲压、水泵、通用机械的储水和储能、AE2 充能、CC 读数和精致存储的物品进出均由机器数据和停服存档复核。Fabric 脚本拆下并装回传动轴，另一端的压床随之停转和恢复。
- [机械动力的 64 项自动测试](observations/gearwork-32-tests.json)逐项通过，测试名称和模板与[原生清单](observations/create-tests-native.json)一致。集中布置测试装置时最大一次落后约 13.7 秒。[五通道的六个网络包](observations/gearwork-32-protocol.json)与过滤菜单和[原生对照](observations/protocol-runtime-native.json)完全一致。没有用真实账号验证多人同步。
- [默认画面](observations/live-gearwork-32.json)和[测试光影](observations/shader-gearwork-32.json)分别记录 116 和 101 帧。恢复传动后压床 128 转/分、齿轮 −128 转/分，两个存档的置物台上各有一张铁板。启用专用测试光影时，七个采样时点各读到 192 个预期颜色标记。原包切换渲染路径后不使用 Flywheel 实例化。测试显卡不支持两次高版本 GLSL 探测。未记录 OpenGL API 调用错误。
- [第一次整包测试](observations/gearwork-32-frame-before.json)含八条附着实体坐标错误。修正模板实体放置后，地中海村庄 74 个部件、首块模板抽查的 990 个方块、另行放置的战利品桶和四种朝向的时钟展示框都完成了重启验证。村庄仍有一处 `villager_bishop` 拼图池引用无法解析，可能影响装饰。

### 从安装器到存档

[安装验证摘要](installation-32.json)记录安装器、原包清单、加载器和 HMCL 的校验结果。安装器 `Gearwork32-Setup.exe` 在独立新目录从发行源下载并在本机生成 API，共校验 4,897 个清单文件、2,018,596,168 字节。安装后的缓存、临时文件与游戏创建的数据会另外占用磁盘空间。

| 安装后直接执行的入口 | 观测结果 |
|---|---|
| [`3-Server.cmd`](observations/setup-dedicated-32.json) | 首次 85.344 秒、重启 53.813 秒就绪。预生成 25 个区块，重启识别已有 25 个。重读工业数据、战利品和四个展示框。首轮大范围生成时最大一次落后约 22.4 秒 |
| [`2-Demo.cmd`](observations/setup-demo-press-32.json) | 试玩副本额外加载观测工具，135 帧，压床 128 转/分，5 个可视对象，实际存档铁板 1 张 |
| HMCL 3.17.3 | 在隔离的配置目录调用启动器自己的版本解析器，识别两个版本、98 个库和唯一的 LayerPort 入口。未用账号登录 |
| 安装器离线复用 | 从使用过的测试实例创建新副本，原版本和哈希全部匹配。新副本不含测试世界、账号、配置、协议同意文件和观测助手。重复覆盖、多余模组与被改写的启动参数均被拒绝 |

服务端的协议标志、端口、种子 314159265 和看门狗调整只在独立测试目录设置。交付实例没有接受协议，没有测试世界，也没有测试辅助模组。

## 早先的 30 包对照

[30 包组合的服务端记录](observations/gearwork-30.json)包含两次独立 JVM 运行。安装前的测试进程在 122.359 和 69.844 秒后就绪。连续定位、强加载六处远距地形时，首轮最大滞后 92.35 秒。地形密集区第一次生成会有显著卡顿，建议小范围逐步预生成。不要把上述时间当作其他机器的启动保证。

- [机械动力 64 项原包测试](observations/gearwork-30-tests.json)全部通过。批量布置时游戏曾落后约 24.7 秒。[六个包和过滤菜单](observations/gearwork-30-protocol.json)与[原生对照](observations/protocol-runtime-native.json)匹配。这些测试添加了只用于记录和驱动的辅助模组。
- [Fabric Carpet 1.4.147](https://modrinth.com/mod/carpet/version/f2mvlGrg) 与机械动力、末影传输在同一世界中工作。Scarpet 读到 128 格外的机械压床，移除传动轴后转速降为零，接回后恢复 128 RPM。另测方块更新开关和链条、黏液块及蜂蜜块的六组活塞动作，[原生 Fabric 结果](observations/carpet-piston-native.json)相同。
- [默认画面](observations/live-gearwork-30.json)和[测试光影](observations/shader-gearwork-30.json)均在官方限时试玩中验证冲压和恢复，光影测试逐帧核对自编着色器和真实压头绘制。交付实例默认关闭光影，未安装测试助手。
- [另一组 26.4 服务器](observations/voyager-26-mixed.json)使用相同 MVS 原包与 26.4 Fabric 结构库、Carpet、Chunky 及 1.21.1 NeoForge Clumps 等。水井位置和 34 个方块的检查与[原生 NeoForge 参考](observations/voyager-26-native.json)相同。这组没有机械动力。

## 在新的测试世界试一试

1. 在 HMCL 中使用自己的正版账号进入新建的创造模式世界。授予自己命令权限。可使用种子 `314159265` 对照记录。限时试玩可能不提供这些操作。
2. 搜索机械动力的机械压床，在物品上按住 W 查看思索。用水车或创造马达带动轴，从侧面接上压床，压床下留一格给铁锭，下面放置物台。投放铁锭，确认产生铁板。拆开传动轴后再投料，检查机器确实停转。
3. 输入 `/script run print(123456+234567)`，预期结果为 `358023`。可以用 `/script run print(block(x,y,z))` 读取压床，将三个坐标替换为整数。
4. 选择一处周围为空气、所在区块已加载的位置。例如在 `6 200 6` 附近检查没有其他建筑后，用 `/we6 sphere iron_block 2 6 200 6` 创建球体，再执行 `/we6 undo` 和 `/we6 redo`。编辑器会拒绝未知材料和方块实体。不要用撤销替代存档备份。
5. 用 `/locate structure mvs:small_tower_well` 查找水井，或用 `/locate structure dungeons_arise:foundry` 寻找铸造厂。第一个命令完成并加载完周边地形后再执行下一个。
6. 用 `/chunky start square 2648 2392 32` 在当前维度预生成一个方形区域。用 `/chunky progress` 查看进度，用 `/chunky cancel` 中止。结束后正常退出，重开同一世界，再次执行时已有区块应被辨认出来。

在[离线检索页](Report.html)中选择「当前整包」，可对照独立服务端、图形测试、早期失败和重试记录。

### 30 包的一小时与重启检查

[一小时测试](observations/hour-30.json) 使用相同加载器和 28 个服务端原包，30 个自然观测窗口累计 72,056 刻。每轮实际冲压铁锭并重新核对水、供电和充能结果。重启后两个实验区自动加载，存档中的设备和产物通过复核。测试没有在线玩家。内存变化、首次重启失败和修正见[性能记录](Performance.md#八代工坊的自然运行)。

### 30 包的联网安装副本

[直接运行安装版服务端](observations/setup-dedicated-30.json)在两轮中分别用 149.422 和 107.000 秒就绪。测试在独立副本中设置了临时端口、固定种子和 120 秒看门狗阈值。分批定位时单次最大日志滞后约 15.6 秒。机器负载、参数与上一轮不同，不宜据此计算加速比例。重启后核对了 1.16.5 原始模板中的幻术师和 8 个蜂箱中的 6 只蜜蜂。它们的重力基础值均为 0.08。

[安装版客户端](observations/setup-demo-press-30.json)调用原装 `2-Demo.cmd`，在独立目录额外放入观测模组。实际压床 128 RPM、反转齿轮 −128 RPM，满行程，5 个可视对象，存档中产出一张铁板。OpenGL API 错误为零，同时仍记有两条着色器语言版本探测错误。未使用账号。

[安装核验记录](installation-30.json)可核对安装器、加载器、清单、HMCL 和离线复用试验。4,892 项对应 2,010,721,784 字节的计划文件，运行缓存和生成的新世界另计。HMCL 3.17.3 自身的目录解析器找到两个版本、父版本 1.21.1、98 个库声明和唯一的 LayerPort 主类。离线复制时原测试实例已有世界、协议标志和客户端测试助手，新实例未带入这些内容。附加未知 JAR 或改动 `demo.args` 会导致完整性校验失败。

## 早先的 29 包对照

[同一独立服务端两次启动](observations/gearwork-29.json) 使用 27 个未修改的顶层 JAR。客户端另外安装 Sodium 与 Iris。[联网安装后运行快捷方式](observations/setup-dedicated-29.json) 重复了同一组测试。创建独立的自然世界，种子为 `314159265`。测试使用控制台放置两间有封闭外壳的工作间，避免地形盖住实验设备。地形测试按世界原生成结果取样。手工放置的玛雅神庙与自然生成样本单独记录。

- [原生工业对照](observations/gearwork-base-native.json)和 [LayerPort 工业组合](observations/gearwork-base.json) 验证机械网络、交流发电机、能量立方与充能器、切片和挤压加工、Lua 读取、精致存储跨重启导出。
- 两个强加载区块相隔 128 格。动力断开变成 0 RPM，接回后远端机械压床恢复到 128 RPM。9 件物品和 6,000 mB 水经各自传输通道到达目标，检查旁路通道为空。日志和存档分别核对。
- [64 项机械动力原包测试](observations/gearwork-29-tests.json) 使用原包 GameTest 定义和本地测试报告器，全部通过。批量布置时记录过一次约 26 秒的主线程滞后。[六包与过滤菜单](observations/gearwork-29-protocol.json) 的结果与 [原生对照](observations/protocol-runtime-native.json) 相同。没有真实远程账号登录。
- [单人世界](observations/live-gearwork-29.json) 和 [启用测试光影](observations/shader-gearwork-29.json) 都验证了真实冲压和存盘。测试光影是项目自编的识别图案，正常安装默认关闭光影。[安装版思索](observations/setup-demo-ponder-29.json) 通过真实试玩入口完成 471 个场景刻。测试辅助模组只加入一次性的测试副本。
- [原生 26.4 MVS](observations/voyager-26-native.json)、[26.4 运行 Fabric 版 Chunky](observations/chunky-26-fabric.json) 与 [1.21.1 运行 26.4 版的任务](observations/chunky-26-on-21.json) 分别列出，不能相互代替。

## 与原生仍有差别的地方

- 1.21.1 游戏补丁和平台 API 来自 NeoForge 21.1.268。LayerPort 独立控制发现、依赖、类转换、初始化和游戏入口。旧平台内容通过选择性转换进入目标游戏，尚未复现每个旧事件和配置界面。
- WorldEdit 的原始编辑引擎通过 `/we6` 接入方块和历史记录，只有有限材质、设置、替换、球体和撤销重做。保护方块实体，限制区域大小。旧式全套命令、剪贴板和脚本没有覆盖。
- Terralith 2.5.4 将部分豹猫和美西螈列入与实体注册时不同的生成分类。NeoForge 在进入世界时会报告警告。保留原包的生成表，尚未验证各群系的实际刷怪率。
- 旧世界生成使用目标版高度、模板系统和群系标签。1.12.2 的旧群系判断以及部分地基填充会与原版不同。铸造厂原模板有两个连接点引用未定义的 `foundry_corridor_gears` 池，原版 1.16.5 至 1.21.1 多个发行包都保留这一情况。保留游戏警告，没有虚构部件。Nullscape 的旧拼写 `obsidiann` 按后续同一结构数据转换成 `obsidian`。原始 JAR 不改写。
- Chunky 的原始 26.4 Java 25 选择器与任务代码运行在单独的 Java 25 进程。游戏世界和所有存档读写由 1.21.1 Java 21 进程管理。提供 `/chunky start square 2648 2392 32`、圆形、进度及取消，限当前维度。尚未覆盖完整的上游命令、权限扩展或 26.4 FML 入口。
- 游戏版本仍是 1.21.1。26.4 直接运行机械动力 6.0.10、任意旧模组、全套账号联机、Android、第三方光影和显卡组合仍需单独验证。
