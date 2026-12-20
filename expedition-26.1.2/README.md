# LayerPort 0.1.0-alpha.5 · 八代远行 26.1.2

[下载 JAR 安装器](Expedition-26.1.2-Setup.jar) · [下载 EXE 安装器](Expedition-26.1.2-Setup.exe) · [校验值](SHA256SUMS.txt)

**Windows x64 · Minecraft Java 26.1.2 · 实验性预发行版**

下载 **Expedition-26.1.2-Setup.jar**（推荐 64 位 Java 21）或 **Expedition-26.1.2-Setup.exe**（.NET Framework 4.8），任选其一。用 SHA256SUMS.txt 校验后安装到空目录。两种安装器均未签名，会从上游下载游戏、Java、HMCL 和模组。完整实例在本机生成。

- 15 个客户端原包，独立服务端 13 个。含 Terralith、Nullscape、When Dungeons Arise、Dungeons and Taverns、Towns and Towers 等。打开 0-探索手册.html 查看探索指令。
- 1-HMCL.cmd 使用正版登录并启用版本隔离，2-Demo.cmd 启动试玩。3-Server.cmd 启动本机服务端，需自行阅读并确认 Minecraft EULA。
- 已复查八处自然地标、17 把酒馆钥匙、昼夜附魔、重启存档与 Sodium、Iris 渲染。新地形生成可能明显停顿。铸造厂齿轮、地中海村庄主教拼接池和酒馆流浪商人奖励存在缺项。未验证真人联机。请备份存档，使用新世界。

本版修复了 alpha.4 在 1.21.1 游戏 API 模式的注册故障。玩机械动力请使用 [1.21.1 工坊 33](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/gearwork-33-expedition-26)，它仍配套 alpha.3。本次用 alpha.5 复测工坊时，机械动力原包首次通过 63/64 项，精密构件副产物断言失败。新世界复测通过 64/64 项。两次结果均保留。

单独的 layerport-0.1.0-alpha.5.jar 是加载器。LayerPort-0.1.0-alpha.5.zip 包含源码、实测构建和离线报告。Git bundle 保存本地开发历史。兼容性表包含失败和历史记录，实测结论只适用于对应组合。

[安装说明](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/bbf796196186261ef5ee82f7f1a17286f4cc28e9/installer/Expedition-26.1.2.md) · [性能记录](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/blob/bbf796196186261ef5ee82f7f1a17286f4cc28e9/docs/Performance.md) · [源代码](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/bbf796196186261ef5ee82f7f1a17286f4cc28e9)

[上一候选版的存档](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/5059437f4fb843731acd2f6d1aaaa73613e5c290/expedition-26.1.2) 仅供回溯，alpha.4 不适用于 1.21.1 API 模式。
