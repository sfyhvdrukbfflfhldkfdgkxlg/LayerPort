# 资料、适用版本和实现依据

## 26.1.2 的数据与客户端边界

### 铸造厂的装饰池

按 Modrinth 的 SHA-512 检查 [1.16.5 锁定版本](../tests/mods.lock.json) 与 [1.18.2](https://modrinth.com/mod/when-dungeons-arise/version/THcw6Yap)、[1.20.1](https://modrinth.com/mod/when-dungeons-arise/version/6hQpx5Tc)、[1.21.1](https://modrinth.com/mod/when-dungeons-arise/version/XIRJSFQ0) 发行文件。解压各自的 `foundry/foundry_corridor_crossing_2.nbt` 后，四份模板都引用 `foundry_corridor_gears` 两次、`foundry_corridor_deco` 七次。四个文件中都找不到前者的拼接池 JSON。1.16.5 的后一个池按权重混合齿轮、悬链和基座，直接替换会改变作者原有的抽取范围。保留原引用，记录两个拼接点的装饰可能缺失。26.1.2 安装版首次生成时记录到四条该池的警告。这个计数与世界种子和走廊分布有关。

### 物品和客户端生命周期

- [26.1.2 发行公告](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-1-2) 与 [26.1 的数据包变更](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-1) 用来定位格式 101.1。时间条件需要明确的世界时钟。旧日夜条件补入主世界时钟，同时保留原周期、区间及已显式指定的时钟。实际代码和数据以锁定的目标游戏为准。
- [1.21.2 的附魔效果](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-2) 解释了物品损伤与负值修复语义。校验涉及游戏中装备的昼夜对照。此转换让负值在目标版本生效，未复刻旧版负值修复失效的问题。
- [1.21.4 物品模型](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-4) 改用阈值选择模型。[1.21.5 数据组件](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-5) 改变了属性修饰符与文本等表示。物品转换使用目标游戏的 DataFixer，模型只接受单一自定义模型数值条件。重叠规则保留最后匹配优先的语义。不能推断的多条件覆盖会明确报错。
- [Fabric Loader 客户端挂接逻辑](https://github.com/FabricMC/fabric-loader/blob/master/minecraft/src/main/java/net/fabricmc/loader/impl/game/minecraft/patch/EntrypointPatch.java) 用于核对初始化时机。独立加载器按 26.1.2 自身的字段描述符和构造顺序定位，在单例、用户和游戏线程就绪后、选项对象构造前调用客户端入口。未引入另一套启动器。
- [酒馆 4.4.4 的 NeoForge 发行件](https://modrinth.com/mod/dungeons-and-taverns/version/BYUUUeZA) 为本次原始输入。另核对 [4.6.3](https://modrinth.com/mod/dungeons-and-taverns/version/pdZA8oTu) 的任务商人父节点。后者只提供参照。没有把它的资源替换进 4.4.4，也没有自行添加原包缺失的流浪商人奖励。

本文记录实现用到的上游接口、交叉检查与保守取舍。网页会持续修订，运行可重复性由 [游戏输入](../src/main/resources/games.json)、[第三方库](../libraries.lock.json)、[API 清单](../src/main/resources/neo-api-1.21.1.json) 和 [测试模组锁](../tests/mods.lock.json) 固定。源码分支与文档用于理解行为，发行件中的元数据和实际类签名决定能否链接。许可证与发布范围见 [第三方声明](../THIRD-PARTY-NOTICES.md)。

### 从生成警告回查原始模板

读取[安装版两次运行](observations/setup-expedition-2612-server-alpha5.json)记录的缺失或空拼接池，再检查经过摘要核对的 13 个服务端原包。在这些原包的标准数据目录中，没有找到对应的 `worldgen/template_pool` 文件。下表只列出池所属命名空间内的模板，解析 NBT 后核对每个连接点确为 `minecraft:jigsaw`。坐标相对模板原点。运行警告按池累计，同一模板可以多次放置。

| 拼接池 | 运行警告 | 原包模板 | 模板内坐标 X Y Z | 目标 |
| --- | ---: | --- | --- | --- |
| `dungeons_arise:underworld/foundry/foundry_corridor_gears` | 4 | `arise16` · `foundry/foundry_corridor_crossing_2` | `15 27 6` | `dungeons_arise:foundry_corridor_gear` |
| 同上 | 同上 | `arise16` · `foundry/foundry_corridor_crossing_2` | `15 27 13` | `dungeons_arise:foundry_corridor_gear` |
| `kaisyn:village/exclusives/mediterranean/villager_bishop` | 1 | `tt26` · `village/exclusives/mediterranean/town_centers/med_meeting_point_1` | `12 1 14` | `minecraft:bottom` |

`arise16` 对应 When Dungeons Arise 2.1.47，`tt26` 对应 Towns and Towers 1.13.13。地中海村庄的 `villagers/bishop.nbt` 存在，但缺失的池没有给出部件权重和放置规则。本版保留原引用。此检查不覆盖模组代码动态注册的池。可在源码根目录运行 `python tests/pool_sources.py --mods "D:\Games\Expedition-26.1.2\server\mods" --check` 复核。

## 版本、映射与类加载

- [Mojang 版本清单](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json) 给出各版本描述文件。构建清单时核对官方游戏、服务端布局、启动参数和映射，再记录 SHA-256。对旧运行时另核对 [Java 版日志问题说明](https://www.minecraft.net/en-us/article/important-message--security-vulnerability-java-edition)。旧版测试限于隔离本机，不主张仅靠一项日志修正就可安全对外服务。
- [26.4 版本说明](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) 和 [26.1 迁移说明](https://docs.neoforged.net/primer/docs/26.1/) 用于辨认命名、版本及游戏结构变化。26.4 的实际类和成员使用本机固定发行文件检查。跨版配方处理还参考 [1.21.2 配方迁移](https://docs.neoforged.net/primer/docs/1.21.2/) 和 [1.21.4 的物品模型变化](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-4)。
- [Fabric 关于映射的文档](https://docs.fabricmc.net/develop/porting/mappings/index)、[Intermediary](https://github.com/FabricMC/intermediary)、[Mapping IO](https://github.com/FabricMC/mapping-io) 和 [MCPConfig](https://github.com/MinecraftForge/MCPConfig) 用于建立可查验的源、目标符号表。旧版构造器、静态与实例调用、接口和区块高度分别需要指令与行为转换。只查类名无法处理这些变化。
- 参考 [Fabric Loader](https://docs.fabricmc.net/develop/loader/)、[KnotClassDelegate](https://github.com/FabricMC/fabric-loader/blob/master/src/main/java/net/fabricmc/loader/impl/launch/knot/KnotClassDelegate.java) 了解类来源、委派和入口。实际启动链由 [Boot](../src/main/java/io/layerport/boot/Boot.java)、[GameLoader](../src/main/java/io/layerport/GameLoader.java) 与 [RuntimeHost](../src/main/java/io/layerport/RuntimeHost.java) 管理。涉及 ZipFS 的资源路径采用只读快照，参考 [Fabric Loader PR 1168](https://github.com/FabricMC/fabric-loader/pull/1168)。不能把所有嵌套模块的资源都当作普通本机目录。
- [Sinytra Connector 问题库](https://github.com/Sinytra/Connector/issues)、[跨生态讨论](https://github.com/Sinytra/Connector/discussions/1293) 和 [FerriteCore 联动问题](https://github.com/malte0811/FerriteCore/issues/174) 提供兼容冲突案例。考虑到条件注入、可选依赖和反射查询，静态扫描将确定无法解析的桥接与依赖运行环境的游戏引用分开记录。外部项目中的通过或失败都不计入本项目测试结果。

## 发现、事件和变换

| 资料 | 适用范围与本项目用法 |
|---|---|
| [历史 FML Mod 注解](https://github.com/MinecraftForge/FML/blob/master/src/main/java/cpw/mods/fml/common/Mod.java)、[Forge 模组文件](https://docs.minecraftforge.net/en/1.20.x/gettingstarted/modfiles/)、[NeoForge 1.21.1 描述文件](https://docs.neoforged.net/docs/1.21.1/gettingstarted/modfiles/) | 分开读取旧注解、清单、FML TOML 和加载端限制。遇到多生态 JAR 只选一条适用的实际入口。旧版本清单或文件名可能与实际注解版本不同，记录两者 |
| [Fabric 版本比较](https://github.com/FabricMC/fabric-loader/blob/master/src/main/java/net/fabricmc/loader/api/metadata/version/VersionComparisonOperator.java)、[NeoForge 非游戏库](https://docs.neoforged.net/toolchain/docs/dependencies/nonmclibs/) | 使用各自的约束表达、嵌套库坐标和版本范围。由网站标注的游戏版本不能覆盖原包声明 |
| [Forge 生命周期](https://docs.minecraftforge.net/en/1.20.x/concepts/lifecycle/)、[Forge 事件](https://docs.minecraftforge.net/en/1.20.x/concepts/events/)、[NeoForge 事件](https://docs.neoforged.net/docs/1.21.1/concepts/events/) | 区分模组总线、游戏总线、事件阶段、取消、队列及客户端和服务端构造。API 模式使用真实事件总线 |
| [Forge 注册](https://docs.minecraftforge.net/en/1.20.x/concepts/registries/)、[NeoForge 注册](https://docs.neoforged.net/docs/1.21.1/concepts/registries/)、[Fabric 方块注册](https://docs.fabricmc.net/develop/blocks/first-block) | 各年代依赖的注册时机不同。以真实方块放置、物品掉落、燃料与容器数据验证，防止只在反射表上看似注册成功 |
| [Class Tweaker](https://github.com/FabricMC/class-tweaker)、[Forge 访问转换](https://docs.minecraftforge.net/en/1.20.x/advanced/accesstransformers/)、[MixinTargetContext 源码](https://github.com/SpongePowered/Mixin/blob/master/src/main/java/org/spongepowered/asm/mixin/transformer/MixinTargetContext.java) | 根据目标版本的字节码核对访问标志、方法描述符和注入位置。实际遇到单字母混淆对象的数组签名问题，在固定核心版本中保留完整描述符，避免误判为基本类型 |
| [NeoForge 枚举扩展](https://docs.neoforged.net/docs/1.21.1/advanced/extensibleenums/)、[CoreMods](https://github.com/neoforged/CoreMods)、[Kotlin for Forge 5.x](https://github.com/thedarkcolour/KotlinForForge/blob/5.x/README.md) | 24 包实验触发了普通启动未访问的配方书枚举扩展，需要真实的 ASMAPI。Kotlin 单例通过已验证的语言提供者与 `INSTANCE` 构造路径识别，未承诺其他代际的 Kotlin 服务语义 |

## 1.21.1 游戏 API

[FML 4.0.45 发行包](https://maven.neoforged.net/releases/net/neoforged/fancymodloader/loader/4.0.45/) 中的 `VersionSupportMatrix` 把 1.21 和 21.0.166 分别作为 1.21.1 上 Minecraft 与 NeoForge 模块依赖的额外候选。先在原生环境重跑对应模组，核对 `ModSorter` 的调用点，再仅在 API 模式的同版 NeoForge 模块采用此规则。它同样参与冲突判定。纯核心模式、其他加载器、语言提供者、JarJar 范围和 26.4 不继承该规则。通过 [JEI](https://github.com/mezz/JustEnoughItems) 与 [MezzConfig](https://modrinth.com/mod/mezzconfig/version/EhHegHg5) 发现，有效的 `GAMELIBRARY` 分发包可能同时包含旧版描述文件与 JarJar 目录。根据清单与显式内嵌路径定位实际构造入口。

锁定 [NeoForge 21.1.268](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.268/)，使用其[对应源码包](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.268/neoforge-21.1.268-sources.jar) 和本地发行类的 `javap` 输出核对。上游 [ModContainer](https://github.com/neoforged/FancyModLoader/blob/main/loader/src/main/java/net/neoforged/fml/ModContainer.java) 和 [ModLoader](https://github.com/neoforged/FancyModLoader/blob/main/loader/src/main/java/net/neoforged/fml/ModLoader.java) 的主分支会变化，适配器使用 4.0.45 对应的实际签名。26.4 的依赖另查 [26.4.0.33-beta POM](https://maven.neoforged.net/releases/net/neoforged/neoforge/26.4.0.33-beta/neoforge-26.4.0.33-beta.pom)，不沿用 1.21.1 的类形状或 FML 语言版本。

[数据包注册](https://docs.neoforged.net/docs/1.21.1/networking/payload/)、[StreamCodec](https://docs.neoforged.net/docs/1.21.1/networking/streamcodecs/) 和 [服务端菜单](https://docs.neoforged.net/docs/1.21.1/gui/menus/) 解释了方向、协议阶段以及客户端画面与服务端容器的区别。测试分别记录本机 TCP 状态、游戏包编解码、菜单逻辑和真实玩家交互。各自的验证范围独立。

## 旧式结构与多生态运行

WorldEdit 的编辑层与平台层可以分别研究。参考 [6.1 EditSession 接口](https://docs.enginehub.org/javadoc/com.sk89q.worldedit/worldedit-core/6.1/com/sk89q/worldedit/EditSession.html)、[编辑会话设计](https://github.com/EngineHub/WorldEditDocs/blob/master/source/api/concepts/edit-sessions.rst)和[上游项目](https://github.com/EngineHub/WorldEdit)。再对照 1.7.10、1.12.2 实际 JAR 中的构造器、区域、模式和操作历史。试验明确拒绝带方块实体和未知旧元数据的编辑。

核对 [Forge 1.12.x GameRegistry](https://github.com/MinecraftForge/MinecraftForge/blob/1.12.x/src/main/java/net/minecraftforge/fml/common/registry/GameRegistry.java) 和实际 1.12.2 世界生成器中的种子运算。1.16.5 使用 [When Dungeons Arise 原始发行](https://modrinth.com/mod/when-dungeons-arise/version/OGv8ukkd)，按每个原始类的默认值和分支提取结构参数。参照 [1.19 的格式变化](https://misode.github.io/versions/?id=1.19)、[原版 1.20.5 物品与战利品变化](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-20-5)和[世界生成格式资料](https://minecraft.wiki/w/Custom_world_generation)。同名 Pool 与模板按原包文件核对。Nullscape 的旧拼写与[作者后续版本](https://github.com/Stardust-Labs-MC/Nullscape/releases)中的同一结构对照。

旧重力属性的线索来自 [Quark 相关问题](https://github.com/VazkiiMods/Quark/issues/5503) 和 [YUNG's API 相关问题](https://github.com/YUNG-GANG/YUNGs-API/issues/118)。进一步在发行模板中识别真实属性键，在 1.21.1 的 `Attributes` 中核对目标键与范围。单独检查直接放置的幻术师与蜂箱内嵌实体，避免从只有默认值的游戏输出推断旧属性已正确迁移。

[Chunky 任务实现](https://github.com/pop4959/Chunky/blob/master/common/src/main/java/org/popcraft/chunky/GenerationTask.java)与[命令文档](https://github.com/pop4959/Chunky/wiki/Commands)用于区分平台实现、选择器和调度。以 26.4 Java 25 实际发行件的方法签名为准。[Fabric Carpet](https://github.com/gnembon/fabric-carpet) 的更新控制、脚本调用和黏附规则与 1.21.1 的游戏补丁在同一类上生效。测试比较原生 Fabric 与本项目上的相同操作。

## 26.4 的数据与档案

[26.4 正式版说明](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)列明地物范围、钟乳石生成和新的图形后端。结合 [1.21.11 的迁移记录](https://docs.neoforged.net/primer/docs/1.21.11/) 和 [26.1 的迁移记录](https://docs.neoforged.net/primer/docs/26.1/)，实际对照 26.4 服务端中的注册对象、编解码器、`WorldGenRegion`、`StructureTemplate` 与 1.21.1 的方法体。命名变化、运行时语义和数据结构变化分别处理。

对 [Towns and Towers 1.13.13](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) 和 [Cristel Lib 3.1.13](https://modrinth.com/mod/cristel-lib/version/v197aEhs)，交叉核对作者标注的游戏版本、实际 NeoForge 声明、嵌套 Jankson、结构放置和配置库产生的运行时数据包。两种配置的原生对照都使用同一份 26.4 发行件。测试同时检查结构模板与改正后的宝箱战利品键，避免把 1.21.1 的旧发行件当作同一输入。详见[交叉验证](Towns-26.md)。

模组锁中的许可标识采自项目页。Towns and Towers 项目页所列 CC BY-NC-SA 与这份 JAR 内的 CC BY-NC-ND 标识不同。保留两项信息，不据此放宽分发条件。安装器只保存链接、校验信息及本项目代码。测试使用本机从发布源取得的原包，不将原包、转换视图或用户的完整安装目录纳入可分发源码 ZIP。

## 图形、安装与分发

[OpenGL 3.3 核心规范](https://registry.khronos.org/OpenGL/specs/gl/glspec33.core.pdf#page=53)和[4.5 核心规范](https://registry.khronos.org/OpenGL/specs/gl/glspec45.core.pdf#page=78)区分只保留缓冲名称和实际创建对象。核对 Flywheel 两条实现路径的二进制、绑定栈及创建后 `glIsBuffer` 的结果。显卡要求和渲染路径参考 [Sodium 上游](https://github.com/CaffeineMC/sodium)、[Iris 发行件](https://modrinth.com/mod/iris/version/KduFYu4t) 和 [final 着色器阶段](https://shaders.properties/current/reference/programs/final/)。使用的 Intel HD 4600 低于 Sodium 公开列出的通用图形要求。本机测试结论不适用于所有驱动。

启动器参考 [HMCL 3.17.3 发行](https://github.com/HMCL-dev/HMCL/releases/tag/v3.17.3) 和[版本隔离说明](https://docs.hmcl.net/launcher/isolation.html)。在无账号测试中直接使用 HMCL 本身的游戏仓库实现读取版本与依赖。游戏与第三方发行件只在本机按原始来源取得。参考 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)、[Modrinth 使用条款](https://modrinth.com/legal/terms/)以及各发行件的许可声明。安装器不包含 Minecraft、第三方模组或 HMCL 的可执行文件。

## 实际模组与测试边界

客户端测试依据 [Minecraft 试玩说明](https://www.minecraft.net/en-us/free-trial)、[Ponder 项目](https://github.com/Creators-of-Create/Ponder/tree/mc1.21.1/dev)、[机械动力的教学注册说明](https://github.com/Creators-of-Create/Create/wiki/Internal---Ponder-UI) 与 [Flywheel](https://github.com/Engine-Room/Flywheel)。用实际发行包核对 `ProcessingScenes.pressing` 和两个 `mechanical_press` 教学结构。结构的 `DataVersion` 为 2230，包含旧格式的可选空过滤器。通过原生对照和仅观察调用链的测试注入，定位到 `FilterItemStack.of` 调用 `ItemStack.parseOptional`。再用 1.21.1 的 `saveOptional` 和 `parseOptional` 核对新空槽格式。

经验球迁移参考 [1.21.6 迁移说明](https://docs.neoforged.net/primer/docs/1.21.6/)、[Value I/O 文档](https://docs.neoforged.net/docs/1.21.8/datastorage/valueio/) 和 [Clumps 修补问题记录](https://github.com/jaredlll08/Clumps/issues/61)。再核对 1.20.1、1.21.1、26.4 实际服务器方法体和三代 Clumps 注入点。旧经验球的耐久换算使用整数乘二与截断除二。1.21.1 通过数据组件选择装备，26.4 的经验值由同步数据保存。验证覆盖缺损大于或小于可修复值以及无附魔装备，额外从落盘的实体区块核对合并前的面值表。

依据 [CC 库存 API](https://tweaked.cc/generic_peripheral/inventory.html)、[外设发现](https://tweaked.cc/module/peripheral.html) 与 [红石](https://tweaked.cc/module/redstone.html)，测试 Lua 程序只读置物台并发出红石信号。参照 [RS 输入器](https://refinedmods.com/refined-storage/input-and-output/importer.html) 并核对 2.0.9 `ResourceContainerImpl`、`ResourceCodecs` 和原始存档，检查物品实际进出网络。将 CC 日志、命令读取、关服后存储 UUID 与箱子数量结合，可以发现空转、仅显示物品或重复导出。

机械动力使用 [Modrinth UjX6dr61](https://modrinth.com/mod/create/version/UjX6dr61) 和 [作者的发行记录](https://github.com/Creators-of-Create/Create/releases) 交叉确认。游戏日志给出源码提交 `ac0c444d9828da3453ae8cc65338e8de063286fb`。核对 [测试注册类](https://github.com/Creators-of-Create/Create/blob/ac0c444d9828da3453ae8cc65338e8de063286fb/src/main/java/com/simibubi/create/infrastructure/gametest/CreateGameTests.java)、[创造马达](https://github.com/Creators-of-Create/Create/blob/ac0c444d9828da3453ae8cc65338e8de063286fb/src/main/java/com/simibubi/create/content/kinetics/motor/CreativeMotorBlockEntity.java)、[置物台说明](https://github.com/Creators-of-Create/Create/wiki/Depot) 和 [GameTest 手册](https://docs.neoforged.net/docs/1.21.1/misc/gametest/)。自行编写的测试辅助模组负责注册、调度和报告，原始测试类、测试结构与断言来自同一个发布包。另用 [Mekanism 能量立方](https://wiki.aidancbrady.com/wiki/Energy_Cube) 的端面配置和实测 NBT 建立能量与流体对照。

简单功能对照包括 [Craftable Saddles](https://modrinth.com/mod/craftable-saddles)、[Leather Craft](https://modrinth.com/mod/leather-craft)、[No Farm Griefing](https://modrinth.com/project/no-farm-griefing)、[No Creeper Explosions](https://modrinth.com/mod/no-creeper-explosions) 和 [Clumps](https://github.com/jaredlll08/Clumps)。这些测试分别验证旧式配方、数据包、事件、Mixin 和实体数据。更大模组包中的一项通过不能替代其他功能验证。具体版本、限制和运行证据见 [兼容性记录](Compatibility.md)。
