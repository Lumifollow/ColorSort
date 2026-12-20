# ColorSort

ColorOS 系统桌面抽屉分类的 LSPosed 模块，可管理分类与应用归属，保存并重启桌面后生效。需要 Android 12+ 与 LSPosed（libxposed API 102）。

## 功能

- 新建、编辑、删除分类；勾选应用归属，支持搜索应用、按分类筛选
- 设置中可开启：新安装应用默认进入「其他」、隐藏空分类
- 记忆当前抽屉分类顺序（只保留最新一份），重启桌面后沿用；可清除记忆或重新记忆
- 恢复默认前弹出确认窗，确认后清空自定义分类与抽屉顺序记忆
- 概览页显示 LSPosed 注入状态（含桌面与 Hook 版本）
- 底栏提供保存并重启桌面、新建分类
- 备份 / 恢复配置（包含已记忆的抽屉顺序）、查看当前 JSON 配置、导出调试日志

## 安装

1. 安装 Release 中的 APK。
2. 在 LSPosed 中启用模块，作用域勾选 `com.android.launcher`。
3. 重启桌面，打开一次桌面抽屉分类页。
4. 打开 ColorSort 调整配置，点击底栏保存按钮并确认重启。

## 构建

需要 Android SDK 与 JDK 21：

```bash
./gradlew :app:assembleDebug
```

## 致谢

- [ColorOSDrawerHook](https://github.com/Syssuc/ColorOSDrawerHook)（Syssuc）：Hook 契约与协议参考
- [COUI-Kit](https://github.com/ItosEO/COUI-Kit)（ItosEO）：界面组件库

本项目基于 GPL-3.0 发布，见 [LICENSE](LICENSE)。
