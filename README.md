# World Preview Prime for Minecraft 26.3 Fabric

**由 OvOSSK 独立发布的社区模组。属于非官方 Minecraft 产品，未经 Mojang 或 Microsoft 批准，与两家公司无关联。**

问题反馈请使用 [GitHub Issues](https://github.com/OvOSSK/world-preview-prime/issues)。

这是面向 Minecraft 26.3 Fabric 的社区移植版，基于 [World Preview Prime 的 26.1 分支](https://github.com/Apollounknowndev/world-preview-prime/tree/4ab901c)。它可以在「创建世界」界面或单人游戏暂停菜单里预览种子的生物群系、结构、高度图和 Y 层截面。

## 安装与操作

使用 Minecraft 26.3、Java 25、Fabric Loader 0.20.1 或更高版本，以及适用于 26.3 的 Fabric API。将构建出的模组 JAR 放进实例的 `mods` 目录，每个实例只保留一份 World Preview。

- 用地图下方的滑块直接选 Y 层，或在地图上滚动鼠标滚轮。高度图显示地表高度，查看指定 Y 层的地形时可切换到截面图。
- 展开地图模式选择后可切换生物群系、高度图和截面。「设置 → 分辨率」控制缩放和区块采样密度。
- 游戏语言设为简体中文时，预览、设置、原版结构和内置配色均使用简体中文。

## 从源码构建

用 Java 25 运行 Gradle Wrapper。

```sh
./gradlew buildAndCollect
```

Windows PowerShell 使用 `.\gradlew.bat buildAndCollect`。模组 JAR 和源码 JAR 位于 `build/libs/2.0.1/`。

## 来源与许可

- 原项目由 Caeruleus Draconis 创建，Prime 由 Apollo 维护，并保留原项目和 Prime 贡献者署名。[World Preview](https://github.com/caeruleusDraconis/world-preview) · [World Preview Prime](https://github.com/Apollounknowndev/world-preview-prime)
- 数据格式参考原项目文档，另参考 TKFT 的 TerraFirmaCraft 分支。此移植版的测试范围为原版世界生成和 Fabric API。[DataFormats.md](https://github.com/caeruleusDraconis/world-preview/blob/1.20/DataFormats.md) · [World Preview TFC](https://github.com/TKFT/World-Preview-TFC)
- 依照上游的 [Apache License 2.0](LICENSE) 分发，来源和变更标记见 [NOTICE](NOTICE) 和 [移植记录](CHANGELOG.md)。

移植范围和体验目标由 OvOSSK 提出，代码适配、翻译、构建验证及发布整理由 OpenAI Codex 辅助完成。
