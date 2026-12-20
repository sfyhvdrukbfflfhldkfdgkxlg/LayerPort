# 测试与复现

运行命令前在独立测试账户或受控环境中准备完整发行包。以下示例从项目根目录执行，测试 CLI 使用 Python 3.11 以上的标准库。Java 由 `JAVA8_HOME`、`JAVA17_HOME`、`JAVA21_HOME`、`JAVA25_HOME` 分别指定，未指定时从 PATH 取 `java`。编译测试辅助代码时需在 PATH 中提供 JDK 21 或以上的 `javac`。测试使用可信的原厂游戏和锁定发行件。测试世界会被命令主动修改。

## 先核对包与记录

```powershell
python tests/installation.py dist/layerport-0.1.0-alpha.6.jar
python tests/matrix.py list
python tests/evidence.py
python tests/machine_checks.py
python tests/receipt.py
python tests/gearwork_receipt.py
python tests/expedition_receipt.py
python tests/dashboard.py --check
python tests/perfreport.py --check
python tests/chunk_checks.py
python tests/receipt_checks.py
```

运行 `receipt_checks.py` 会先校验实际记录，再逐项修改内存中的副本，检查数据丢失或被替换时能否报错。默认检查 18 种变化，涉及构建与原包摘要、Fabric 对照、机械动力副产物、渲染标记、菜单状态、网络包、跨版本转换记录、拼接池警告、钥匙和附魔。加上 `--installers 'D:\Downloads\Expedition'` 可对照本版 JAR 和 EXE 再检查 6 项。两组检查均不改动原文件。`release.py` 会在打包前运行不依赖安装器的检查。

`installation.py` 对实际 JAR 做内嵌散列、许可、安装目录、防覆盖、继承参数、九种目标和两种端别的检查。`evidence.py` 核对原包锁、运行摘要、测试数目、退出状态、存档散列与公开索引之间的一致性。三项回执检查分别核对早期工坊、工坊 39 与 26.1.2 远行的安装器、启动器和实机记录。`perfreport.py` 重新计算基准表。重跑实机验证须使用下文的独立试验。

[构建工作流](../.github/workflows/ci.yml) 在 Java 21 与 25 构建核心版，在 Java 21 准备 1.21.1 的补丁输入，随后用 JDK 25 按各自字节码版本编译三套适配器。CI 不会启动游戏或接受 EULA。请将工作流的构建结果与本地实机报告分开阅读。

## 26.1.2 远行

使用完整构建、Java 25 和新的测试目录。下列服务端命令只适合已阅读并接受 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula) 的操作者。两个服务端场景都默认关闭后重新启动一次。看到初次就绪提示时不要提前打断保存。

```powershell
python tests/matrix.py fetch tavern-2612-keys expedition-2612-cross expedition-2612-cross-client
python tests/matrix.py run tavern-2612-keys --lab .build/runs/keys-2612 --accept-eula
python tests/matrix.py run expedition-2612-cross --lab .build/runs/terrain-2612 --accept-eula
python tests/explore.py --case expedition-2612-cross-client --lab .build/runs/shaders-2612 --loader dist/layerport-0.1.0-alpha.5.jar --cache .build/game-cache --mods .build/originals --shaders
```

图形检查需要本地可用的 OpenGL 环境。测试光影输出固定标记，观察器读取两个世界帧和可见区块，并在退出后检查试玩存档。安装版的默认光影设置、原包清单与两次服务端启动由独立的[安装回执](installation-2612.json)和[安装器说明](../installer/Expedition-26.1.2.md)关联。首次运行游戏只在本机下载上游数据。

### 26.1.2 的原生 Fabric 对照

使用上面同一份 Java 25 和游戏缓存。缓存的 `game/26.1.2/server.jar` 必须与[原版清单](../src/main/resources/games.json)一致。可先运行上方的服务端试验准备该文件。`fabric_server.py` 按 [Fabric 服务端配置](https://meta.fabricmc.net/v2/versions/loader/26.1.2/0.20.1/server/json)锁定的顺序下载七个库。已有缓存时可以加 `--offline`。只在同意 EULA 后执行 `benchmark.py`。

```powershell
python tests/matrix.py fetch carpet-2612 --mods .build/originals
python tests/fabric_server.py --cache .build/game-cache --native .build/native
python tests/benchmark.py --accept-eula --lab .build/runs/bench-2612 --native .build/native --cache .build/game-cache --loader dist/layerport-0.1.0-alpha.5.jar --mod .build/originals/fabric-api-0.155.5+26.1.2.jar --mod .build/originals/fabric-carpet-26.1+v260402.jar --carpet --boots 3 26.1.2 layerport fabric612
python tests/perfreport.py --source .build/runs/bench-2612 --write .build/runs/bench-2612/measurements.json
```

每个环境单独建档。执行顺序逐轮反转。每次测量都读取本机回环状态、复查金块是否存在，记录自然速率和千刻冲刺，再用相同的脚本和方块操作检查 Carpet。报告仅保留统计值和摘要。分享数据前检查命令是否成功，不要公开原始日志或存档。

### 26.1.2 的酒馆区块加载

使用已有的游戏缓存、13 份原包和 Java 25，核对安装版酒馆附近同一区域的加载方式。在同意 EULA 后运行。需要四次独立服务端启动和四个全新的测试世界。

```powershell
python tests/chunk_batches.py --accept-eula --lab .build/runs/chunks-2612 --loader dist/layerport-0.1.0-alpha.5.jar --cache .build/game-cache --mods .build/originals
```

每次先在主世界原点执行 `locate structure #nova_structures:taverns`，确认坐标后再计时。脚本逐个查询区块是否加载，每批等待游戏时钟推进，最后保存、关服并读回区域文件。数据保存在本次试验目录的 `results.json`，顺序为整片、分行、分行、整片。`tests/perfreport.py --check` 将交付版记录与安装实测的原包、加载器、酒馆布局及实际方块读数对照。

试验期间请勿在同一目录同时启动两个脚本。每轮通过日志和存档复查后，脚本会原子替换 `results.json`。若电脑重启或某轮失败，请先确认原服务端已经退出，再在原命令末尾加 `--resume`。脚本检查 Java、环境选项摘要、加载器、模组及运行顺序，复读已完成的测试。中断的目录会保留，重试从新世界开始。缺少运行时摘要的早期记录只支持只读复查。

仅检查自己保留的测试目录时使用下面的命令。它会从每份日志提取强制加载坐标、25 处加载应答、每批游戏刻和落后警告，然后重新解析区块、酒馆和群系。缺少任何轮次都会返回非零退出码。墙钟耗时和回环延迟来自运行时测量，无法仅靠日志还原。

```powershell
python tests/chunk_batches.py --lab .build/runs/chunks-2612 --audit
python tests/chunk_checks.py --lab .build/runs/chunks-2612
```

`chunk_checks.py` 不带参数时使用临时测试数据检查中断、重试、输入变化及未授权启动处理。指定 `--lab` 后还会复读四轮实机结果，分别在内存中修改日志摘要、存档摘要、游戏刻数、落后警告和酒馆部件数，验证检查程序能够识别这五种变化。不会修改原始日志和存档。

## 实例矩阵

[场景表](../tests/cases.json) 指定目标、原包列表、探针和是否启用 API。[模组锁](../tests/mods.lock.json) 提供发布 ID、作者发布的 SHA-512、独立 SHA-256、尺寸、适用版本和来源。在 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula) 可接受的前提下，`--accept-eula` 明确授权在本次全新试验目录中写入同意标记。日常安装命令不会写入。每次更换一个全新 `--lab` 路径。

```powershell
python tests/matrix.py fetch create factory expanded-24
python tests/matrix.py run create factory expanded-24 --lab .build/runs/factory01 --accept-eula
python tests/matrix.py run control-1.21 fabric-mixed control-26 modern-mixed --lab .build/runs/mixed01 --accept-eula
python tests/matrix.py run worldgen --lab .build/runs/worldgen01 --accept-eula
python tests/matrix.py run wires-16 wires-18 --lab .build/runs/height01 --accept-eula
python tests/matrix.py run empty-1.7.10 empty-1.12.2 empty-1.16.5 empty-1.18.2 empty-1.19.2 empty-1.20.1 empty-1.21.1 empty-26.4 --lab .build/runs/empty01 --accept-eula
python tests/matrix.py run create-client factory-client-24 sodium-iris client-pack --lab .build/runs/client01
```

默认原包放在 `.build/originals`，缓存放在 `.build/game-cache`。`--mods` 和 `--cache` 可分别替换。`--offline` 强制加载器与测试脚本使用已有输入和散列校验，不限制第三方模组自己的网络行为。场景列表包含探索性测试，用例出现在列表里不表示它已通过。独立服务端只开本机临时端口，启用正版验证，关闭 RCON 和查询服务。默认引导两次，每次都用新的 JVM。

| 机制 | 直接观测及反面检查 |
|---|---|
| 世界重启 | 写入金块，保存、停止、重开，验证相同位置与 `level.dat`。旧版读取出生点坐标 |
| 旧配方及跨生态数据 | 在自动合成器里放入真实材料，脉冲驱动，检查箱子里的鞍、铁马铠和 9 个黏液球。检查熔炉和烟熏炉中皮革。空模组世界用相同配方做对照 |
| 农田、实体、方块标签 | 检查上方放石头时的农田状态、苦力怕事件结束后的玻璃、泥土是否在末影人可拿取标签中。末项只证明标签 |
| 高度及红石 | Y 为 −25、70 和 281 的电路线，Y 为 6 的哨兵方块，重复三次通断和中继器、红石灯状态，重启后再次检查 |
| 注册、燃料与经验 | 使用实际放置、掉落、漏斗、燃料、出料与经验球 NBT。独立检查掉落与数量，重启后重新读取 |
| 数据与命令 | 重新加载数据包，核对进度加载消息，再运行配方和模组命令。装有 Carpet 的场景还执行脚本与规则命令 |
| 机械动力 | 见 [完整测试方法](Create-1.21.1.md)。在同一世界测方块实体和生产结果，重启检查，关服后独立解码区域文件 |
| 地形 | 使用正常世界生成器与固定种子。定位 Terralith 生物群系及 Structory 自然结构，解压区块 NBT 并查调色板和结构起点，此外另测直接放置的结构模板 |
| 网络 | `status.py` 对真实回环端口做服务端列表握手、解析版本、零玩家计数及 ping 数据往返。与登录、模组配置协商或玩家操作的连接须分开验证 |
| 客户端 | `client.py` 对官方客户端类路径使用 `-Xverify:all`。普通探针不初始化主游戏，注册探针另执行真实构造与注册。`graphics.py` 使用隐藏的本机 OpenGL 上下文，范围见机械动力报告 |

### 重复运行与稳定性

```powershell
python tests/matrix.py run soak soak-24 --lab .build/runs/load01 --accept-eula
python tests/matrix.py run hour-24 --lab .build/runs/hour01 --accept-eula
python tests/matrix.py run gearwork-33-hour --lab .build/runs/gear-hour01 --accept-eula
python tests/persistence.py .build/runs/factory01/expanded-24
```

加速测试第一轮 12 个循环，重启后 2 个循环。每轮重新加载、计数、取走之前的成品、更换置物台、重新投入一枚铁锭，然后加速 12,000 刻，检查传动、能量、水量、已充能水晶、回环状态、保存和区块数据。`hour-24` 和 `gearwork-33-hour` 按自然游戏时钟运行，每轮持续监测 120 秒，共 30 轮，另有短重启检查。后者需要 Java 25 运行原始 Chunky 任务引擎，游戏仍由 Java 21 运行。每轮直接读取强加载清单，重启后不补发加载命令。两类测试分别记录耗时、游戏刻与进程内存指标。支持 GC 日志时另记录回收后堆观测，不主动触发 GC。单机短试验不能排除长期泄漏、死锁或存档损坏。

## 如何判断失败

每个场景有 `trial.json`，外层有汇总 `results.json`。首先看状态与 `reason`，再看相应的 `boot-N.log`、`verify.log` 和 `.layerport/report.json`。日志中的 ERROR、FATAL、异常退出或断言超时不能按通过报告。警告需结合原生同版本的同一原包和用例检查。诊断时保留第一次根因，检查依赖、源版本、字节码和端别，再用新目录复现。不要直接在已发生错误的存档上替换 JAR 或删除保护标记。

- `gametests.json` 逐项记录原模组测试名、结构、耗时、结果和失败原因。`status-N.json` 只反映协议状态。
- `kinetics-N.json`、`industry-N.json`、`extensions-N.json` 记录设备读数。`storage-N.json` 来自退出后的区块，`terrain-N.json` 记录自然地形和结构。旧批次可对最后一轮运行 `persistence.py` 独立检查。
- `endurance-N.json` 记录每次循环。`benchmark.py` 使用单独的基准环境，见 [性能测试](Performance.md)。
- [公开观察](observations/) 包含抽取的数值、日志摘要、输入与原始报告摘要。原始存档、完整日志、第三方档案和本机用户路径留在隔离环境。散列可检查一致性，未作第三方认证。

## 经验球从存盘到拾取

`migrate-clumps`、`clumps-fabric-21-full` 和 `clumps-forge-20-on-26` 先检查三种经验球合并后的总值和原始面额，再关闭游戏，解码实体区块并重启。`clumps-empty` 为独立三球对照。Fabric 版本需要相应的目标端 Fabric API。`pickup-` 各用例还会在第二次启动后调用实际 `playerTouch`，用未加入玩家列表的临时 `ServerPlayer` 观察物品损伤、玩家经验和实体移除。第一组在读盘后拾取，后两组重新召唤并合并。测试不连接账号。

需要 JDK 25、已缓存的目标服务端和构建产物。目标端为 1.21.1 时，先执行一次 `create` 以准备命名编译类路径，拾取试验本身使用基础运行模式。以新隔离目录执行，接受协议的条件与上文相同。

```powershell
python tests/matrix.py run clumps-empty migrate-clumps clumps-fabric-21-full --lab .build/orb-archive --accept-eula
python tests/matrix.py run pickup-26 pickup-21-on-26 pickup-fabric-21-on-26 pickup-forge-20-on-26 pickup-fabric-20-on-26 --lab .build/orb-pickup26 --accept-eula
python tests/matrix.py run pickup-21 pickup-forge-20-on-21 pickup-fabric-20-on-21 --lab .build/orb-pickup21 --accept-eula
```

## 两款旧 Forge 附属

按[挤出机与末影传输说明](Forge-1.20.1.md)获取对照环境。原生对照要求使用独立安装的 Forge 47.4.29 根目录，`--forge-control` 只接收列明的 1.20.1 用例。所有 `--lab` 路径必须为新的测试目录。服务端测试须先同意协议。

```powershell
python tests/matrix.py run extruder-20-forge transmission-20-forge --forge-control D:\Tests\Forge47 --lab .build/runs/f47 --accept-eula
python tests/matrix.py run extruder-20-upgrade transmission-20-upgrade transmission-20-chunks transmission-20-packets --lab .build/runs/addons --accept-eula
python tests/gui.py --case extruder-20-jei-client --machine --lab .build/runs/extruder
python tests/gui.py --case transmission-20-client --machine --lab .build/runs/tx
```

## 八代工坊回归

同意协议后在新的测试目录执行。服务端和客户端都需要完整 API 构建，准备 Java 21 与 25。对照整合包的游戏目标为 1.21.1，Chunky 子进程使用 Java 25。图形试验需要真实的桌面、显卡驱动及游戏资源。一次只运行一个完整游戏进程。

```powershell
python tests/matrix.py fetch gearwork-33 gearwork-33-client natural-hives voyager-26-fabric voyager-26-mixed
python tests/matrix.py run gearwork-33 --lab .build/runs/gw33 --accept-eula
python tests/create_suite.py --include gearwork-33 --lab .build/runs/gt33 --accept-eula
python tests/create_output.py .build/runs/gt33/layerport121
python tests/create_suite.py --include gearwork-33 --protocol --lab .build/runs/net33 --accept-eula
python tests/gui.py --case gearwork-33-client --machine --lab .build/runs/gpu33
python tests/gui.py --case gearwork-33-client --machine --rejoin --lab .build/runs/rejoin33
python tests/gui.py --case gearwork-33-client --machine --shaders --lab .build/runs/iris33
python tests/matrix.py run natural-hives --lab .build/runs/mobs --accept-eula
python tests/matrix.py run voyager-26-fabric voyager-26-mixed --lab .build/runs/voyage --accept-eula
python tests/matrix.py run gearwork-33-hour --lab .build/runs/long --accept-eula
```

测试用的命令由服务端控制台执行。`gearwork.py` 在两个已加载区块内围出具有确定空气间隙的工作间。`fabric_rules.py` 将机械网络中的轴拆掉再接回，比较真实压力机转速。`terrain_versions.py` 使用原版定位命令和独立读取的 Anvil 数据核对自然地形。强制放置的玛雅神庙、幻术师和塔楼单独记录。测试封住蜂箱出口，以便跨重启核对相同的六只蜜蜂。它们没有用于证明自然生成。

`--machine` 依次运行冲压、挤出、JEI 和传输器界面，退到主菜单再关游戏。按文件读取 `config/jei/world/local/Demo_World/lookupHistory.json`，要求所有记录与实际渲染的五种配方一致。`--rejoin` 在同一进程再次进入这个试玩世界，核对传输器的频道，要求 JEI 解析出的五个配方与第二个客户端世界的配方对象逐个相同，且两次世界的编解码器相互独立。两次退出都要释放 30 个频道映射。

`gearwork-33-hour` 执行冲压、能量、流体、充能与跨区块生产。旧挤出机过滤圆石并停机计数，漏斗把圆石送入频道 4，每轮核对 128 格外箱子中的累计值。可使用 `gearwork-33-transfer` 缩短为两轮加重启一轮。每轮刷新数据包、替换铁锭并计时，在自然刻循环中发出状态请求，保存后核对方块实体与进程统计。若只检查加载成功，不能得出长时运行结论。

## 在 Windows 验证安装器

`installer/build.py` 从已有的开发缓存生成安装目录清单，需要相同平台、已验证的资产、游戏、模组和派生 API 输入。运行发布的 EXE 无需这份缓存。安装器源文件和输入格式见[构建说明](../installer/README.md)。

```powershell
python tests/setup_formats.py --jar dist/Gearwork39-Setup.jar --exe dist/Gearwork39-Setup.exe --lab .build/runs/formats39 --source 'D:\Games\Gearwork39'
python tests/setup_formats.py --jar dist/Gearwork39-Setup.jar --exe dist/Gearwork39-Setup.exe --lab .build/runs/formats39 --runtimes
python tests/installed.py --from-formats --setup dist/Gearwork39-Setup.jar --lab .build/runs/formats39 --machine --accept-eula
python tests/installer_copy.py --setup dist/Gearwork39-Setup.exe --source ".build/runs/formats39/测试 Install" --lab .build/runs/copy39
```

第一条命令需要同一清单版本的完整来源实例。先阅读并同意 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)，再执行带 `--accept-eula` 的步骤。

1. 用 JAR 在新目录安装，再用两种格式交叉校验。
2. 在运行游戏前，为上文列出的四个 Java 版本设置对应环境变量，用 `--runtimes` 在同一目录分别运行安装 JAR 的 `--info` 和 `--verify`。每项都记录实际 Java 版本和输出摘要。这个测试不使用旧版 Java 启动游戏。
3. 从尚未运行过游戏的测试实例生成干净文件摘要，再测试 HMCL、独立服务端和客户端。
4. 验证 EXE 从运行过的实例中只复制包内文件。生成回执时还会用安装 JAR 复核这个 EXE 副本。

在慢速 USB 磁盘上，可以为第四步追加 `--timeout 10800`，将每个安装器操作的等候上限从 1,400 秒延长到 3 小时。此选项只影响安装和校验命令，服务器看门狗的设置保持不变。

`installed.py` 会**在全新 QA 副本内写入协议标志、修改种子和临时端口、放入测试模组并创建世界**。不要传入正式实例。它调用 HMCL 自身的目录与继承解析器，再运行服务端两轮和安装版试玩快捷方式。单独运行安装测试时，可省略 `--from-formats` 并选择新的 `--lab`，再去掉 `--machine` 改测思索。`installer_copy.py` 从指定的 QA 目录创建另一份全新的目录，验证不会复制存档、测试助手和协议标志，检查多放模组或改动文件时能否被拒绝。

### 工坊 39 的补充验证

在各自的新目录中运行在线安装。每条下载命令都要从上游获取约 1.32 GB 清单原件，还需要在本机准备游戏 API 和两套 Java。若要复用已经生成的在线实例做后续离线测试，请将第一步 `--source` 指向该测试目录内的 `Gearwork39`。

```powershell
python tests/setup_formats.py --jar dist/Gearwork39-Setup.jar --exe dist/Gearwork39-Setup.exe --lab .build/runs/online-exe39 --download-exe
python tests/setup_formats.py --jar dist/Gearwork39-Setup.jar --exe dist/Gearwork39-Setup.exe --lab .build/runs/online-jar39 --download-jar
python tests/setup_formats.py --jar dist/Gearwork39-Setup.jar --exe dist/Gearwork39-Setup.exe --lab .build/runs/guards39 --guards
```

前两条命令分别运行 EXE、JAR 的联网安装入口，完成后先用原格式校验，再用另一种格式交叉校验。`--guards` 使用空的离线来源，检查非空目录、来源与目标相同、清单不符、来源缺失和来源不全。检查会保留实例目录内预先写入的测试文件，且不允许产生 `Gearwork.json` 完成标志。

四份安装都比较清单和共用运行文件的路径、大小与 SHA-256，包括首次生成的配置文件。联网组装游戏 API 另留 46 个工具输入、16 个中间文件和 10 份处理器日志。验证程序从内嵌加载器的依赖锁读取工具摘要，核对派生文件的来源，并要求两次构建的输入和中间文件分别一致。日志可能含本地路径和计时，每次只记录摘要。复核时重新读取各自的完整目录和安装日志。

```powershell
python tests/matrix.py run chunky-26-on-21 carpet-moonlight carpet-rules --lab .build/runs/pistons39 --accept-eula
python tests/create_suite.py --include gearwork-39 --lab .build/runs/tests39 --accept-eula
python tests/create_suite.py --include gearwork-39 --protocol --lab .build/runs/protocol39 --accept-eula
python tests/matrix.py run gearwork-39-hour --lab .build/runs/hour39 --accept-eula
python tests/gui.py --case gearwork-39-client --palette --lab .build/runs/palette39
python tests/gui.py --case palette-21-client --palette --lab .build/runs/palette21
python tests/gui.py --case palette-21-client --palette --native 'D:\Games\NeoForge-21.1.268' --lab .build/runs/palette21-native
python tests/gearwork_receipt.py --installers dist
python tests/receipt_checks.py --gearwork-installers dist
```

`--palette` 单独打开试玩主菜单，在资源重载后查询 31 组模型的 16 个扩展色和红色对照。结果存入 `palette.json`。其中 `absent` 表示没有找到注册项，`missing` 表示获取了游戏的缺失模型，`missing_particle` 表示粒子纹理缺失，`custom` 表示由自定义渲染器绘制。成功进入菜单只验证了测试过程，模型查询的结果需单独阅读。

两个 `palette-21-client` 对照只装 Create、Dye Depot、Moonlight、Supplementaries、Supplementaries Squared 和 Refined Storage，加上同一份测试观察器。将 `--native` 指向包含原生 NeoForge 21.1.268 依赖库的目录。这一轮使用原版 BootstrapLauncher。三次检查都不打开世界。

图标测试独立于粒子纹理查询。观察器在隐藏主菜单的不同帧里先铺设纯色背景，验证背景一致后用 `GuiGraphics.renderFakeItem` 绘制 29 类物品的 16 个扩展色和红色对照。每个图标取 32×32 像素。对比绘制前后两帧缓冲区的 RGB，逐像素记录变化标志与颜色并计算 SHA-256。未改变的像素以四个零字节计。只保存计数和摘要。与四块黑色及紫色（RGB 127、0、127）交错方格完全匹配的图标计入 `checker`，未画出像素的计入 `blank`，其余计入 `other`。两组非物品模型只做模型查询。

最后两条命令复查仓库的发布证据，分别核对两个发布安装器和执行回执反例测试。传入 `--gearwork-installers` 时，反例测试还会在内存中改动手册版本链接、模组安装端、服务端默认值和协议设置，并重算每个文件的摘要，检查内容改动能否被单独发现。

要从全新的测试中重建回执，需先用 `evidence.export_trial` 归档同一加载器的活塞、试玩、服务端、GameTest、协议和一小时测试记录。以下命令会核对同一批安装器生成的四份干净安装文件摘要、四个 Java 版本的日志、离线复用结果和拒绝原因，然后写入 `docs/installation-39.json`。两端各 5 份处理器日志保留原始摘要，并分别计算替换实例根目录后的摘要和对完整日志行排序后的摘要。比较时保留重复行。

```powershell
python tests/gearwork_receipt.py --installers dist --formats .build/runs/formats39 --copy .build/runs/copy39 --online-exe .build/runs/online-exe39 --online-jar .build/runs/online-jar39 --guards .build/runs/guards39
```

## 尚需真实玩家的手工验证

1. 正版启动器选择原版目标并完成一次正常启动。关闭游戏后，对另一个独立版本根目录运行 `install-client`，使用新游戏目录和相同的受信任模组。1.21.1 的 Create 需在客户端与服务端同时启用 `--neo-api auto`。核对启动器传入的类路径、继承参数及正确 JVM。
2. 进入新建的创造模式世界，查看机械动力分类和配方，打开思索教程。搭建 [机械动力文档中的设备](Create-1.21.1.md)，从两侧观察相邻齿轮旋转与冲压机动作，检查纹理、区块切换、GUI 拖动和资源重新加载。保存退出后重进。分别记录 Flywheel、Sodium、Iris 的实际渲染环境和帧时间，避免从类验证推断画面正常。
3. 在受控环境用合法账号和同一套原包登录同版本服务端。用两名真实玩家同时观察方块状态、工具箱、过滤器、载具和物品数量，断线重连、过维度并重新打开世界。保留脱敏日志和两侧版本。不要关闭验证来替代这项测试，也不要把旧版实验服务端暴露到公网。

## 机械合成与燃烧室对照

[实际布局与命令](Forge-1.20.1.md)同时覆盖 Forge 47.4.29 和 1.21.1 API 环境。新增的服务端试验由 Java 自报版本，启动前检查与目标是否相符。导出时对照 Forge 两次启动的 ModLauncher 日志。在游戏关闭后直接读取区块内容，按物品、流体、转速和跨重启变化核验。燃烧剩余刻数和发电总量受命令间隔影响，仅核对同一世界内的变化，不跨机器比较绝对值。通过状态只覆盖指定探针。

运行 `python tests/machine_checks.py` 可在无游戏安装的环境中复核机器对照。它在内存中分别篡改 Java 版本、执行环境、启动次数、输入原包、机器读数、存档内容、配方网络字段、JEI 槽位、区块票和列车数据，确认校验器拒绝错误样本。脚本会打印实际对照和拒绝数量。

[Power Loader 和 Connected](Create-Addons.md) 包含双向读取铁路数据的实验方法、六个原包的依赖组合和旧版阻断点。
