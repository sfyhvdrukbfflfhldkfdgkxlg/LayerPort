# 在 1.21.1 使用 Forge 1.20.1 的机械动力附属

本页针对 [机械动力 6.0.10](https://modrinth.com/mod/create/version/UjX6dr61) 和 NeoForge 21.1.268 游戏接口。LayerPort 直接发现、校验和装载原 JAR。只有审核过的两个发行文件会启用以下适配。请新建世界。两端都要使用同一份加载器和同一套服务端模组。

| 原包 | 对照环境和目标 |
|---|---|
| [Create Mechanical Extruder](https://modrinth.com/mod/create-mechanical-extruder/version/hXjb2B03) | 发行号 `1.20.1-1.6.11-6.0.6`，内部 TOML 标记为 `1.20.1-1.6.10-6.0.6`。保留两种记录 |
| [Create Ender Transmission](https://modrinth.com/mod/create-ender-transmission/version/c1qVA71x) | `2.1.1-1.20.1`，使用 Forge 47 事件与配置、持久化网络、原配置界面和区块加载范围算法 |
| 原生对照 | 同一原文件，Minecraft 1.20.1，Forge 47.4.29，机械动力 6.0.8，Java 17 |
| 目标 | Minecraft 1.21.1，机械动力 6.0.10，Java 21。静态检查、独立服务端、集成服务端与客户端分别记录 |

## 方块和配方

[原生挤出机](observations/extruder-20-native.json)和[跨版本挤出机](observations/extruder-20-upgrade.json)各运行两次。水和岩浆可匹配石头和圆石，未设置过滤时两端都得到石头。选定过滤后，在 128 RPM 下五台机器分别得到 23 个圆石、石头、石灰岩、熔渣岩和玄武岩。产量与运行刻数有关。撤掉灵魂土的对照机没有产出玄武岩。停机重启后，漏斗取出全部圆石，其余四台库存保持。可在 `tests/extrusion.py` 查看机器布置和离线库存读法。

[同步测试](observations/extruder-20-packets.json)检查五条挤出配方和一条工作台配方，分别在编码前和 1.21.1 游戏解码器读回后核查。工作台缺少传动杆时应当失败。[混合配方](observations/transmission-20-packets.json)还检查三种传输器。测试用机械动力真实的 `GroupedItems` 生成 5×5 机械合成输入。把末影之眼换成末影珍珠时，三条配方都应当拒绝。第二次启动关闭 `chunkLoader`，仅移除 3×3 区块加载器配方。对应同步包从 715 变为 613 字节，物品栏分类页和搜索页仍分别只显示一份物品。没有用 25 个机械合成器实际装配这三种机器。

[JEI 实机检查](observations/extruder-20-jei.json)从本机试玩进入世界，实际打开五页配方，通过可见槽位读取材料和数量，记录五个不同的帧摘要。玄武岩页面显示蓝冰、1,000 mB 岩浆和灵魂土。实现保留游戏的 `RecipeHolder` 与编号，在机械动力的类型化回调中交给旧版绘制代码。此前缺少 [NeoForge 流体类型](observations/gearwork-33-jei-before.json)，另有[悬停提示类型冲突](observations/extruder-20-jei-tooltip.json)，都保留了原记录。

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
