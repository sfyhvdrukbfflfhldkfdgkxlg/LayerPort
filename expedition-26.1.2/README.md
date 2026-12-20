# LayerPort 0.1.0-alpha.4 · 八代远行 26.1.2

> **1.21.1 使用提示**
> alpha.4 是 26.1.2 的候选构建，1.21.1 游戏 API 模式会在注册阶段失败。请继续使用工坊 33 随附的 alpha.3。26.1.2 整合包的实测结果不受影响。

[下载 JAR 安装器](Expedition-26.1.2-Setup.jar) · [下载 EXE 安装器](Expedition-26.1.2-Setup.exe) · [校验值](SHA256SUMS.txt)

适用于 Windows x64 和 Minecraft Java 版 26.1.2 的实验性探索整合包。请用新目录、新世界。要玩机械动力，请使用[八代工坊 33（1.21.1）](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/gearwork-33-expedition-26)。

### 安装

下载 **Expedition-26.1.2-Setup.jar**（推荐用 64 位 Java 21 打开）或同名 EXE（.NET Framework 4.8）。先核对 `SHA256SUMS.txt`。两种安装器未签名，使用同一份 5,611 项清单。运行时从上游下载游戏、HMCL、Java 25 和原始模组。安装后打开 `0-探索手册.html` 查看玩法。

- 客户端 15 个原包，服务端 13 个。含 Terralith、Nullscape、When Dungeons Arise、Dungeons and Taverns、Towns and Towers、WorldEdit 等，覆盖 1.7.10 到 26.4 的八个来源版本。
- 实测服务端建档和重启、八处自然生成点、17 把钥匙、昼夜附魔与经验合并。客户端用游戏试玩进入世界并保存。Sodium 和 Iris 在默认配置和独立测试光影下均完成验证。
- 仅覆盖锁定组合。酒馆缺少流浪商人地图奖励函数，铸造厂交叉走廊有两处缺失装饰。未验证真人联机、任意第三方光影或其他整合包存档。服务端首次启动须自行阅读并确认 Minecraft EULA。

### 开发文件

`layerport-0.1.0-alpha.4.jar` 是独立加载器。大写 LayerPort 的 ZIP 含源码、文档、离线报告和实测构建。Git bundle 保存本地开发历史，分支为 `expedition-2612`。兼容性表包含失败记录和历史构建。

[安装和限制](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/f71cea0b22e16d5f75e668c05135d5b3060a2da1/installer/Expedition-26.1.2.md) · [备用下载](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/downloads/expedition-26.1.2)
