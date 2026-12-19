# 26.4 村庄在 1.21.1 的交叉验证

[八代工坊 32](Gearwork.md) 使用同时发布给 **26.3 和 26.4** 的 [Towns and Towers 1.13.13](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) 和 [Cristel Lib 3.1.13](https://modrinth.com/mod/cristel-lib/version/v197aEhs)。两个发行件都没有标注支持 1.21.1。村庄是大规模数据模组。配置库含 96 个 Java 25 类、两个 Mixin 配置和嵌套依赖。两个原始文件都留在游戏的 `mods` 目录。各自的旧版只用于[独立对照](observations/towns-21-native.json)。

## 复核重点

在相同种子上分别运行原生 NeoForge 26.4 与 LayerPort 1.21.1，使用相同的两个新版原包。每次测试先生成世界，再用独立 JVM 读取同一存档。关服后解析区块记录，不依赖定位命令的回显来判定建筑是否存在。

| 情形 | 自然村庄 X、Z | 拼图部件 | 在首个模板核对的方块 | 证据 |
|---|---|---:|---:|---|
| 默认设置 | 森林 128、224 | 72 | 70 | [原生 26.4](observations/towns-26-loot-native.json) · [1.21.1](observations/towns-back-loot.json) |
| 修改配置 | 丛林 128、−496 | 181 | 80 | [原生 26.4](observations/towns-config-native.json) · [1.21.1](observations/towns-back-config.json) |
| 工坊整包 | 地中海 −304、272 | 74 | 990 | [1.21.1 整包](observations/gearwork-32.json) |

前两行的两端在首轮和重启后都得到相同的村庄坐标、部件布局摘要、模板校验和及配置结果。测试把村庄间距与最小间隔由 51 和 12 改成 34 和 14，盐值改成 9321785，关闭森林村庄。只填一部分配置会被[原生配置库拒绝](observations/towns-config-incomplete.json)。复测使用模组原有的全部结构集合。工坊还加载了其他地形和结构模组，因此第三行独立验证，不与前两行比较位置。

额外放置 `birch_forest_small_house_6`，确认修订后的宝箱战利品键为 `minecraft:chests/village/village_plains_house`。同时检查 8 个木桶的物品、数量和重启持久性。每个世界独立抽取随机物品，跨世界不要求随机数量相同。

## 附着实体为什么会丢失

[第一轮工坊](observations/gearwork-32-frame-before.json)的两次 JVM 都能结束，首轮出现了八条附着实体坐标错误。模板实体可能同时保存局部悬挂点和建造模板时的旧世界坐标。在 1.21.1 的放置路径，实体创建时还能读到旧坐标。

`AnchorRules` 在模板放置的实体标签复制点接入 `StructureAnchor`。仅对携带完整附着点的展示框、画和拴绳结应用已经过镜像、旋转和平移的目标坐标。普通实体路径和游戏对支撑位置的检查保留。安装后首次生成新世界即可使用，无需修改原模板。此转换不会恢复旧存档中早已消失的实体。

复测把 `med_small_house_1` 分别旋转 0、90、180 和 270 度。四个展示框的方位值依次为 2、5、3、4。每个都有石英砖支撑且内含时钟。`anchors-0`、`anchors-1` 和 `anchors-disk` 分别记录生成后、重启后和关服后的结果。[测试脚本](../tests/towns.py)会拒绝丢失、重复、悬空或位置错误的展示框。

## 实现与边界

- `NeoBackport` 按原文件哈希、声明、类数和字节码版本选择转换。对签名包、分版本类目录和非预期方法形状停止转换。用 ASM 处理资源标识符、资源包元数据、加载器查询、单个包资源供应器及文本事件，再通过 `LinkAudit` 在目标环境逐类检查符号。只改变类文件主版本不能通过这些检查。
- `ArchiveAccess` 通过实际档案和已挂载文件系统定位模组根与元数据。纯数据包省略旧式语言入口时，由本机数据视图显式选择数据加载器。原始 TOML 和发行文件保持不变。
- `DownData` 转换 71 份 JSON，包括生成组数量、处理器、战利品函数和两份草丛分布。保留 `data` 下全部 837 个 NBT 模板。可选的 Waystones 补丁不计入这 837 个。未验证与 Waystones、Cloth Config 的联动。
- 原包中有地中海村庄部件引用 `kaisyn:village/exclusives/mediterranean/villager_bishop`，缺少相应拼图池。游戏仍会警告，可能缺少有关装饰。没有猜测其选取概率或添加自制池。
- 仅验证锁定版本。转换后数据供本机游戏使用，安装器从发布源取回原文件，源码包不包含任一模组或转换后的第三方内容。版本清单与下载散列见[输入锁](../tests/mods.lock.json)。

## 复现

使用完整构建和独立测试目录，按[测试方法](Testing.md)准备对应 Java 版本。以下服务端命令只供已同意游戏协议的操作者使用。原生 26.4 对照另外要求已安装的对应 NeoForge 测试服务端。

```powershell
python tests/matrix.py fetch towns-back-loot towns-back-custom towns-26-loot towns-26-custom
python tests/matrix.py run towns-back-loot towns-back-custom --lab .build/runs/towns121 --accept-eula
python tests/matrix.py run towns-26-loot towns-26-custom --native D:\Lab\Neo26 --lab .build/runs/towns26 --accept-eula
```

`--native` 同时尝试独立核心及原生路径。26.4 独立核心的 Cristel Lib 模组查询接口仍有缺口，参见[失败记录](observations/towns-26.json)。不要把原生 26.4 对照记作独立核心通过。
