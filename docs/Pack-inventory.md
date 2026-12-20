# 整合包原始文件的规模

每个整合包按客户端的顶层原包计数。点击名称可打开本次选用的具体发行页。每份文件在读取前都按[模组清单](../tests/mods.lock.json)核对大小和 SHA-256。表格说明各原包提供哪些类型的内容。实际验证范围请看[兼容性记录](Compatibility.md)。

## 计数方法

- 每行只统计外层 JAR 的不同条目名。字节码类统计 `.class` 路径，含原包内附带的类。内含 JAR 单独列出，不再递归计数。Fabric API 把主要功能分在嵌套模块中。
- 结构模板统计 `assets` 或 `data` 下每个命名空间中 `structure` 和 `structures` 目录的 NBT 文件。世界生成 JSON 统计 `data/<命名空间>/worldgen`，其中群系和拼接池是子集，排除了同名标签目录。
- 数据驱动模组可以没有字节码类。代码模组也可能在运行时注册内容。文件计数不能换算为实际出现的建筑数量、已覆盖功能或兼容率。

## 26.1.2 八代远行

客户端含 15 个原包，独立服务端使用其中 13 个。Sodium、Iris 只放在客户端。八个来源版本分别选用 WorldEdit、Additional Structures、When Dungeons Arise、CTOV、Nullscape、Terralith、Dungeons and Taverns、Towns and Towers。版本、来源和行为实测见[安装手册](../installer/Expedition-26.1.2.md)。

| 原包与发行页 | 字节码类 | 内含 JAR | 结构 NBT | 世界生成 JSON | 其中群系 | 其中拼接池 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Fabric API](https://modrinth.com/mod/fabric-api/version/eWibLX0f) | 0 | 43 | 0 | 0 | 0 | 0 |
| [Moog's Structure Lib (moogs_structures)](https://modrinth.com/mod/moogs-structure-lib/version/wUVoyhvX) | 186 | 1 | 1 | 0 | 0 | 0 |
| [MVS - Moog's Voyager Structures](https://modrinth.com/mod/moogs-voyager-structures/version/HR51fyq3) | 0 | 0 | 368 | 434 | 0 | 172 |
| [Clumps](https://modrinth.com/mod/clumps/version/jo7lDoK4) | 15 | 0 | 0 | 0 | 0 | 0 |
| [WorldEdit](https://modrinth.com/mod/worldedit/version/CW7JWsgU) | 976 | 0 | 0 | 0 | 0 | 0 |
| [Additional Structures](https://modrinth.com/mod/additional-structures/version/stoSMZ1p) | 19 | 0 | 183 | 0 | 0 | 0 |
| [When Dungeons Arise](https://modrinth.com/mod/when-dungeons-arise/version/OGv8ukkd) | 79 | 0 | 534 | 160 | 0 | 129 |
| [ChoiceTheorem's Overhauled Village](https://modrinth.com/mod/ct-overhaul-village/version/mL9oaPkZ) | 2 | 0 | 881 | 274 | 0 | 145 |
| [Nullscape](https://modrinth.com/mod/nullscape/version/M1tAEtbt) | 1 | 0 | 34 | 389 | 8 | 5 |
| [Terralith](https://modrinth.com/mod/terralith/version/WeYhEb5d) | 0 | 0 | 169 | 1515 | 134 | 44 |
| [Dungeons and Taverns](https://modrinth.com/mod/dungeons-and-taverns/version/BYUUUeZA) | 0 | 0 | 3312 | 542 | 0 | 337 |
| [Cristel Lib](https://modrinth.com/mod/cristel-lib/version/WWbbl4Rn) | 96 | 1 | 0 | 0 | 0 | 0 |
| [Towns and Towers](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) | 0 | 0 | 837 | 277 | 0 | 187 |
| [Sodium](https://modrinth.com/mod/sodium/version/tZQ3jqnf) | 849 | 9 | 0 | 0 | 0 | 0 |
| [Iris Shaders](https://modrinth.com/mod/iris/version/sZbVsl2Q) | 960 | 5 | 0 | 0 | 0 | 0 |

场景名为 `expedition-2612-cross-client`。

## 26.4 八代远行

| 原包与发行页 | 字节码类 | 内含 JAR | 结构 NBT | 世界生成 JSON | 其中群系 | 其中拼接池 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Fabric API](https://modrinth.com/mod/fabric-api/version/7GNp109z) | 0 | 45 | 0 | 0 | 0 | 0 |
| [Moog's Structure Lib (moogs_structures)](https://modrinth.com/mod/moogs-structure-lib/version/1yvaBW8b) | 187 | 1 | 1 | 0 | 0 | 0 |
| [MVS - Moog's Voyager Structures](https://modrinth.com/mod/moogs-voyager-structures/version/HR51fyq3) | 0 | 0 | 368 | 434 | 0 | 172 |
| [Chunky](https://modrinth.com/mod/chunky/version/TixXfsPc) | 173 | 0 | 0 | 0 | 0 | 0 |
| [Carpet](https://modrinth.com/mod/carpet/version/njLz4gX0) | 735 | 0 | 0 | 0 | 0 | 0 |
| [Clumps](https://modrinth.com/mod/clumps/version/jo7lDoK4) | 15 | 0 | 0 | 0 | 0 | 0 |
| [WorldEdit](https://modrinth.com/mod/worldedit/version/CW7JWsgU) | 976 | 0 | 0 | 0 | 0 | 0 |
| [Additional Structures](https://modrinth.com/mod/additional-structures/version/stoSMZ1p) | 19 | 0 | 183 | 0 | 0 | 0 |
| [When Dungeons Arise](https://modrinth.com/mod/when-dungeons-arise/version/OGv8ukkd) | 79 | 0 | 534 | 160 | 0 | 129 |
| [ChoiceTheorem's Overhauled Village](https://modrinth.com/mod/ct-overhaul-village/version/mL9oaPkZ) | 2 | 0 | 881 | 274 | 0 | 145 |
| [Nullscape](https://modrinth.com/mod/nullscape/version/M1tAEtbt) | 1 | 0 | 34 | 389 | 8 | 5 |
| [Terralith](https://modrinth.com/mod/terralith/version/WeYhEb5d) | 0 | 0 | 169 | 1515 | 134 | 44 |
| [Dungeons and Taverns](https://modrinth.com/mod/dungeons-and-taverns/version/xIZY0Uqm) | 0 | 0 | 5419 | 1087 | 0 | 735 |
| [Cristel Lib](https://modrinth.com/mod/cristel-lib/version/v197aEhs) | 96 | 1 | 0 | 0 | 0 | 0 |
| [Towns and Towers](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) | 0 | 0 | 837 | 277 | 0 | 187 |

场景名为 `expedition-26-towns`。

## 1.21.1 八代工坊 33

| 原包与发行页 | 字节码类 | 内含 JAR | 结构 NBT | 世界生成 JSON | 其中群系 | 其中拼接池 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Create](https://modrinth.com/mod/create/version/UjX6dr61) | 2692 | 3 | 67 | 6 | 0 | 0 |
| [Create Crafts & Additions](https://modrinth.com/mod/createaddition/version/hsjVajlP) | 275 | 1 | 0 | 0 | 0 | 0 |
| [Mekanism](https://modrinth.com/mod/mekanism/version/5KzzycBT) | 2975 | 0 | 0 | 43 | 0 | 0 |
| [Applied Energistics 2](https://modrinth.com/mod/ae2/version/7Ac6mXbf) | 1825 | 0 | 0 | 3 | 1 | 0 |
| [GuideME](https://modrinth.com/mod/guideme/version/QeYKsstN) | 5113 | 0 | 0 | 0 | 0 | 0 |
| [Farmer's Delight](https://modrinth.com/mod/farmers-delight/version/XTVZDOol) | 292 | 0 | 5 | 19 | 0 | 0 |
| [Kotlin for Forge](https://modrinth.com/mod/kotlin-for-forge/version/9ZlVvei8) | 0 | 11 | 0 | 0 | 0 | 0 |
| [Create Slice & Dice](https://modrinth.com/mod/slice-and-dice/version/D6mQaFRW) | 122 | 2 | 0 | 0 | 0 | 0 |
| [Create Jetpack](https://modrinth.com/mod/create-jetpack/version/sCwiqLqq) | 26 | 1 | 0 | 0 | 0 | 0 |
| [CC: Tweaked](https://modrinth.com/mod/cc-tweaked/version/2jhB1Ii4) | 1263 | 2 | 0 | 0 | 0 | 0 |
| [Refined Storage](https://modrinth.com/mod/refined-storage/version/lHHiI26k) | 1508 | 0 | 0 | 0 | 0 | 0 |
| [Mechanicals Lib](https://modrinth.com/mod/mechanicals-lib/version/GBSlpwLT) | 106 | 3 | 0 | 0 | 0 | 0 |
| [Create Mechanical Extruder](https://modrinth.com/mod/create-mechanical-extruder/version/hXjb2B03) | 51 | 0 | 0 | 0 | 0 | 0 |
| [Create: New Age](https://modrinth.com/mod/create-new-age/version/IwtuwMZy) | 178 | 2 | 0 | 4 | 0 | 0 |
| [Just Enough Items (JEI)](https://modrinth.com/mod/jei/version/Eynzc0hl) | 3878 | 0 | 0 | 0 | 0 | 0 |
| [MezzConfig](https://modrinth.com/mod/mezzconfig/version/EhHegHg5) | 0 | 1 | 0 | 0 | 0 | 0 |
| [Create: Ender Transmission](https://modrinth.com/mod/create-ender-transmission/version/c1qVA71x) | 32 | 0 | 0 | 0 | 0 | 0 |
| [FerriteCore](https://modrinth.com/mod/ferrite-core/version/x7kQWVju) | 77 | 0 | 0 | 0 | 0 | 0 |
| [WorldEdit](https://modrinth.com/mod/worldedit/version/CW7JWsgU) | 976 | 0 | 0 | 0 | 0 | 0 |
| [Additional Structures](https://modrinth.com/mod/additional-structures/version/stoSMZ1p) | 19 | 0 | 183 | 0 | 0 | 0 |
| [When Dungeons Arise](https://modrinth.com/mod/when-dungeons-arise/version/OGv8ukkd) | 79 | 0 | 534 | 160 | 0 | 129 |
| [ChoiceTheorem's Overhauled Village](https://modrinth.com/mod/ct-overhaul-village/version/mL9oaPkZ) | 2 | 0 | 881 | 274 | 0 | 145 |
| [Nullscape](https://modrinth.com/mod/nullscape/version/M1tAEtbt) | 1 | 0 | 34 | 389 | 8 | 5 |
| [Terralith](https://modrinth.com/mod/terralith/version/WeYhEb5d) | 0 | 0 | 169 | 1515 | 134 | 44 |
| [Moog's Structure Lib (moogs_structures)](https://modrinth.com/mod/moogs-structure-lib/version/lS90J0dm) | 195 | 1 | 1 | 0 | 0 | 0 |
| [MVS - Moog's Voyager Structures](https://modrinth.com/mod/moogs-voyager-structures/version/HR51fyq3) | 0 | 0 | 368 | 434 | 0 | 172 |
| [Chunky](https://modrinth.com/mod/chunky/version/clZl7fXX) | 176 | 0 | 0 | 0 | 0 | 0 |
| [Carpet](https://modrinth.com/mod/carpet/version/f2mvlGrg) | 715 | 0 | 0 | 0 | 0 | 0 |
| [Cristel Lib](https://modrinth.com/mod/cristel-lib/version/v197aEhs) | 96 | 1 | 0 | 0 | 0 | 0 |
| [Towns and Towers](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) | 0 | 0 | 837 | 277 | 0 | 187 |
| [Incendium Legacy](https://modrinth.com/mod/incendium/version/7mVvV9Th) | 0 | 0 | 344 | 494 | 13 | 171 |
| [Sodium](https://modrinth.com/mod/sodium/version/uMOpc5uV) | 72 | 5 | 0 | 0 | 0 | 0 |
| [Iris Shaders](https://modrinth.com/mod/iris/version/KduFYu4t) | 948 | 6 | 0 | 0 | 0 | 0 |

场景名为 `gearwork-33-client`。

## 1.21.1 八代工坊 32 保留版

| 原包与发行页 | 字节码类 | 内含 JAR | 结构 NBT | 世界生成 JSON | 其中群系 | 其中拼接池 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Create](https://modrinth.com/mod/create/version/UjX6dr61) | 2692 | 3 | 67 | 6 | 0 | 0 |
| [Create Crafts & Additions](https://modrinth.com/mod/createaddition/version/hsjVajlP) | 275 | 1 | 0 | 0 | 0 | 0 |
| [Mekanism](https://modrinth.com/mod/mekanism/version/5KzzycBT) | 2975 | 0 | 0 | 43 | 0 | 0 |
| [Applied Energistics 2](https://modrinth.com/mod/ae2/version/7Ac6mXbf) | 1825 | 0 | 0 | 3 | 1 | 0 |
| [GuideME](https://modrinth.com/mod/guideme/version/QeYKsstN) | 5113 | 0 | 0 | 0 | 0 | 0 |
| [Farmer's Delight](https://modrinth.com/mod/farmers-delight/version/XTVZDOol) | 292 | 0 | 5 | 19 | 0 | 0 |
| [Kotlin for Forge](https://modrinth.com/mod/kotlin-for-forge/version/9ZlVvei8) | 0 | 11 | 0 | 0 | 0 | 0 |
| [Create Slice & Dice](https://modrinth.com/mod/slice-and-dice/version/D6mQaFRW) | 122 | 2 | 0 | 0 | 0 | 0 |
| [Create Jetpack](https://modrinth.com/mod/create-jetpack/version/sCwiqLqq) | 26 | 1 | 0 | 0 | 0 | 0 |
| [CC: Tweaked](https://modrinth.com/mod/cc-tweaked/version/2jhB1Ii4) | 1263 | 2 | 0 | 0 | 0 | 0 |
| [Refined Storage](https://modrinth.com/mod/refined-storage/version/lHHiI26k) | 1508 | 0 | 0 | 0 | 0 | 0 |
| [Mechanicals Lib](https://modrinth.com/mod/mechanicals-lib/version/GBSlpwLT) | 106 | 3 | 0 | 0 | 0 | 0 |
| [Create Mechanical Extruder](https://modrinth.com/mod/create-mechanical-extruder/version/fFDOEXAA) | 49 | 0 | 0 | 0 | 0 | 0 |
| [Create: New Age](https://modrinth.com/mod/create-new-age/version/IwtuwMZy) | 178 | 2 | 0 | 4 | 0 | 0 |
| [Just Enough Items (JEI)](https://modrinth.com/mod/jei/version/Eynzc0hl) | 3878 | 0 | 0 | 0 | 0 | 0 |
| [MezzConfig](https://modrinth.com/mod/mezzconfig/version/EhHegHg5) | 0 | 1 | 0 | 0 | 0 | 0 |
| [Create: Ender Transmission](https://modrinth.com/mod/create-ender-transmission/version/eI9pk5JC) | 32 | 0 | 0 | 0 | 0 | 0 |
| [FerriteCore](https://modrinth.com/mod/ferrite-core/version/x7kQWVju) | 77 | 0 | 0 | 0 | 0 | 0 |
| [WorldEdit](https://modrinth.com/mod/worldedit/version/CW7JWsgU) | 976 | 0 | 0 | 0 | 0 | 0 |
| [Additional Structures](https://modrinth.com/mod/additional-structures/version/stoSMZ1p) | 19 | 0 | 183 | 0 | 0 | 0 |
| [When Dungeons Arise](https://modrinth.com/mod/when-dungeons-arise/version/OGv8ukkd) | 79 | 0 | 534 | 160 | 0 | 129 |
| [ChoiceTheorem's Overhauled Village](https://modrinth.com/mod/ct-overhaul-village/version/mL9oaPkZ) | 2 | 0 | 881 | 274 | 0 | 145 |
| [Nullscape](https://modrinth.com/mod/nullscape/version/M1tAEtbt) | 1 | 0 | 34 | 389 | 8 | 5 |
| [Terralith](https://modrinth.com/mod/terralith/version/WeYhEb5d) | 0 | 0 | 169 | 1515 | 134 | 44 |
| [Moog's Structure Lib (moogs_structures)](https://modrinth.com/mod/moogs-structure-lib/version/lS90J0dm) | 195 | 1 | 1 | 0 | 0 | 0 |
| [MVS - Moog's Voyager Structures](https://modrinth.com/mod/moogs-voyager-structures/version/HR51fyq3) | 0 | 0 | 368 | 434 | 0 | 172 |
| [Chunky](https://modrinth.com/mod/chunky/version/clZl7fXX) | 176 | 0 | 0 | 0 | 0 | 0 |
| [Carpet](https://modrinth.com/mod/carpet/version/f2mvlGrg) | 715 | 0 | 0 | 0 | 0 | 0 |
| [Cristel Lib](https://modrinth.com/mod/cristel-lib/version/v197aEhs) | 96 | 1 | 0 | 0 | 0 | 0 |
| [Towns and Towers](https://modrinth.com/mod/towns-and-towers/version/vHZIKy6e) | 0 | 0 | 837 | 277 | 0 | 187 |
| [Sodium](https://modrinth.com/mod/sodium/version/uMOpc5uV) | 72 | 5 | 0 | 0 | 0 | 0 |
| [Iris Shaders](https://modrinth.com/mod/iris/version/KduFYu4t) | 948 | 6 | 0 | 0 | 0 | 0 |

场景名为 `gearwork-32-client`。

## 在自己的目录复核

在仓库根目录使用 Python 3.11 或更新版本。`--mods` 指向安装后的客户端模组目录或已有的原包缓存。脚本只读取清单指定的 JAR，不运行游戏，不修改文件。换其他整合包时同时更换场景名和目录。若只想打印表格，可省略 `--check` 及其路径。

```powershell
python tests/pack_inventory.py --case expedition-2612-cross-client --mods 'D:\Games\Expedition-26.1.2\.minecraft\versions\26.1.2-LayerPort-0.1.0-alpha.5\mods' --check docs/Pack-inventory.md
```
