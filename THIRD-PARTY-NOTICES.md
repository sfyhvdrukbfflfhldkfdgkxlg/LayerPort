# 第三方组件与分发范围

LayerPort 自有实现使用 [MIT](LICENSE)。构建从 [libraries.lock.json](libraries.lock.json) 读取 URL 和 SHA-256。下表是发行 JAR 的嵌套依赖，安装后仍以单独 JAR 装载。完整许可文本在 [licenses](licenses) 和发行包同名目录。第三方组件各自保留原许可证、商标和权利声明。

| 组件 | 锁定版本 | 上游及许可 |
|---|---|---|
| ASM、analysis、commons、tree、util | 9.11.1 | [OW2 ASM](https://asm.ow2.io/license.html)，[BSD 3-Clause](licenses/ASM.txt) |
| Fabric 发布的 SpongePowered Mixin | 0.17.5+mixin.0.8.7，0.16.4+mixin.0.8.7 | [Mixin](https://github.com/SpongePowered/Mixin)，[MIT](licenses/Mixin.txt)，含重定位的 Google 库，[Apache 2.0](licenses/Apache-2.0.txt) |
| MixinExtras Common | 0.5.5 | [LlamaLad7/MixinExtras](https://github.com/LlamaLad7/MixinExtras)，[MIT](licenses/MixinExtras.txt) |
| Class Tweaker，Mapping IO | 0.3.0，0.9.2 | [Class Tweaker](https://github.com/FabricMC/class-tweaker/blob/main/LICENSE)、[Mapping IO](https://github.com/FabricMC/mapping-io/blob/dev/LICENSE)，[Apache 2.0](licenses/Apache-2.0.txt) |
| Gson | 2.12.1 | [Google Gson](https://github.com/google/gson)，[Apache 2.0](licenses/Apache-2.0.txt) |
| Tomlj | 1.1.1 | [Tomlj](https://github.com/tomlj/tomlj)，[Apache 2.0](licenses/Apache-2.0.txt) |
| ANTLR 4 Runtime | 4.11.1 | [ANTLR](https://github.com/antlr/antlr4)，[BSD 3-Clause](licenses/ANTLR-4.txt) |
| Maven Artifact | 3.9.11 | [Apache Maven](https://maven.apache.org/)，[Apache 2.0](licenses/Apache-2.0.txt)，[NOTICE](licenses/Maven-NOTICE.txt) |

默认核心路径通过自身的类加载器，在内存中调整 Mixin 0.17.5 的一个数组类型判别点，区分单字母的混淆对象类型和基本类型。代码在 [MixinArrays.java](src/main/java/io/layerport/MixinArrays.java)。上游 JAR 内容保持原样。1.21.1 API 模式使用原版 0.16.4 路径和独立服务提供者。

## 由用户在本机获取的输入

- Minecraft 游戏及官方映射从 [Mojang 版本清单](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json) 所列地址校验下载。下载、使用和共享须遵循 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)、[使用准则](https://www.minecraft.net/en-us/usage-guidelines) 及映射文件所附声明。包内没有游戏类、映射原文、游戏资源、补丁后镜像、账号信息或存档。
- 解析名称时使用 [Fabric Intermediary](https://github.com/FabricMC/intermediary)、[MCPConfig](https://github.com/MinecraftForge/MCPConfig) 和相应旧版映射。源站文件及派生产物留在本地缓存。不同年代和发行件的许可各异。
- 选择 1.21.1 API 时从 [NeoForged Maven](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.268/) 等锁定来源获取 [NeoForge](https://github.com/neoforged/NeoForge)、[FancyModLoader](https://github.com/neoforged/FancyModLoader/blob/main/LICENSE.txt)、[CoreMods](https://github.com/neoforged/CoreMods) 和其他依赖，在本机针对用户的游戏文件执行处理器。发行 JAR 包含 LayerPort 自写的适配器和输入清单，上游 API、补丁和处理器均未嵌入。具体来源、散列和文件路径见 `src/main/resources/neo-*.json`。
- [测试模组清单](tests/mods.lock.json) 的许可证字段记录 Modrinth 项目在采集时公布的标识，单独发行件请同时核对作者页面和包内许可。测试脚本按选择下载并校验原包，不重新分发模组、材质、模型、测试结构或源码。尤其应分别查阅 [Create 的代码和资源条款](https://github.com/Creators-of-Create/Create/blob/mc1.21.1/dev/LICENSE.md)。测试报告只含测量值、标识符、散列与诊断摘录。
- 运行时环境由使用者提供。发行物不包含 JDK、JRE、图形驱动或启动器。
