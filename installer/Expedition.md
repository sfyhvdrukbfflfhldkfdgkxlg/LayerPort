# 八代远行 26.4

这是面向地形、建筑与编辑工具的独立整合包。两端各 15 个顶层原包，共用 LayerPort 0.1.0-alpha.3。机械动力、通用机械和应用能源请使用 [1.21.1 工坊](../docs/Gearwork.md)。

## 安装和试玩

1. 在 Windows x64 上从发布页取得 `Expedition-26.4-Setup.jar` 或 `Expedition-26.4-Setup.exe`，核对 `SHA256SUMS.txt`。两种安装器任选一种，使用空目录。已安装的实例可以运行 `--verify` 校验。
2. 打开实例中的 `0-探索手册.html` 查看原包链接和指令。正式游戏请通过 `1-HMCL.cmd` 登录，在 HMCL 里使用独立版本目录并选择 Java 25。启动器本身使用另备的 Java 21。
3. `2-Demo.cmd` 使用内置试玩。试玩存档没有开启指令。需要试验定位和建筑放置时，请另建允许指令的测试世界，或使用已同意 EULA 的独立测试服控制台。
4. `3-Server.cmd` 默认只监听本机，保持正版验证。初次启动后请自行阅读并确认 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)。在服务端控制台输入 `stop` 保存并关服。

## 兼容范围

| 来源 | 主要内容 | 范围 |
| --- | --- | --- |
| 1.7.10 Forge | WorldEdit | 选择、编辑与撤销等已测路径 |
| 1.12.2 Forge | Additional Structures | 旧建筑资源、放置及持久化 |
| 1.16.5 Forge | When Dungeons Arise | 结构与生成数据 |
| 1.18.2 Forge | ChoiceTheorem’s Overhauled Village | 村庄、模板与拼图池 |
| 1.19.2 | Nullscape | 末地地形、特征与生物群系 |
| 1.20.1 | Terralith | 主世界地形、特征与生物群系 |
| 1.21.1 | Moog's Voyager Structures、Clumps | 建筑与经验球合并 |
| 26.4 | Fabric API、Moog's Structure Lib、Chunky、Carpet、Dungeons and Taverns、Cristel Lib、Towns and Towers | 接口、预生成、指令、建筑与配置 |

表格列出选用的来源版本。部分发行件同时支持其他版本。旧内容包经过数据、结构或配置适配，未执行全部旧加载器逻辑。特定原包和路径的成功不代表整个旧版生态兼容。文件名、SHA-256、下载来源和完整版本范围由 `tests/cases.json` 的 `expedition-26-towns` 与 `tests/mods.lock.json` 锁定。

## 复测记录

[原始测量摘要](expedition-results.json) 包含模组与加载器指纹、退出码、帧哈希、存档摘要、HMCL 解析和安装负向测试。在独立实例中实测了以下路径。

- 从空目录联网安装，锁定 6,271 个文件。重新从安装目录构造清单的 SHA-256 为 `1df3b2c5402016c43fd55274051b4ef996e175c88246aa5ec401c21d3b174916`。使用 Java 8 的 JAR 安装器从同版目录离线复装，然后分别用 JAR 和 EXE 校验。篡改 `demo.args`、增加陌生模组和覆盖完整目标目录均被拒绝。
- 真实 HMCL 解析出 26.4 及派生版本、116 个库、1 份加载器，入口为 `io.layerport.boot.Boot`。此项没有登录账号。
- `3-Server.cmd` 两次启动同一新世界，分别用时 141.438 秒和 48.500 秒，退出码均为 0。控制台运行 `combined.voyager`，包含数据重载、Carpet、经验球、编辑、战利品、结构、区块预生成和重启持久化。测试临时更改本机端口并关闭空服自动暂停，防止无人时停 tick。
- `2-Demo.cmd` 进入原版试玩世界、渲染标题与世界、生成完整区块并正常存盘。记录到世界时间从 335 走到 437，磁盘时间为 444，数据版本 5136。测试仅在隔离副本中加入 `layerport-explore-1.0.0.jar` 观察器，交付清单不包含它。该测试没有覆盖正版多人联机、长期游玩和所有结构变体。
- 工坊的 JAR 安装器也使用同一份程序。33 包版本的首轮安装曾把 `cpw/mods` 库路径识别为游戏模组目录。已修正为两个实际模组目录，并通过 Java 21 从该中断点续装。32 包版通过 Java 17 离线安装。两者都经过双格式校验和三种负向测试。

## 运行测试

`tests/setup_formats.py` 在新目录中安装并对比双格式校验器。`tests/installed.py` 另外启动游戏，用于已阅读并同意协议的隔离测试。需要完整测试依赖，参见 [Testing](../docs/Testing.md)。每次运行指定新的 `--lab`。若机器资源有限，请依次运行。下列示例以 PowerShell 为准。

```powershell
python tests/setup_formats.py --jar dist/Expedition-26.4-Setup.jar --exe dist/Expedition-26.4-Setup.exe --lab D:\Lab\Format1 --source D:\Games\Expedition
python tests/installed.py --setup dist/Expedition-26.4-Setup.jar --lab D:\Lab\Installed1 --source D:\Games\Expedition --offline --accept-eula
```
