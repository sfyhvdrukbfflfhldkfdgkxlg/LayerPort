# 机械动力 1.21.1 实测

工坊 39 的 [alpha.6 安装和服务端实测](Gearwork.md)包含四个 Forge 1.20.1 附属。另有 [Power Loader 和 Connected 对照](Create-Addons.md)，覆盖无人区块、车站和车厢、染色催化剂、离合器与动能电池。请按页面中的版本建立独立测试目录。

## 远行版本的加载器复测

工坊 33 的首发安装器仍锁定 alpha.3。为检查新客户端入口对旧游戏的影响，另用相同的 31 个服务端原包和新的隔离世界复测。下列运行没有改动 Create 6.0.10 的模板、配方、随机数、测试限制或判定。

| 构建及场景 | 观测 |
| --- | --- |
| [alpha.4 注册失败](observations/api121-entrypoint-alpha4-failure.json) | API 模式下核心引导钩子为空。在进入单端阶段时读取该对象，服务端未就绪。 |
| [alpha.5 首次完整运行](observations/gearwork-33-assembly-alpha5-failure.json) | 63 项通过，精密构件装配一项失败。输入箱从 16 张金板变为空箱，输出有 16 个精密构件，副产物为空。 |
| [alpha.5 新世界重跑](observations/gearwork-33-gametests-alpha5.json) | 64 项通过。输入箱清空，输出有 11 个精密构件、2 张金板、1 个安山合金、1 个金粒和 1 个齿轮。 |

[原包测试代码](https://github.com/Creators-of-Create/Create/blob/ac0c444d9828da3453ae8cc65338e8de063286fb/src/main/java/com/simibubi/create/infrastructure/gametest/tests/TestProcessing.java#L77-L97)检查同一容器里同时存在主产物和至少一种其他结果。[抽取逻辑](https://github.com/Creators-of-Create/Create/blob/ac0c444d9828da3453ae8cc65338e8de063286fb/src/main/java/com/simibubi/create/content/processing/sequenced/SequencedAssemblyRecipe.java)按权重选择输出。当前原包的主产物权重为 120，总权重为 150。若各次抽取独立，16 次全为主产物的概率约为 2.81%。这只解释这一次断言与存档读数的关系，其他失败仍需单独调查。

[只读检查](../tests/create_output.py)从原始 JAR 的结构模板与配方提取输入、容器坐标和权重，再定位实际世界中的结构方块，复核两个箱子的区块数据。原始判定保留在 `observations.gametests`，实际物品清单和区域文件的 SHA-256 保留在 `observations.assembly-0`。`--startup-timeout` 仅设置等待服务端就绪的时间，精密构件原测试仍限制 400 刻和一次尝试。

### 存档和界面

[客户端的实际试玩](observations/gearwork-33-demo-alpha5.json)加载 33 个原包。齿轮转速为 −128 RPM，压床转速为 128 RPM。存档中有一张铁板和挤出的 11 个玄武岩。JEI 留下五条配方记录，传输器从频道 0 切到 3 后重新打开仍显示 3。世界以生存模式保存，未开启命令。测试时关闭光影。驱动在探测 GLSL 460 和 450 时各报告一次编译失败，没有 OpenGL API 错误。

[独立服务端](observations/gearwork-33-transfer-alpha5.json)使用 31 个原包。频道 4 的接收箱与发送端相距 128 格，累计圆石数依次为 15、30 和重启后的 45。水量为 6,000 mB，AE 能量读数为 1,600。通用机械能量立方的运行读数依次为 551,000、906,950 和重启后的 1,305,650 J。随后读取的存档分别为 551,900、907,850 和 1,307,000 J。此轮检验短时生产和重启，另有旧版的[一小时记录](observations/hour-33.json)。

### 网络复核

[工坊 33 在 alpha.5 上的网络测量](observations/gearwork-33-packets-alpha5.json)与[原生 NeoForge 对照](observations/protocol-runtime-native.json)的 `network-0` 数据相同。覆盖 5 个通道和 6 组载荷。列车移除、列车提示、轨道图请求、工具箱装备和过滤器配置的方向、字节数与 SHA-256 均一致。白名单接受铁并拒绝铜，切换到黑名单后反转。此项检查服务端收发与菜单逻辑，未使用真人账号跨机器联机。

## 之前的对照

在 Windows 上使用 Java 21、MC 1.21.1 和未改动的 Create 6.0.10。独立服务端经过实际机器测试和存档重启。**原模组内的 64 个自动 GameTest** 在下列三个环境中均有 64 条独立通过记录。

| 环境 | 原始 JAR 数 | 通过 | 失败 | 服务端退出码 |
|---|---:|---:|---:|---:|
| 原生 NeoForge 21.1.268，机械动力 | 1 | 64 | 0 | 0 |
| LayerPort 的 1.21.1 API 模式，机械动力 | 1 | 64 | 0 | 0 |
| 同一 API 模式，跨版本混合组合 | 24 | 64 | 0 | 0 |

这三项都额外放入一份相同的测试辅助模组。辅助模组仅用于隔离世界，不随加载器自动启用。它调用 [Create 自带的测试注册方法](https://github.com/Creators-of-Create/Create/blob/ac0c444d9828da3453ae8cc65338e8de063286fb/src/main/java/com/simibubi/create/infrastructure/gametest/CreateGameTests.java)，驱动原版测试调度器并记录结果。测试逻辑、结构和判定来自原包。覆盖构件 13 项、流体 13 项、物品 21 项、杂项 5 项、加工 11 项、历史缺陷回归 1 项。测试脚本核对名称、结构、必需标志、是否手动、时间上限和尝试次数，漏项也判失败。

24 模组组合第一次执行到移动犁时崩溃，服务器创建模拟玩家和配方书，触发延迟枚举扩展，缺少 `net.neoforged.coremod.api.ASMAPI$MethodType`。把真实 Coremods 7.0.3 加入本地组装和校验清单后，重新创建世界跑完上述 64 项。该问题在只测启动、固定传动轴和压片时没有触发。可选联动类以及部分 refmap 仍有警告。

## 直接安装

使用 Java **21**。建议先只测试 [Create 6.0.10 的 1.21.1 发行版](https://modrinth.com/project/create/version/6.0.10%2Bmc1.21.1)。检查文件名 `create-1.21.1-6.0.10.jar`，SHA-256 为 `ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a`。本测试不要求用户预装 NeoForge。不要用 1.20.1 的 Forge 版替换这个文件。

```powershell
java -jar .\layerport-0.1.0-alpha.3.jar install-server --target 1.21.1 --dir .\create-test --neo-api auto
```

把下载的原包放入 `create-test\mods`。该发行包中已有 Flywheel、Ponder 和 Registrate。不要再放重复的内嵌依赖。进入实例执行 `.\start-layerport.cmd`。首次运行会下载锁定的组件并在本机生成 1.21.1 补丁。默认绑定本机，使用正版验证。只有自行阅读并同意 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula) 后才可在此新目录接受协议。

**此路径依赖真实上游组件。** LayerPort 控制启动、原包发现、依赖图、类加载、变换和生命周期。机械动力使用锁定的 NeoForge 21.1.268 游戏补丁、FML 4.0.45 组件及注册、事件、网络等接口。LayerPort 不调用官方启动器或 ModLauncher 的主入口。通过这条路径的测试不代表默认核心路径能单独运行 Create，也不代表 Create 已跨游戏版本运行到 26.4。

## 用控制台验证冲压

只用于空白平坦测试世界。以下坐标会被占用。在服务端控制台逐行执行。等待 `forceload` 成功后再放方块。

```text
forceload add 0 0
setblock 3 72 3 create:creative_motor[facing=east]{ScrollValue:128}
setblock 4 72 3 create:shaft[axis=x]
setblock 5 72 3 create:mechanical_press[facing=east]
setblock 5 70 3 create:depot
setblock 6 72 3 create:cogwheel[axis=x]
setblock 6 72 4 create:cogwheel[axis=x]
summon minecraft:item 5.5 71.2 3.5 {Item:{id:"minecraft:iron_ingot",count:1}}
tick sprint 160
data get block 5 70 3 HeldItem
data get block 6 72 4 Speed
save-all flush
stop
```

预期置物台上有 1 个 `create:iron_sheet`，相邻啮合齿轮为 −128 转/分。重新打开相同实例后读回置物台，移除 `4 72 3` 的传动杆，冲压机转速应变为 0。重新接上传动杆应恢复到 128 转/分。

## 一次运行完整行为测试

以下示例在源码根目录执行，需要完整发行 JAR 位于 `dist`。Python 只使用标准库。正式存档不要放进试验目录。`--accept-eula` 表示运行者已自行确认协议，测试脚本只对新建的目录写入同意标记。

```powershell
python tests/matrix.py fetch create create-addition factory factory-1.16
python tests/matrix.py run create create-addition factory factory-1.16 --lab .build/trials/create-01 --accept-eula
python tests/matrix.py run factory-24 --lab .build/trials/create-24 --accept-eula
python tests/matrix.py run extensions expanded-24 --lab .build/trials/addons-01 --accept-eula
python tests/matrix.py run create-client factory-client --lab .build/trials/registry-01
```

单独执行原模组测试时，使用含 `javac` 的 JDK 21 或以上编译测试辅助代码，游戏进程仍需 Java 21。若已有独立的原生 21.1.268 服务端安装，可在第一条命令追加 `--native 绝对安装路径` 做同机对照。原生对照只适用于模组生态一致的组合。每次运行使用新的 `--lab` 路径。

```powershell
python tests/create_suite.py --accept-eula --lab .build/trials/gt-single
python tests/create_suite.py --accept-eula --lab .build/trials/gt-24 --include factory-24
python tests/matrix.py run factory-client-24 --lab .build/trials/client-24
python tests/graphics.py --case factory-client-24 --lab .build/trials/gpu-24
```

图形测试依赖上一步已准备好的客户端游戏组件和可用的 OpenGL 3.2 驱动。在本机 Intel HD Graphics 4600 上，[单模组](observations/create-gpu.json) 和 [24 模组](observations/create-gpu-24.json) 均通过隐藏窗口测试。五张原包纹理上传至 GPU 后读回，逐像素相同。游戏的模型解析和面烘焙代码生成 193 个四边形。测试使用独立着色器和离屏缓冲区验证空背景、重复绘制和旋转，两个模组组合在本机得到相同的五组图像摘要。原始贴图和画面均不随项目分发。

| 原包模型 | 元素 | 四边形 | 有色像素 | 旋转后变化像素 |
|---|---:|---:|---:|---:|
| 小齿轮 | 7 | 42 | 2,892 | 2,355 |
| 大齿轮 | 16 | 92 | 6,568 | 5,673 |
| 冲压机机身 | 4 | 19 | 6,130 | 6,079 |
| 压头 | 7 | 29 | 4,051 | 3,973 |
| 置物台 | 2 | 11 | 5,831 | 5,920 |

测试使用 Java 21，可通过 `JAVA21_HOME` 指定。每个服务端场景默认执行两轮，第二轮打开前一轮正常保存的世界。测试报告保存在 `--lab` 指定的目录。`trial.json` 记录输入散列、耗时、返回码和存档摘要，`kinetics-*.json` 与 `industry-*.json` 保留方块实体和生产数据，`boot-*.log` 可逐行追溯。

| 测试 | 主要判据 |
|---|---|
| `create` | 转速 ±128，压力容量 2,097,152，应力 1,024，冲压、断轴、重接、保存和重载 |
| `create-addition` | 加入 [动力附加](https://modrinth.com/mod/createaddition) 1.7.2，应力 9,216，蓄电池充电、断轴不再增长、接回继续增长 |
| `factory` | 加入通用机械 10.7.19.85、AE2 19.2.20 和 GuideME 21.1.22。机械泵将 6,000 mB 水送入通用机械储罐，能源从发电机经能量立方到 AE2 充能器，漏斗投入的普通水晶变成充能水晶 |
| `factory-1.16` | 15 个原始 JAR 共存。还包括 1.7.10 和 1.12.2 的 Forge 配方、1.16.5 Fabric 红石、1.20.1 Forge 燃料及现代模组，验证数据重载、合成器、红石、漏斗、经验值和存档 |
| `factory-24` | 24 个原始 JAR 共存。沿用上述生产断言，附属未经逐项实测的功能只记录共存 |
| `extensions` | 8 个原包。农夫乐事、切片机、机械挤压机、动力附加和新生代电动机，记录加工、耐久、断能、恢复和重启 |
| `expanded-24` | 在 24 模组的同一个存档中同时跑 `factory-24` 和 `extensions` 的生产线，重启后再次断电和重连 |
| `create-client` / `factory-client` | 校验客户端类，真实执行客户端构造、注册事件和冻结。未进入菜单或存档 |

水由命令加入**源**储罐，能量立方由命令配置输入和输出面。水晶从漏斗投入，试验不会向目标储罐、蓄电池、能量立方、充能器或置物台写入测试期望的成品。对照环境为相同 MC、Java、模组散列、存档种子和命令的原生 NeoForge。不同轮次的自然游戏刻数量略有差异，关注守恒、方向、停机与恢复行为。

客户端注册检查观测到机械动力贡献 643 个方块、699 个物品、114 种方块实体、9 种实体、14 种菜单和 17 种配方类型。下文另有世界内 Flywheel 实测。注册数量不代表所有机器、列车或附属功能可用。

## 真实客户端菜单

[单模组](observations/create-menu.json) 和 [24 模组组合](observations/create-menu-24.json) 都执行了 `net.minecraft.client.main.Main`、客户端装载事件和资源加载。使用 Java 版自带的试玩模式，隐藏窗口为 854 × 480。真实标题页渲染后，测试代码直接构造 `CreateMainMenuScreen`，通过页面处理鼠标点击 `Configure...`，确认切换到 `BaseConfigScreen`。分别读取三次主帧缓冲区，校验有多种颜色、散列不同和正常退出。没有打开世界、操作服务器、写入配置项或在屏幕上展示图片。

首次执行在 [BackgroundWaiter](observations/menu-bootstrap-before-fix.json) 处失败。即使关闭启动画面，原版启动入口仍会调用窗口提供器返回的进度回调。补上真实提供器的 `initialize` 调用后，菜单测试通过。注册表检查无法覆盖这个调用点。

复测时先跑 `create-client`，再使用下列命令。第一次按官方资源索引校验并下载约 829 MB，需提供 JDK 21 或以上的 `javac`，游戏 JVM 使用 Java 21。测试辅助模组只存在于新创建的隔离目录。它设置窗口不可见、禁用多人并在完成后退出，不能放入日常实例。

```powershell
python tests/gui.py --case create-client --lab .build/trials/menu-01
python tests/gui.py --case create-jei-client --lab .build/trials/menu-jei
python tests/gui.py --case factory-client-24 --lab .build/trials/menu-24
```

[带有 JEI 与 MezzConfig 的第三组界面实验](observations/create-menu-jei.json) 也通过了上述三张页面的检查。JEI 的物品清单与配方检索需要在世界内另测。

## 试玩世界与机械动力思索教学

[单模组试验](observations/ponder.json) 使用原版试玩按钮进入新建的本地生存世界。测试模组核对内置服务端、内存连接与试玩标志，直接打开冲压机的 `PonderUI`，等待原始场景自然播放。检查置物台从铜锭变成铜板，压头三次伸出与回程，记录五次 854 × 480 帧缓冲区的 SHA-256 和中央区域像素变化。教学结束后退出并解码 `Demo_World/level.dat`，确认世界版本 3955、生存模式、命令关闭。这里只记录测量值，不附游戏画面或存档。

| 观测 | LayerPort | 原生 NeoForge 21.1.268 |
|---|---|---|
| 场景长度 | 471 刻 | 471 刻 |
| 三次压头伸出达到 0.7 的刻 | 200、395、455 | 200、395、455 |
| 三次回到 0.05 以内的刻 | 232、427、471 | 232、427、471 |
| 最大行程 | 1.000 | 1.000 |
| 无效空过滤器错误 | 0 | 2 |

[原生对照](observations/ponder-native.json) 从相同 21.1.268 安装器提取启动参数，使用 BootstrapLauncher 和 ModLauncher，类路径不含 LayerPort。原生及 [修复前](observations/ponder-before-fix.json) 均记录两个错误。机械动力的两个教学模板中漏斗和搅拌盆的过滤器带旧版空物品表示。转换后两处均进入原版空槽分支。未删除或重编第三方 JAR。

第一次测试错误地按服务端的 `running` 状态数回程，第二次又在时间轴停止时提前结束。Ponder 在最后一刻仍会驱动虚拟世界。现按实际压头偏移判定，并等待最后一次回程。两种客户端都在 Intel HD 4600 上记录了两条 GLSL 460、450 编译调试信息，保留在 `observations.demo`。帧有变化不能证明每个像素都正确。教学产物由脚本演示，真实配方产量另外检测。

```powershell
python tests/gui.py --case create-client --ponder --lab .build/trials/ponder-01
python tests/gui.py --case create-client --ponder --native .build/native/neo --lab .build/trials/ponder-native-01
python tests/gui.py --case factory-client-24 --ponder --lab .build/trials/ponder-24
```

第二行需已有 21.1.268 原生安装目录，其 `libraries` 下应有安装器声明的全部启动库。它与第一行使用同一份经散列验证的客户端输入、相同原包和测试源码。不会导入个人游戏目录或使用账号凭证。

[24 包组合](observations/ponder-24.json) 也完成了同一段 471 刻教学，三次压头动作和两处空槽转换都与单包相符。

## 在试玩世界里运行实际冲压机

```powershell
python tests/gui.py --case create-client --machine --lab .build/trials/live-01
python tests/gui.py --case factory-client-24 --machine --lab .build/trials/live-24
python tests/gui.py --case create-client --machine --native .build/native/neo --lab .build/trials/live-native
```

[测试模组](../tests/gui/src/org/layerport/tests/menu/LivePress.java) 从正常试玩入口进入全新的本地世界。内置服务端在出生点附近寻找空地，摆放六个方块，投入一个铁锭实体。客户端从自己的世界读取同步来的方块实体和压头动画，依次读取七帧。退出后，Python 独立解码区域文件，检查置物台、冲压机和齿轮的状态。未改动已有存档，未进行远程登录。

| 观测 | [单包](observations/live-press.json) | [24 包](observations/live-press-24.json) |
|---|---:|---:|
| 投入铁锭至服务端观察到铁板 | 12 刻 | 12 刻 |
| 客户端最大压头偏移 | 1.000 | 1.000 |
| Flywheel 方块实体可视对象 | 0 → 5 | 0 → 5 |
| 两端冲压机转速变化 | 128 → 0 → 128 | 128 → 0 → 128 |
| 存盘齿轮转速 / 铁板数量 | −128 / 1 | −128 / 1 |
| OpenGL API 错误 | 0 | 0 |

初测时 [LayerPort](observations/live-press-first.json) 和 [原生 NeoForge](observations/live-press-native.json) 的机器都能工作，但分别出现 212 次和 186 次 `GL_INVALID_OPERATION`。原始日志将这些错误写在 INFO 级别。记录现已单独核对显卡调试通道，将这两轮标记为需复核。[同步调试回调](observations/live-press-trace.json) 指向 Flywheel 的光照缓冲区。修复后仍使用 `flywheel:instancing`。测试额外绑定一个非零缓冲区，确认新对象立即通过 `glIsBuffer`，并且原有绑定保留。两个 GLSL 版本探测错误独立计数，未将它们计为 API 错误。七帧的像素变化和摘要只能确认实际绘制有变化。

## 附属生产线的实际读数

[8 包实验](observations/extensions.json)、[相同 8 包的原生对照](observations/extensions-native.json) 和 [24 包扩展实验](observations/expanded-24.json) 各自使用全新独立世界并正常重启一次。三者在以下状态上相符。

- Slice & Dice 的两台切片机分别对准置物台与工作盆。接入动力前各自保留一棵卷心菜。接入后转速 −128，各产出两片菜叶，刀具损耗各为 1，附近无散落物。
- Mechanical Extruder 相邻放水和熔岩，在 128 转/分的动力下生产圆石。停机后读回 23 个，重启后数量不变。
- 动力附加的交流发电机向 Create New Age 基础电动机供电。电动机带动传动杆达到 16 转/分，容量 512。移除发电机后，电动机先消耗内部储能，耗尽后轴停止。重装发电机恢复至 16 转/分，储能回到 16,000。

8 包和 24 包实验无须 GameTest 辅助模组。脚本仅通过独立服务端控制台搭建设备，投入原料并读取结果。24 包的详细清单见 [运行记录](observations/expanded-24.json) 的 `inputs`。计算机、精炼存储、喷气背包等功能不在这些断言之内。

## 过滤器菜单与游戏数据包

```powershell
python tests/create_suite.py --accept-eula --protocol --lab .build/trials/packets-01
python tests/create_suite.py --accept-eula --protocol --include factory-24 --lab .build/trials/packets-24
```

独立的 [测试辅助代码](../tests/protocol/src/org/layerport/tests/CreateProtocol.java) 只在本机隔离服务端显式启用。它使用已注册的 PLAY 通道、游戏本身的双向自定义包编解码器、NeoForge 注册表和真实 Create 负载类型。每个样本检查通道、方向、解码对象、是否耗尽全部字节、重新编码的逐字节一致性，并记录 SHA-256。可追加 `--native` 与原生服务端安装路径，它将比较两边完整的记录。

| 通道 | 方向 | 本次编码长度 |
|---|---|---:|
| `create:remove_train` | 发往客户端 | 36 |
| `create:s_train_prompt` | 发往客户端，含中文 | 45 |
| `create:track_graph_request` | 发往服务端 | 31 |
| `create:toolbox_equip` | 发往服务端，含负坐标 | 32 |
| `create:configure_filter` | 发往服务端，允许和排除各一次 | 26、26 |

[LayerPort 单包](observations/create-packets.json)、[24 包](observations/create-packets-24.json) 和 [原生对照](observations/create-packets-native.json) 的六个编码散列和菜单判定完全相同。过滤器实验使用 NeoForge 自带的 `FakePlayerFactory` 作为自动化上下文。真实 `FilterMenu` 点击样板槽没有消耗手持的 7 枚铁锭。先应用允许包并关闭菜单，物品存取后允许铁、拒绝铜。重开同一个过滤器物品，验证样板仍在，应用排除包后拒绝铁、允许铜。此项验证内存中的协议编解码和服务端容器行为，真实 TCP 状态请求由另一个测试单独验证。尚未进行玩家登录和远程交互。

## 计算机监测与物品跨重启转移

在 [LayerPort](observations/digital.json) 和 [原生 NeoForge](observations/digital-native.json) 各运行两轮，使用同一组原包 Create 6.0.10、[CC:Tweaked 1.122.0](https://modrinth.com/mod/cc-tweaked/version/2jhB1Ii4) 和 [Refined Storage 2.0.9](https://modrinth.com/mod/refined-storage/version/lHHiI26k)。

```powershell
python tests/matrix.py run digital --lab .build/trials/digital-01 --accept-eula
python tests/matrix.py run digital-24 --lab .build/trials/digital-24 --accept-eula
```

1. 在隔离世界的普通电脑 317 中放入 [测试程序](../tests/digital.py)。Lua 使用库存外设读取置物台，并控制两盏红石灯。读到空台、1 个铁锭、1 块铁板、空台。冲压前后两盏灯的亮灭相互切换。
2. 断电的输入器没有移动铁板。接入控制器后铁板离开置物台，输出器只允许铜锭，箱子为空。关服后解码区块，从 1K 存储块读出 UUID，在 `refinedstorage_storages.dat` 中找到同一条目的 1 块铁板。
3. 重启后电脑重新运行并读到空台，存储块标识保持不变，铜锭过滤条件仍然有效。改成铁板过滤后箱子收到 1 块，存储余量为零，周围没有掉落物。第二次停服再核对区块和存储文件。机器放置与过滤配置使用控制台命令，未测图形终端。

[24 模组同一世界](observations/digital-24.json) 也通过了上述转移，并检查了下层的跨版本配方、传动、能量、流体和附属生产线。`digital` 还可追加 `--native` 与本机原生 NeoForge 21.1.268 安装目录，自动对照两个环境中的库存、红石与转移结果。包含外部生态的 `digital-24` 无原生同包对照。

## 末影传输跨区块与重启

```powershell
python tests/matrix.py run transmission --lab .build/trials/transmission-01 --accept-eula
```

[LayerPort 实测](observations/transmission.json) 与 [原生对照](observations/transmission-native.json) 都使用相距 128 格的两个主世界强加载区块。在第二个区块用漏斗确认已开始处理方块实体。远端冲压机经无线动力达到 128 转/分，铁锭加工成一块铁板。移除传动杆后停机，接回后恢复。

物品传输另用 9 张铁板。第一轮用红石锁住出料漏斗，远端泵停机。退出后直接读传输网络的存档，核对其中的 9 张铁板和 1,000 mB 水，源储罐还剩 5,000 mB。重启后解锁漏斗并带动远端泵。目标箱收到 9 张，目标储罐收到 6,000 mB，网络与源端清空。旁边另一频道的漏斗没有取到物品。未覆盖跨维度或无人时附属自身的区块加载。

## 八代工坊的新增验证

在[早先的 30 包场景](Gearwork.md)中，服务端使用 28 个原始 JAR，客户端再加 Sodium 和 Iris。原始 64 个 GameTest 的清单、模板、最大刻数和断言来自同一个机械动力发行件。测试在独立世界的高处进行，避免与自定义地形重叠。见[完整清单及结果](observations/gearwork-30-tests.json)和[网络与菜单对照](observations/gearwork-30-protocol.json)。

用 [Fabric 的 Scarpet](observations/carpet-piston.json) 读取另一强加载区块的压床。脚本将源端 `4 82 2` 处的传动轴改成空气后，远端 `135 82 2` 处的实际转速为零。恢复 `create:shaft[axis=x]` 后，该压床再次读到 128 RPM。另检查 `fillUpdates` 规则与六种黏附情况，在[原生对照](observations/carpet-piston-native.json)上得到相同的火把和活塞结果。

在[启用光影的整包试玩](observations/shader-gearwork-30.json)中，Iris 激活时原包关闭 Flywheel 实例化。测试观察标准压床渲染路径的实际绘制次数，并从七帧中分别读回 192 个颜色采样点。测量用着色器专为辨认图形路径编写，安装实例默认没有该文件。未启用光影时另测了 [Flywheel 实例化](observations/live-gearwork-30.json)。

## 其他共存检查

分别把 [末影传输](observations/create-early-range.json)、[Alternate Current](observations/create-current.json)、[FerriteCore](observations/create-ferrite.json)、[JEI 与 MezzConfig](observations/create-jei.json) 加入机械动力实例，各自重启并重复传动与冲压断言。另测了 [JEI 客户端注册](observations/create-jei-client.json)。这里确认的是共存和机械动力的所列行为，尚未验证各附加模组的全部功能。

```powershell
python tests/matrix.py run create-early-range create-current create-ferrite create-jei --lab .build/trials/coexist-01 --accept-eula
python tests/matrix.py run create-jei-client --lab .build/trials/jei-registry-01
```

原生 NeoForge 对照也运行了 [末影传输](observations/create-early-range-native.json)、[Alternate Current](observations/create-current-native.json) 和 [JEI](observations/create-jei-native.json)。从 [版本矩阵缺失](observations/create-early-before-fix.json) 和 [分发包识别错误](observations/create-jei-before-fix.json) 两次失败中分别修复了发现和依赖检查。可在实例目录执行 `java -jar .\layerport-0.1.0-alpha.3.jar scan --target 1.21.1 --neo-api auto`，对照 `.layerport/report.json` 中的原始约束和 `notes`。
