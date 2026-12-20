# Create 附属兼容记录

本文记录 LayerPort 对 Create 6.0.8、6.0.10 及真实附属模组的黑盒复测。测试使用独立世界和原始发行 JAR，机器结果来自游戏方块实体、区块文件和客户端画面。

## Create Crafts & Additions

[Create Crafts & Additions 1.3.3](observations/crafts-20-upgrade.json) 在 1.21.1 LayerPort 世界中实际加载。[客户端试验](observations/crafts-20-jei.json)核对了轧制、充电和燃烧三类共五个 JEI 页面的槽位。[燃烧室和搅拌器试验](observations/burner-20-upgrade.json)分别泵入 1,000 mB 岩浆和生物乙醇，两次均产出两根黄铜锭。水路没有把水错误地当燃料。存档重启后再次投料，产量和剩余液体保持一致。

[Power Loader 2.0.3 的区块测试](observations/power-20-upgrade.json)和[原生 Forge 对照](observations/power-20-native.json)都撤销手动强加载后，核对安山与黄铜加载器的 1 个和 25 个区块票、远端漏斗、重启、断轴、恢复和拆除。混装测试还加入 CC:Tweaked 和三款旧版附属。错误配方保留全部 20 件原料，并且掉落实体也逐项比较。

## Connected 和 Dye Depot

[Create Connected 1.3.4 的六包组合](observations/connected-21-full.json)与[原生 NeoForge 对照](observations/connected-21-full-native.json)各启动两次，实测离心离合器、反相离合器、换向器、动能电池、压床和 16 种染色催化剂。缺少 Dye Depot 或 Moonlight、Supplementaries 依赖时，LayerPort 和原生环境都保留真实缺失记录，没有把组合标记为可用。

旧版 Connected 1.2.4 的 Access Transformer 目标在 1.21.1 已重构。相关版本仍记录为待核查，测试不会通过删除版本限制来掩盖功能差异。

## 列车区块票与客户端重进

[Power Loader 2.0.3 的真实车厢测试](observations/power-20-motion.json)和[2.0.5 的真实车厢测试](observations/power-21-motion.json)在 Create 6.0.10 的轨道图上组装四方块车体。车体包含小转向架、控制器、黏液块和黄铜区块加载器。车站进站时，车站与车厢各保存 9 张票。车厢离站后独占票据，移动 80 格，跨重启把铜锭送入远端箱子，回程重新进站，再撤站和拆车。拆车后的 create_tracks.dat 没有遗留列车、车站或票据。

[四款旧版 Forge 附属的客户端复测](observations/power-20-mixed-gui.json)打开 10 条 JEI 配方，实际压出铁板，检查加载器的 3×3 图标 Mesh，并把传输器频道从 0 改为 3。退回标题后再次打开同一演示世界，频道仍为 3，JEI 编解码器重新建立。首轮由于关服保存和界面计时共用 75 秒而失败，已保留[失败记录](observations/power-20-mixed-gui-before.json)。第二轮把保存阶段单独延长到 180 秒，两次退出完整完成，保存耗时约 4.5 秒和 1.6 秒。

## 已知范围

这些记录覆盖 1.21.1 NeoForge、1.20.1 Forge 附属的实际机器和存档行为。没有据此声明 Fabric、26.4、多人服务器或所有旧版本模组都兼容。每份记录都包含原始模组哈希、Java 版本、启动日志、存档摘要和限制说明。

## 重现

在项目根目录执行，命令使用全新的测试目录。

```powershell
python tests/matrix.py run power-20-upgrade power-20-mixed power-20-packets power-20-grid --lab .build/power --accept-eula
python tests/matrix.py run power-20-motion --lab .build/motion --accept-eula
python tests/matrix.py run power-21-motion --lab .build/motion21 --accept-eula
python tests/gui.py --case power-20-mixed-client --machine --rejoin --lab .build/power-client --timeout 920
```

游戏、模组、玩家数据和测试世界不随加载器分发。
