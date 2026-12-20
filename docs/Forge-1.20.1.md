# 在 1.21.1 使用 Forge 1.20.1 的机械动力附属

本页针对 [机械动力 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61) 和 NeoForge 21.1.268 游戏接口。LayerPort 直接发现、校验和装载原 JAR。只有审核过的四个发行文件会启用以下适配。请新建世界。两端都要使用同一份加载器和同一套服务端模组。

| 原包 | 对照环境和目标 |
|---|---|
| [Create Mechanical Extruder](https://modrinth.com/mod/create-mechanical-extruder/version/hXjb2B03) | 发行号 `1.20.1-1.6.11-6.0.6`，内部 TOML 标记为 `1.20.1-1.6.10-6.0.6`。保留两种记录 |
| [Create Ender Transmission](https://modrinth.com/mod/create-ender-transmission/version/c1qVA71x) | `2.1.1-1.20.1`，使用 Forge 47 事件与配置、持久化网络、原配置界面和区块加载范围算法 |
| [Create Crafts & Additions](https://modrinth.com/mod/createaddition/version/9LgyB6Yb) | Forge 1.20.1-1.3.3，开发版新增。不要与工坊内的 1.7.2 同时安装 |
| [Create Power Loader](https://modrinth.com/mod/create-power-loader/version/gQuz8jcV) | Forge 2.0.3-mc1.20.1，开发版新增。[区块票、铁路数据和客户端验证](Create-Addons.md) |
| 原生对照 | 同一原文件，Minecraft 1.20.1，Forge 47.4.29，机械动力 6.0.8，Java 17 |
| 目标 | Minecraft 1.21.1，机械动力 6.0.10，Java 21。静态检查、独立服务端、集成服务端与客户端分别记录 |

## 方块和配方

[原生挤出机](observations/extruder-20-native.json)和[跨版本挤出机](observations/extruder-20-upgrade.json)各运行两次。水和岩浆可匹配石头和圆石，未设置过滤时两端都得到石头。选定过滤后，在 128 RPM 下五台机器分别得到 23 个圆石、石头、石灰岩、熔渣岩和玄武岩。产量与运行刻数有关。撤掉灵魂土的对照机没有产出玄武岩。停机重启后，漏斗取出全部圆石，其余四台库存保持。可在 `tests/extrusion.py` 查看机器布置和离线库存读法。

[同步测试](observations/extruder-20-packets.json)检查五条挤出配方和一条工作台配方，分别在编码前和 1.21.1 游戏解码器读回后核查。工作台缺少传动杆时应当失败。[混合配方](observations/transmission-20-packets.json)还检查三种传输器。测试用机械动力真实的 `GroupedItems` 生成 5×5 机械合成输入。把末影之眼换成末影珍珠时，三条配方都应当拒绝。第二次启动关闭 `chunkLoader`，仅移除 3×3 区块加载器配方。对应同步包从 715 变为 613 字节，物品栏分类页和搜索页仍分别只显示一份物品。独立的实物合成结果见下节。

[JEI 实机检查](observations/extruder-20-jei.json)从本机试玩进入世界，实际打开五页配方，通过可见槽位读取材料和数量，记录五个不同的帧摘要。玄武岩页面显示蓝冰、1,000 mB 岩浆和灵魂土。实现保留游戏的 `RecipeHolder` 与编号，在机械动力的类型化回调中交给旧版绘制代码。此前缺少 [NeoForge 流体类型](observations/gearwork-33-jei-before.json)，另有[悬停提示类型冲突](observations/extruder-20-jei-tooltip.json)，都保留了原记录。

## 机械合成与存档

[原生 Forge](observations/grid-20-native.json)、[alpha.5](observations/grid-20-alpha5.json) 和[开发版](observations/grid-20-upgrade.json)分别在新世界搭建 25 个机械合成器。漏斗逐格投料，转速在相邻格间交替为 ±128 RPM。第一次得到能量传输器，第二份原料装入后关服。重启后继续合成流体与物品传输器。将中心的末影之眼换成末影珍珠时没有第四件成品，实体区块内的 25 件退料与投入的种类、总量逐项相符。

[混装初测](observations/grid-33-before.json)在 Y=200 与建筑重叠，玻璃外壳内出现木门等无关掉落物。新版测试改用 Y=296，在搭建之前检查 3,150 格空气和物品实体，不清除掉落物。[重测](observations/grid-33.json)中，三种产物、第二次投料重载和错误退料均与原生对照一致。案例名沿用八代工坊 33 的客户端命名，独立服务端使用其中的 31 个原包，包括原生 1.21.1 版电力附属。

[电力附属对照](observations/electrical-20-native.json)与[目标服](observations/electrical-20-upgrade.json)使用三个留有空格的阵列。先接电机，检查旋转 100 刻后合成器仍空闲。再以红石脉冲触发，发电机、电动机和特斯拉线圈各入箱 1 台。重启后重复操作，各累积 2 台。停服时从区块复查箱子、合成器停机状态及空库存。电动机的实物调速另见下文。

## 三个附属共存

[首次同步试验](observations/electrical-20-tabs-before.json)在服务器重建创造模式物品栏时崩溃。原包的分类生成器与 Registrate 的搜索条目重复添加了电动机。适配器识别这份原包的生成路径后，由原包负责构建条目。下一次测试中，校验器将轧制配方的单元素数组当成单个字段，[保留了这次失败](observations/electrical-20-codec-before.json)。

[四个原包](observations/electrical-20-packets.json)和[另加 CC:Tweaked](observations/electrical-20-cc-packets.json)各加载两次。测试辅助模组对 46 个注册物品逐个统计。未安装电脑模组时，43 个物品在分类和搜索各出现一次。安装后只新增数字适配器，两种蛋糕胚仍隐藏。游戏配方编解码器两次读回 10 条轧制、22 条充能与 3 条燃料配方。充能包含 21 条铜材配方和带引雷 I 的附魔书。检查接受的物品集合、成品数量、附魔组件、电量、速率、燃烧时间和热量标记。此检查只覆盖对应输入集。

[单独的电力配方页](observations/crafts-20-jei.json)和[三附属试玩](observations/electrical-20-jei.json)分别打开五页与十页 JEI。后者还取回了十条查阅历史，核对了石料挤出、铁板、物品传输器从频道 0 改到 3，以及退出标题再进入时的频道和配方数量。显卡探测 GLSL 460、450 的两次编译失败仍见原记录。没有测配方转移和悬停提示。

[18 包工业线](observations/electrical-20-factory.json)把旧发电机与 Create New Age 的电动机接在一起。断轴、耗尽缓冲后停转，再接轴恢复到 16 RPM。在另一路传输中复查了 128 格外的 9 张铁板和 6,000 mB 水。

## Lua 调速

[原生 Forge 1.20.1](observations/drive-20-native.json)和[LayerPort 1.21.1](observations/drive-20-upgrade.json)使用同一份 1.3.3 附属和同一段 [startup.lua](../tests/drive.py)。CC:Tweaked 均为 1.122.0，分别使用 [Forge 版](https://modrinth.com/mod/cc-tweaked/version/YFHKowXT)和 [NeoForge 版](https://modrinth.com/mod/cc-tweaked/version/2jhB1Ii4)。电脑通过 `peripheral.wrap` 取得真实外设，按[旧版附属的 API](https://github.com/mrh0/createaddition/blob/1.20.1/COMPUTERCRAFT.md)调用 `setSpeed` 和 `stop`。北向输出的符号和设定相反，两个环境的轴和压床读数一致。

| 每次启动的步骤 | 起始 | 正转 | 停机 | 反转 | 停机 |
|---|---:|---:|---:|---:|---:|
| Lua 设定与读回 RPM | 0 | 128 | 0 | -64 | 0 |
| 轴、压床 RPM | 0 | -128 | 0 | 64 | 0 |

本例由创造电源给电动机供电。另一条独立轴带动发电机给容量为 2,000,000 FE 的蓄电池充电。先确认静止时铁锭不变，开机压出一张铁板，再关服检查电脑编号、脚本、日志、蓄电量和机器。第二次启动先确认旧铁板和电量仍在，再执行相同指令。两个环境不比较命令间隔不同造成的 FE 绝对差值。

### 断电、重启与更换电动机

[第二组 Lua 程序](../tests/feedback.py)把发电机直接接到旧版电动机。另一条轴上的调速器有独立动力。电脑从左侧读写电动机，前方的数字适配器读取东侧转速表、设定西侧调速器。测试器用红石给电脑发指令，逐步核对游戏方块数据。两组机器在同一次采样中可以有不同转速。

| 场景 | 电动机设定 RPM | 压床与转速表 RPM | 独立调速轴 RPM |
|---|---:|---:|---:|
| 无输入、断轴耗尽缓冲 | 128 | 0 | 32 |
| 首次供电、重新接轴 | 128 | -128 | 32 |
| 反转后存盘 | -64 | 64 | -48 |
| 重启后断电、新装电动机未供电 | -64 | 0 | -48 |
| 新装电动机接通电源 | -64 | 64 | -48 |
| 两路停机 | 0 | 0 | 0 |

[原生 Forge](observations/feedback-20-native.json)和 [LayerPort](observations/feedback-20-upgrade.json)均在重启后的第一次采样读回反转设定。拆下电动机时，程序检查外设已经消失，收到重新接入事件才再次获取外设。每次运行加工一张铁板，关服后从区块读回累计一张、两张。对照检查每一条 Lua 记录、转向和产量。电机电量随取样时刻变化，断电耗尽时必须为零，供电时必须在 1 至 5,000 FE 之间。

最初在可移动盘上分别遇到[存盘等待超时](observations/feedback-20-storage-before.json)与[关服等待超时](observations/feedback-20-storage-upgrade-before.json)。两次均保留失败状态。改在固定盘建独立存档复测，仍要求存盘完成提示、正常退出、重新读取脚本、日志和区块数据。

## 电力、流体与热量

[最初的注册失败](observations/crafts-20-before.json)来自两个同名的热量属性对象。机械动力亮度回调使用自己的属性，1.21.1 无法通过另一对象读取同一状态。适配器验证静态初始化指令、类型与字段后，直接引用机械动力的属性。[第二次启动](observations/crafts-20-resources.json)仍报告标签及三份配方错误。资源转换保留旧版省略镜像字段时的 true 语义，拒绝双写和非布尔值。

- [轧制与发电对照](observations/crafts-20-native.json)和[目标记录](observations/crafts-20-upgrade.json)检查十种轧制输出、重启后漏斗取料、128 RPM 发电、断轴停止及蓄电续充。线圈把 exposed_copper 还原为普通铜块。两边执行命令间隔不同，只比较守恒和停机状态，不以最终 FE 数值推断效率。
- [跨模组实测](observations/crafts-20-industry.json)使用旧版发电机、Mekanism 能量立方、AE2 充能器和机械动力泵。核对赛特斯石英充能、断轴与恢复，以及水箱内 6,000 mB 水。
- [原生燃烧室](observations/burner-20-native.json)和[目标燃烧室](observations/burner-20-upgrade.json)各设三条独立管路。每台搅拌器在加热前都保留铜锭和锌锭。随后只向源罐注入 1,000 mB，以机械泵输送。在游戏内检查热量，停服后再从区块调色板、储罐和工作盆取证。重启后燃料计时继续减少，两台热机再次投料，水路保留原来的一对材料。

| 输入 | 源罐剩余 mB | 燃烧室剩余 mB | 热量 | 首次停服黄铜锭 | 再次停服黄铜锭 |
|---|---:|---:|---|---:|---:|
| 岩浆 | 0 | 400 | kindled | 2 | 4 |
| 生物乙醇 | 0 | 500 | seething | 2 | 4 |
| 水 | 1000 | 0 | smouldering | 0 | 0 |

此表记录短时间运行后的剩余液量，包含已转换为燃烧时间的燃料，不能据此计算单次黄铜合成的燃料成本。[上游反馈 #873](https://github.com/mrh0/createaddition/issues/873)针对 1.2.5 版生物乙醇在配方查看器中显示两种热量的情况。本次 1.3.3 的服务端实测与[客户端注册检查](observations/crafts-20-client.json)分别记录。

在已接受 Minecraft EULA 并准备好缓存的环境中，从仓库根目录运行下列命令。设置 JAVA17_HOME 和 JAVA21_HOME 指向对应运行时，使用包含 1.21.1 适配器的构建。每次使用新的实验目录。原生对照的最后一个参数指向自行安装的 Forge 服务端根目录。

```text
python tests/matrix.py run grid-20-upgrade crafts-20-upgrade crafts-20-industry electrical-20-upgrade burner-20-upgrade --lab .build/heat-upgrade --accept-eula
python tests/matrix.py run grid-20-forge crafts-20-forge electrical-20-forge burner-20-forge --lab .build/heat-native --accept-eula --forge-control PATH_TO_FORGE_47_4_29
python tests/matrix.py run drive-20-upgrade electrical-20-packets electrical-20-cc-packets electrical-20-factory --lab .build/electrical-upgrade --accept-eula
python tests/matrix.py run drive-20-forge --lab .build/electrical-native --accept-eula --forge-control PATH_TO_FORGE_47_4_29
python tests/gui.py --case electrical-20-client --machine --rejoin --lab .build/electrical-demo
```

## 无线传输、存档与区块

[原生对照](observations/transmission-20-native.json)和[目标记录](observations/transmission-20-upgrade.json)都测量相隔 128 格的两个区块。空载时铁锭保持未加工，接入动力后变成一张铁板。断轴时远端转速降到零，重新接轴恢复 128 RPM。第二频道没有收到物品。

| 检查点 | 源水箱 | 频道内水量 | 远端水箱 | 频道内铁板 | 远端箱内铁板 |
|---|---:|---:|---:|---:|---:|
| 第一次停服 | 5,000 mB | 1,000 mB | 0 | 9 | 0 |
| 重启后解除接收限制并停服 | 0 | 0 | 6,000 mB | 0 | 9 |

原生对照两次出现读档空指针，均标为待核查。旧版在水箱还原时回调宿主的 `setDirty`，此时宿主还没有构造完成。目标端把变更标记暂存至本次读取结束，再标记实际返回的对象。反序列化失败时禁止以空库存代替已识别的失败结果。已有 1.20.1 存档不在本适配的读取范围内。

[交互测试](observations/transmission-20-gui.json)通过实际右键打开物品传输器，改变选择并点击确认。服务端收到原始界面发出的设置，再次交互显示内部编号 3，存档中也为 3。原始编号从 0 开始。内存连接不能证明远程登录、网络延时、跨机器传输或多名玩家同时操作已经通过。客户端界面与网络协议的测试边界见 [测试说明](Testing.md)。

[强加载测试](observations/transmission-chunks.json)核对 `world/data/chunks.dat` 的控制者与坐标。区块加载器原算法在静止和 64 RPM 保留所在区块，128 RPM 加载 3×3，256 RPM 加载 5×5。重启保持 25 个，断电回到一个，再次接入 128 RPM 恢复九个。拆除后机器的记录归零，玩家手动指定的两个区块始终保留。[旧版对照](observations/transmission-chunks-forge.json)在重复设置共享强加载状态后丢失了远处的手工记录。目标端使用机器位置作为独立控制者，保留原包的范围计算。

## 实现与限制

- [ForgeUpgrade](../src/main/java/io/layerport/ForgeUpgrade.java) 和 [ForgeMethods](../src/main/java/io/layerport/ForgeMethods.java) 处理版本选择、SRG 名称、成员签名、方块交互分派、配方和资源。输入由文件摘要、类、目标和依赖共同限制。原包保持不变。
- [TransmissionUpgrade](../src/main/java/io/layerport/TransmissionUpgrade.java) 连接原包的配置、网络与存储调用。[ForgeStorage](../src/api121/java/org/layerport/v121/ForgeStorage.java) 传递当前世界的注册表查询对象。[ForgeChunks](../src/api121/java/org/layerport/v121/ForgeChunks.java) 注册具有机器归属的区块加载控制器。
- 实现参考 NeoForge 的[方块能力](https://docs.neoforged.net/docs/1.21.1/inventories/capabilities/)、[配方序列化](https://docs.neoforged.net/docs/1.21.1/resources/server/recipes/)、[网络载荷](https://docs.neoforged.net/docs/1.21.1/networking/payload/)、[区块控制器](https://github.com/neoforged/NeoForge/blob/1.21.1/src/main/java/net/neoforged/neoforge/common/world/chunk/TicketController.java) 和 [JEI](https://github.com/mezz/JustEnoughItems)。方法描述符和行为再次用实际安装的 JAR 核对。
- 不支持任意其他 Forge 附属，不覆盖 KubeJS、自定义配方脚本、离线数据生成、旧地图转换或跨版本玩家协议。第三方原包、改写后的游戏类和模组类不进入源码发布压缩包。许可标记、摘要及来源见[原包锁](../tests/mods.lock.json)。
