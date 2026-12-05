# 移植记录

## 2.0.1 · Minecraft 26.3 Fabric

从 World Preview Prime 的 `26.1` 分支提交 [`4ab901c`](https://github.com/Apollounknowndev/world-preview-prime/commit/4ab901c) 移植，由 OpenAI Codex 辅助实施。完整文件差异保存在 Git 历史中。

- 更新 Gradle、Loom、Stonecutter 的构建目标和 Fabric 模组元数据，适配 Minecraft 26.3 的界面、数据加载、注册表及世界生成 API。
- 补齐 26.3 原版新增群系颜色和结构标记，兼容原有数据包的群系和结构映射。
- 添加 Y 层滑块并修正地图滚轮输入。在地表附近打开预览，保存并恢复缩放和 Y 层。
- 在后台初始化生成器和读写缓存，优先生成地图中央。地图按所选模式采样高度或截面，生物群系和结构使用工作线程采样。
- 打开设置时保留当前采样。未修改采样或配色配置时，从设置返回会继续显示当前地图。
- 补齐英文和简体中文界面文本，并本地化原版结构、维度和配色。模组和数据包可继续使用自定义名称。

### 验证

- Java 25 下通过 `buildAndCollect`。
- 在独立的 Minecraft 26.3、Fabric Loader 0.20.1 和 Fabric API 0.168.0+26.3 客户端验证创建世界页签、单人游戏暂停菜单、四线程采样、后台缓存、Y 层操作和设置返回。
- 对照 `en_us` 和 `zh_cn` 的语言键及格式参数。
