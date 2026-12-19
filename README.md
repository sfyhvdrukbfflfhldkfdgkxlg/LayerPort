# LayerPort

Minecraft Java 版实验性跨版本模组加载器。这里保存可下载版本、现场测试摘要和完整开发历史。游戏、第三方模组、账号和世界文件均不随仓库分发。

**[下载 Windows 安装器、加载器与源码](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/releases/tag/gearwork-33-expedition-26)** · [实测索引](compatibility.csv) · [许可证](LICENSE) · [第三方说明](THIRD-PARTY-NOTICES.md)

| 想玩的版本 | 选择 | 验证范围 |
|---|---|---|
| 1.21.1 八代工坊 33 | `Gearwork33-Setup.exe` | 33 个客户端原包，31 个服务端原包。含机械动力 6.0.10、通用机械、AE2、两个 1.20.1 Forge 附属、Incendium 和 26.4 的村庄扩展 |
| 1.21.1 八代工坊 32 | `Gearwork32-Setup.exe` | 上一版，32 个客户端原包，30 个服务端原包。请使用独立新目录 |
| 26.4 探索包 | `Expedition-26.4-Setup.exe` | 15 个原包，覆盖八个来源版本。测试了地形、村庄、地牢、编辑、区块生成和真实试玩。未运行机械动力 |
| 自行组包或编译 | `LayerPort-0.1.0-alpha.3.zip` | 独立加载器、源码、构建脚本、自动化测试、文档及 360 条实测记录。含失败和待核查项 |

## 安装和运行

1. 使用 Windows x64，在新目录中安装。安装器联网从上游取得文件并校验摘要，程序未签名。不要覆盖已有实例，也不要导入正式存档。
2. 进入实例目录，先读使用说明。运行 `1-HMCL.cmd` 并用正版账号登录，或运行 `2-Demo.cmd` 进入游戏自带的限时试玩。
3. 本机独立服务端入口为 `3-Server.cmd`。首次运行须自行确认 [Minecraft EULA](https://www.minecraft.net/zh-hans/eula)。默认只监听本机并开启正版验证。

## 真实测试边界

1.21.1 的机械动力路径使用固定版本 NeoForge 21.1.268 游戏接口与补丁，由 LayerPort 管理启动、类加载、转换和生命周期。对旧模组的支持取决于具体文件和适配路径。仅将游戏版本加入清单不代表任意模组可用。

33 包版通过 64 项机械动力原包测试，客户端实测冲压、渲染、JEI 和重进世界。独立服务端在 30 个自然观测窗口累计运行 3,602.999 秒、72,060 刻，产出和 128 格外远端箱中的 454 个圆石一致，重启后继续生产至 469 个。长测为本机零玩家。未验证真实账号多人连接、持续高负载或正式旧存档迁移。

离线打开源码压缩包里的 `docs/Report.html` 可按版本、加载器和结果筛选测试。详细说明见包内 `docs/Gearwork.md`、`docs/Expedition-26.md`、`docs/Forge-1.20.1.md`、`docs/Performance.md` 和 `docs/Limitations.md`。

## 取回完整 Git 历史

本仓库的交付快照使用 GitHub 网页提交。实际开发仓库的 31 个提交、`main` 分支和三个已标注的版本标签完整保存在发布附件 `LayerPort-0.1.0-alpha.3.bundle`。下载后在新目录旁执行下列命令。

```powershell
git clone -b main .\LayerPort-0.1.0-alpha.3.bundle LayerPort-source
git -C LayerPort-source fsck --full
git -C LayerPort-source rev-parse HEAD
```

对应源码提交为 `ef4e20e29d8022756977354e3d9e982bd13d3311`。发布的源代码 ZIP 与独立加载器 JAR 均已通过独立重建核对，所有下载项的 SHA-256 见发布附件。GitHub 自动生成的 Source code 下载仅包含本交付页所在的快照。
