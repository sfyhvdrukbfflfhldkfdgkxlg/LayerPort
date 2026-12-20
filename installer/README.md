# Windows 安装器

两种安装器都面向 Windows x64。EXE 需要 .NET Framework 4.8，JAR 需要带 Swing 的 Java 8 或更高版本。完整的安装包需要联网获取上游内容，首次下载与本机生成 API 都会花时间。与安装器放在一起的 `Gearwork39` 目录若具有相同清单摘要，图形界面会提供复用选项。复制的是清单列明的二进制和资源。用户的世界、游戏配置、安装时的同意标志和账号都不属于输入。

## 26.1.2 八代远行

Windows x64 可使用 `Expedition-26.1.2-Setup.jar` 或同名 EXE。安装到独立的空目录，使用随附的 Java 25 运行游戏。客户端包含 Sodium 和 Iris。独立服务端不加载这两个渲染模组。使用方法、实测范围和限制见[远行 26.1.2](Expedition-26.1.2.md)。

## JAR 安装器

`Expedition-26.1.2-Setup.jar`、`Gearwork39-Setup.jar`、`Gearwork33-Setup.jar`、`Gearwork32-Setup.jar`、`Expedition-26.4-Setup.jar` 是独立的 Java 安装器，双击或用下方命令启动中文界面。需要能够运行 Swing 的 Java 8 或更高版本。建议使用 64 位 Java 21。该安装器本身不调用 EXE 安装器。游戏、HMCL 和依赖的安装目标仍为 Windows x64。另一种 EXE 安装器使用 .NET Framework 4.8，两种格式使用同一份锁定清单。

```powershell
java -jar .\Gearwork39-Setup.jar
java -jar .\Gearwork39-Setup.jar --info
java -jar .\Gearwork39-Setup.jar --install 'D:\Games\Gearwork39'
java -jar .\Gearwork39-Setup.jar --verify 'D:\Games\Gearwork39'
java -jar .\Gearwork39-Setup.jar --install 'D:\Games\Copy39' --source 'D:\Games\Gearwork39' --offline
java -jar .\Expedition-26.4-Setup.jar --install 'D:\Games\Expedition'
```

每行是独立的用法。遇到中断，使用同一文件、同一目录重试。完整安装后优先打开 `0-探索手册.html` 或工坊手册。`1-HMCL.cmd` 用于正版启动，`2-Demo.cmd` 使用内置试玩，`3-Server.cmd` 启动回环地址的独立服务端。请勿在安装目录中混用其他版本。两种安装器均未签名。

## 安装或校验

双击 `Gearwork39-Setup.exe` 打开中文安装界面，选择一个新的本地目录。给启动器、API 构建缓存和新世界至少预留 4 GB。校验时选择已有实例的根目录。请使用不含分号的路径。由于 JVM 及第三方工具对长路径处理不一，建议使用较短的根目录。

PowerShell 可以通过等待进程取得明确的退出状态。以下路径为示例。`--info` 显示安装计划摘要。`--verify` 校验已有实例。`--install` 安装到独立目录。`--source` 指向同版实例或经校验的开发缓存。`--offline` 在输入缺失时停止。

```powershell
$exe = (Resolve-Path .\Gearwork39-Setup.exe).Path
& $exe --info | Out-Host
& $exe --install 'D:\Games\Gearwork39' | Out-Host
if ($LASTEXITCODE -ne 0) { throw '安装未完成' }
& $exe --verify 'D:\Games\Gearwork39' | Out-Host
& $exe --install 'D:\Games\Gearwork39-Copy' --source 'D:\Games\Gearwork39' --offline | Out-Host
```

`.gearwork-install` 标记正在安装或已完成的清单版本。`Gearwork.json` 是完成标记。中断后可用同一安装器继续未完成的安装。重试会拒绝不同清单、已有不同内容的文件和目录链接，完整实例不会被覆盖。`options.txt` 与 `server.properties` 会由游戏改写，校验已有实例时不要求这两个文件的字节保持原样。清单之外的顶层模组会触发校验失败。校验功能不会清理或修复世界。

工坊 39 的两个安装器采用相同的 4,911 项清单。离线重装时请将 `--source` 指向已安装的同版本实例根目录，其中应有 `Gearwork.json`。工坊 33 和 alpha.6-dev 使用的清单不同。请为目标选择新的空目录。发布版的双格式与游戏内测试见[安装回执](../docs/installation-39.json)。

在 Windows x64 上，安装器 JAR 的 `--info` 和 `--verify` 已用 Zulu 8u514、17.0.21.1、21.0.13.1 和 25.0.5.1 复核。四次校验指向同一份未启动游戏的实例。运行 1.21.1 游戏时仍请选用随包准备的 Java 21。首次下载涉及数千个资源文件，小文件写入时百分比可能长时间变化很小。

### 核对下载文件

将发布页中的 `SHA256SUMS.txt` 与下载的安装器放在同一个目录。在该目录打开 PowerShell，按实际下载的文件修改第一行。

```powershell
$name = 'Gearwork39-Setup.exe'
$lines = @(Get-Content -LiteralPath '.\SHA256SUMS.txt' | Where-Object { $_.EndsWith('  ' + $name) })
if ($lines.Count -ne 1) { throw '找不到唯一的安装器摘要' }
$actual = (Get-FileHash -LiteralPath $name -Algorithm SHA256).Hash.ToLowerInvariant()
if ($lines[0] -cne ($actual + '  ' + $name)) { throw '文件摘要不符，请重新下载' }
Write-Output "校验通过  $name"
```

这里的校验用于确认下载文件与发行附件一致。安装后的 `--verify` 另行检查游戏、模组和脚本。

## 复用已经锁定的发行清单

使用 JDK 25 和 Python 3.12，在工程根目录执行下列命令。准备好对应版本的加载器、EXE 及其同名 `.exe.sha256`。从发布页下载时，可取 `SHA256SUMS.txt` 内对应 EXE 的完整一行，保存为同名校验文件，使用纯 ASCII 编码。工具只读取自有 EXE 内的压缩清单，核对清单指纹、加载器字节与内嵌库。

```powershell
python installer/setup_jar.py --setup dist/Gearwork39-Setup.exe --loader dist/layerport-0.1.0-alpha.6.jar --out dist/Gearwork39-Setup.jar
```

工坊 39 使用 alpha.6。复核历史版工坊 33 请使用[上一版源码](https://github.com/sfyhvdrukbfflfhldkfdgkxlg/LayerPort/tree/gearwork-33-expedition-26)。工坊 32 使用 alpha.2，工坊 33 与远行 26.4 使用 alpha.3。首发的 26.4 JAR 在工坊的 `cpw/mods` 路径识别修复前构建，26.4 清单不含该依赖路径。仅在需要逐字节复现首发 **26.4** 安装器时，于上一版源码的全新副本运行 `git apply installer/first-26.4.diff`，再用上面的命令替换文件名后重建。不要对工坊使用该历史补丁。26.1.2 使用 alpha.5，完整命令见[远行 26.1.2](Expedition-26.1.2.md)。

## 文件组成与来源

- 安装器内含 LayerPort 自身、压缩后的文件清单、启动脚本、说明、离线工坊手册和图标。清单按每个目标文件锁定长度和 SHA-256。`mods.lock.json` 列出原包发行页信息、许可标识和下载地址。
- 1.21.1 官方客户端、服务端、依赖、语言和声音从锁定的游戏清单读取。本机由 `prepare-api` 分别构建服务端和客户端游戏补丁，再复核派生文件。完整本机测试实例不会放入源代码包。
- 26.4 的探索清单直接准备 Java 25 游戏环境和两端资源，另保留访问权限检查所需的原版客户端缓存，无需生成 1.21.1 API。
- 运行时及 HMCL 的地址、文件长度和散列见 [platform.lock.json](platform.lock.json)。Java 21 含 JavaFX。Java 25 用于区块任务子进程。下载先进入独立临时文件，检查长度和摘要后移动到最终位置。
- 正常启动脚本不读取或写入账号。HMCL 的登录、版本选择和授权由用户完成。试玩入口使用游戏的 `--demo`，禁用多人游戏和聊天。服务端初始为本机回环且开启正版验证，安装器不会生成 `eula.txt`。
- 本地构建的 EXE 没有代码签名。文件旁的 `.sha256` 用于本地完整性对照，不能单独认证发布者。请核实来源。不要将安装完的目录整体上传或转发。

## 重建和测试

使用完整源码发行包内的 `dist` 加载器，或先按 [项目说明](../README.md) 从源代码完成带 API 的构建。需要 Windows 自带 .NET Framework 4.8 编译工具、JDK 25、Python 3.11 或以上。以下命令从项目根目录执行，仅读取清单中已锁定的输入。

```powershell
python installer/build.py --instance 'D:\Games\Gearwork39' --check
python installer/build.py --instance 'D:\Games\Gearwork39' --out dist/Gearwork39-Setup.exe
python installer/build.py --instance 'D:\Games\Gearwork39' --jar
python tests/installation.py dist/layerport-0.1.0-alpha.6.jar
```

复核上一版的安装包时，请在对应版本的源码和实例上执行下面的命令。

```powershell
python installer/build.py --instance 'D:\Games\Gearwork33' --check
python installer/build.py --instance 'D:\Games\Gearwork33' --out dist/Gearwork33-Setup.exe
python installer/build.py --instance 'D:\Games\Gearwork33' --jar
python installer/build.py --expedition 26.4 --instance 'D:\Games\Expedition' --jar
python tests/installation.py dist/layerport-0.1.0-alpha.3.jar
```

`--check` 重建计划后核对已有实例的清单指纹。Java 编译器版本、加载器字节或说明内容变化都可能改变清单。旧式 C# 编译器写入生成信息，因此两次 EXE 构建的字节摘要不要求相同。复核本次交付请使用对应的 `.sha256` 和 `--info`。

使用 `--cache` 构建需要完整的开发缓存布局。`game` 中放置锁定的游戏输入，`client-libs` 为 Maven 目录，`test-assets` 保存资源索引和对象，`profiles` 包括两端生成完的 API，`mods` 为原始发行件，`launchers` 和 `java` 存放锁定的 HMCL 与运行时压缩包。全部按源清单复核。公开的真实安装与快捷方式测试见[测试方法](../docs/Testing.md)。
