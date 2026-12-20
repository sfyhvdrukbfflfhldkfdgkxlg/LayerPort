# LayerPort

> **26.1.2 八代远行现已更新至 alpha.5。** 修复了 alpha.4 在 1.21.1 游戏 API 模式的注册故障。已有工坊 33 和 26.4 远行仍使用各自安装器提供的 alpha.3，请保留整套配置。

[源码与说明](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort) · [26.1.2 预发行版](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/expedition-26.1.2) · [1.21.1 与 26.4 预发行版](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/gearwork-33-expedition-26)

## 下载

**[26.1.2 八代远行](expedition-26.1.2)** · [校验清单](expedition-26.1.2/SHA256SUMS.txt) · [安装说明](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/main/installer/Expedition-26.1.2.md)

Windows x64 任选一种安装器。JAR 安装器可直接用 Java 8 或更高版本启动，推荐使用 64 位 Java 21。安装后使用整合包准备好的运行时。

| 游戏与整合包 | JAR | EXE | 实测范围 |
| --- | --- | --- | --- |
| 26.1.2 八代远行 | [下载 JAR](expedition-26.1.2/Expedition-26.1.2-Setup.jar) | [下载 EXE](expedition-26.1.2/Expedition-26.1.2-Setup.exe) | 客户端 15 个原包，服务端 13 个。酒馆、结构、地形、Sodium 和 Iris |
| 1.21.1 八代工坊 33 | [下载 JAR](Gearwork33-Setup.jar) | [下载 EXE](Gearwork33-Setup.exe) | 客户端 33 包，服务端 31 包。含机械动力 6.0.10、通用机械、AE2 和两个 1.20.1 Forge 附属 |
| 1.21.1 八代工坊 32 | [下载 JAR](Gearwork32-Setup.jar) | [下载 EXE](Gearwork32-Setup.exe) | 上一版，客户端 32 包，服务端 30 包 |
| 26.4 八代远行 | [下载 JAR](Expedition-26.4-Setup.jar) | [下载 EXE](Expedition-26.4-Setup.exe) | 两端各 15 包。覆盖地形、村庄、地牢、编辑、区块预生成。未包含机械动力 |

### 安装与验证

安装器未签名。26.1.2 请核对[单独清单](expedition-26.1.2/SHA256SUMS.txt)，其余版本请核对[原清单](SHA256SUMS.txt)，使用新目录联网安装。双击或执行 `java -jar Gearwork33-Setup.jar`。核验已安装目录请加 `--verify "D:\Games\Gearwork33"`。完整说明见[安装器文档](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/main/installer/README.md)。

- `1-HMCL.cmd` 用正版账号登录。启动游戏需开启版本隔离。
- `2-Demo.cmd` 使用游戏自带的限时试玩，禁用多人游戏和聊天。
- `3-Server.cmd` 启动回环地址的独立服务端，需自行确认 Minecraft EULA。
- 请使用新世界，避免导入正式存档。安装器从上游下载并校验所需第三方文件。附件不含游戏、第三方模组、账号或存档。

### 实测边界

三套主力整合包在各自的实例中使用八个来源版本的固定原包。支持范围依赖文件版本和实际功能。1.21.1 的机械动力路径需要指定的 NeoForge 游戏补丁和 API。33 包版本通过 64 项机械动力原包测试，验证了试玩冲压、光影、JEI 重进世界和一小时跨区块生产。26.4 实测了内置试玩、存档与服务端双启动。未实测正版账号多人联机。

[工坊实测](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/main/docs/Gearwork.md) · [探索包实测](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/main/installer/Expedition.md) · [兼容性记录](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/main/docs/compatibility.csv)

### 源码与开发记录

- [alpha.5 文件夹](expedition-26.1.2) 包含独立加载器、安装器、源码 ZIP、Git bundle、完整兼容性表和 26.1.2 安装回执。此前的 [alpha.4 快照](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/5059437f4fb843731acd2f6d1aaaa73613e5c290/expedition-26.1.2) 仅供回溯。
- [layerport-0.1.0-alpha.3.jar](layerport-0.1.0-alpha.3.jar) 是加载器本体。安装整合包请使用文件名含 `-Setup` 的文件。
- [LayerPort-0.1.0-alpha.3.zip](LayerPort-0.1.0-alpha.3.zip) 含完整工程、构建脚本、加载器、测试和 `docs/Report.html`，收录 360 条实测记录，包括失败项。[alpha.2 的 ZIP](LayerPort-0.1.0-alpha.2.zip) 对应 32 包版本。
- [Expedition-26.4-Source.zip](Expedition-26.4-Source.zip) 补充探索包和独立 Java 安装器源码，使用同一份 alpha.3 加载器。
- [LayerPort-0.1.0-alpha.3.bundle](LayerPort-0.1.0-alpha.3.bundle) 为前三个加载器版本的 31 个提交与三个开发标签。恢复方法见[仓库首页](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort)。
