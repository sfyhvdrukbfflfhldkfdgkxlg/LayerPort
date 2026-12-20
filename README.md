# LayerPort

Minecraft Java 版实验性跨版本模组加载器，八代工坊 39 使用 **0.1.0-alpha.6**，26.1.2 八代远行仍使用 **alpha.5**。核心代码用 Java 8 字节码编译，1.21.1 游戏 API 适配器使用 Java 21，26.1.2 和 26.4 的地形和结构适配器使用 Java 25。适合在新的独立实例中复现实验。请保留正式世界的离线备份。

**26.1.2 的 [八代远行安装说明](installer/Expedition-26.1.2.md)** 介绍了 15 个客户端原包、13 个独立服务端原包和各自的验证范围。两个远行版本需要独立目录和全新存档。

**想测试 1.21.1 机械动力，请先读 [机械动力实测与安装](docs/Create-1.21.1.md)。** `--neo-api auto` 启用一组锁定版本的上游补丁和模组接口，首次启动在本机生成。默认核心路径直接运行原版游戏，无法单独满足 Create 6 的完整 API 需求。

**工坊 39 新增了 [Forge 1.20.1 电力附属与 Lua 控制](docs/Forge-1.20.1.md)，以及 [Power Loader 的无人区块、车站存档和图标测试](docs/Create-Addons.md)。** 请单独建立 1.21.1 实例。工坊 39 已包含 1.20.1 电力附属，同一实例只能使用一份同 ID 的模组。Create Connected 的旧版仍被拦截，新版的依赖组合和功能边界见[原生对照](docs/Create-Addons.md#connected)。

**整合包请从 [八代工坊安装和验收](docs/Gearwork.md) 开始。** Windows x64 安装器从发布源下载原文件，完整本机实例可通过 HMCL 或原版试玩入口启动。游戏目标为 1.21.1，客户端 39 个顶层原包，独立服务端 37 个。新版组合了[四款 Forge 1.20.1 机械动力附属](docs/Forge-1.20.1.md)、Create Connected、Supplementaries 及其依赖，保留面向 26.3 和 26.4 的 [Towns and Towers 原包与配套配置库](docs/Towns-26.md)。八个来源版本的代表作和适配范围见表。可从本地打开[交互式实测记录](docs/Report.html)。

## 下载和安装

八代工坊 39 适用于 Windows x64。下载 [EXE 安装器](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/download/gearwork-39/Gearwork39-Setup.exe)或 [JAR 安装器](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/download/gearwork-39/Gearwork39-Setup.jar)，再核对 [SHA-256 清单](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/download/gearwork-39/SHA256SUMS.txt)。请先查看[安装回执](docs/installation-39.json)和[扩展色物品图标的已知问题](docs/Gearwork.md#扩展色物品的显示问题)。

[八代工坊 39 预发行版](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/gearwork-39) · [26.1.2 预发行版](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/expedition-26.1.2) · [工坊和 26.4 预发行版](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/gearwork-33-expedition-26) · [备用下载分支](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/downloads) · [JAR 与 EXE 安装方法](installer/README.md) · [探索包实测](installer/Expedition.md)

| 整合包 | 游戏 | 客户端 / 服务端原包 | 适合测试的内容 |
| --- | --- | --- | --- |
| [八代工坊 39](docs/Gearwork.md) | 1.21.1 | 39 / 37 | 跨区块生产、活塞搬运、四个旧版 Forge 附属和游戏内配方 |
| [八代远行](installer/Expedition-26.1.2.md) | 26.1.2 | 15 / 13 | 旧版结构、酒馆钥匙、地形、编辑工具和客户端渲染 |
| 八代工坊 33 | 1.21.1 | 33 / 31 | 机械动力、两个 1.20.1 Forge 附属、通用机械和应用能源 |
| 八代工坊 32 | 1.21.1 | 32 / 30 | 保留 alpha.2 的工坊配方与清单 |
| 八代远行 | 26.4 | 15 / 15 | 地形、村庄、建筑、区块预生成和编辑。未包含机械动力 |

选择同一行的 `-Setup.jar` 或 `-Setup.exe` 即可。安装器只适用于 Windows x64，需联网下载上游原件。请核对 `SHA256SUMS.txt`。`layerport-0.1.0-alpha.6.jar` 是单独的加载器。安装时选择空目录，并使用新世界。

**[下载 26.1.2 远行的 JAR、EXE、源码和校验值](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/downloads/expedition-26.1.2)**。在安装前请核对同目录的 `SHA256SUMS.txt`。安装器在用户电脑上从上游下载文件，完整游戏实例仅保存在本机。

alpha.5 修复了候选版 alpha.4 在 1.21.1 游戏 API 模式下注册失败的问题。使用相同的加载器复测了[工坊 33 的生产线、试玩、网络与原包测试](docs/Create-1.21.1.md)。如果已经使用工坊 33 随包的 alpha.3，请保留原安装目录和配套加载器。要试用新版，请另建实例。

工坊 39 的源码、安装回执和测试摘要在 `gearwork-39` 标签下。`LayerPort-0.1.0-alpha.6.bundle` 保存到此版本为止的公开源码历史。在空的父目录运行 `git clone -b gearwork-39 LayerPort-0.1.0-alpha.6.bundle LayerPort-history`，可与源码包内的 `REVISION.txt` 对照。

### 核对原包

[原包规模与发行页](docs/Pack-inventory.md)列出每个文件中的类、内嵌 JAR、结构模板、世界生成资源等数量。具体验证过哪些功能，请按[运行记录](docs/Compatibility.md)查看。

## 选择运行环境

| 目标游戏 | 测试使用的 Java 主版本 | 已验证的部分范围 |
|---|---:|---|
| 26.1.2 | 25 | 见[原包和测试边界](installer/Expedition-26.1.2.md)，使用独立的地形和客户端初始化适配 |
| 26.4 | 25 | 15 包试玩客户端与独立服务端，Fabric 结构库、Carpet、Chunky、[跨版本结构与世界生成](docs/Expedition-26.md)，部分旧版 NeoForge、Forge 和 Fabric 用例 |
| 1.21.1 | 21 | 独立服务端，跨版本混合。附加 API 路径实测 Create 6.0.10 |
| 1.20.1 | 17 | 独立服务端，部分 Forge、Fabric 模组，地形与结构 |
| 1.19.2 | 17 | 独立服务端、空世界重启。模组范围见记录 |
| 1.18.2 | 17 | 独立服务端、空世界重启。模组范围见记录 |
| 1.16.5 | 8 | 独立服务端、空世界重启。仅限本机实验 |
| 1.12.2 | 8 | 独立存档重启。WorldEdit 6 原版编辑引擎，部分旧版 Forge 结构另在新目标上测试 |
| 1.7.10 | 8 | 独立存档重启。WorldEdit 6 原版编辑引擎，旧配方另在新目标上测试 |

这里列的是已运行的目标游戏。逐个模组的支持边界由测试记录决定。未验证的客户端交互、渲染、多人游戏和整合包请按实验功能处理。不要把一个版本或同一模组其他版本的成功外推到所有模组。

## 快速开始

在发行 JAR 旁打开终端。以下命令使用 PowerShell，`java` 应指向表中对应的运行时。安装脚本也会使用该命令。

```powershell
java -version
java -jar .\layerport-0.1.0-alpha.6.jar versions
java -jar .\layerport-0.1.0-alpha.6.jar install-server --target 1.21.1 --dir .\lp-create --neo-api auto
```

1. 把来源可信、版本正确的原始模组和必需依赖放入 `lp-create\mods`。首测建议只放 `create-1.21.1-6.0.10.jar`。保留文件名和原内容。
2. 运行 `.\lp-create\start-layerport.cmd`。Linux 可用 `sh ./lp-create/start-layerport.sh`。第一次会联网校验官方原版文件与必要组件。请给本地处理器留出时间和磁盘空间。
3. 安装器不会同意协议。自行阅读 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)，只有同意后才可在新实例的 `eula.txt` 中设置 `eula=true` 并重新启动。
4. 出现 `Done` 后可在控制台进行实测。输入 `stop` 正常关服。新实例默认绑定 `127.0.0.1` 并开启正版验证。

若需原版核心路径，安装到另一个空目录并省去 `--neo-api auto`。在已创建的实例目录可以直接执行以下命令，其中最后一行也需要先同意 EULA。

```powershell
java -jar .\layerport-0.1.0-alpha.6.jar scan --target 1.21.1 --mods .\mods --report .\inventory.json
java -jar .\layerport-0.1.0-alpha.6.jar check --target 1.21.1 --mods .\mods --report .\core-links.json
java -jar .\layerport-0.1.0-alpha.6.jar server --target 1.21.1 --neo-api auto -- nogui
```

`scan` 读取发布物和依赖图。`check` 专门检查**核心路径**的符号转换，Create 在此路径会报告缺失调用。实际 API 路径以启动报告和行为测试为准。`--offline` 只要求加载器使用已有缓存，第三方模组自己可能检查更新。默认缓存是工作目录下的 `.layerport/cache`，可在 `-jar` 前传入 `-Dlayerport.cache=绝对路径`。

依赖图、源版本、转换策略、警告和阻断原因保存在 `.layerport/report.json`。如来源判定不明确，可用 `--sources 文件.json` 提供从原始 JAR 的 64 位小写 SHA-256 到真实游戏版本的 JSON 对象，声明仍须符合原有约束。更换游戏或模组列表时请创建新实例。不要删除锁文件去强行打开旧世界。

## 客户端

`install-client --target 1.21.1 --dir <独立启动器根目录>` 生成继承官方版本的 JSON 和本地库，不更改启动器账号、配置列表或已有版本文件。请先用启动器安装正版原版，使用单独的游戏目录，保留原版账号验证。部分启动器可能忽略继承参数、重写类路径或尝试重新下载本地库。客户端检查只覆盖报告列出的节点，只有实际进入游戏并测试的功能才算实测。当前没有给 PCL、HMCL、Prism、FCL 或 Android 做整体兼容承诺。

## 源码构建和复测

使用 Python 3.11 或以上。核心构建可用 JDK 21 或 25，完整构建需要 JDK 25。无第三方 Python 包要求。`libraries.lock.json` 锁定构建依赖。先构建核心版，再准备游戏编译输入。将 JDK 25 的 `bin` 放在 PATH 首位，并将 `JAVA21_HOME` 指向 Java 21 根目录。1.21.1 的 API 处理器和游戏都要求 Java 21。下面的命令在仓库根目录执行。

```powershell
python build.py --test
& "$env:JAVA21_HOME\bin\java.exe" -jar dist/layerport-0.1.0-alpha.6.jar prepare-api --target 1.21.1
java -jar dist/layerport-0.1.0-alpha.6.jar prepare --target 26.1.2
java -jar dist/layerport-0.1.0-alpha.6.jar prepare --target 26.4
python build.py --offline --neo-api .layerport/cache/profiles/neo-21.1.268 --game26 .layerport/cache --game2612 .layerport/cache --test
python tests/installation.py dist/layerport-0.1.0-alpha.6.jar
python tests/matrix.py list
```

完整构建输出在 `dist`。`prepare-api` 只准备本机文件。游戏、补丁生成物、第三方模组及映射内容均不打入发行包。集成测试使用新目录、回环地址和独立存档。`tests/matrix.py fetch` 仅从锁定的 Modrinth 发布链接取回用户选定的原始文件，校验 SHA-512、SHA-256 和大小。请先确认对应模组许可证。`run` 的独立服务端测试须由同意协议的操作者显式指定 `--accept-eula`。

模组和其 Mixin 插件会以当前账户权限执行。完整性校验无法代替对模组作者的信任。建议使用低权限账户和隔离环境。旧版仍有历史安全风险，请勿暴露到公网。

## 阅读顺序

- [机械动力 1.21.1](docs/Create-1.21.1.md) 和 [测试方法](docs/Testing.md)
- [当前架构](docs/Architecture.md) 和 [参考资料](docs/Research.md)
- [兼容性实测](docs/Compatibility.md)、[性能记录](docs/Performance.md)、[待解决问题](docs/Limitations.md)
- [Windows 安装器](installer/README.md) 和 [安装验证摘要](docs/installation.json)
- [更新日志](CHANGELOG.md)、[第三方组件](THIRD-PARTY-NOTICES.md) 和 [项目许可证](LICENSE)

本项目是社区实验，与 Mojang 或 Microsoft 没有隶属关系，未经其批准或背书。
