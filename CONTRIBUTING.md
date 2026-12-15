# 参与开发

感谢你改进轻聊。项目使用 ArkTS 和 ArkUI，依赖 HarmonyOS SDK 提供的系统能力。当前没有第三方运行时依赖。

## 开始修改

按照[安装指南](docs/installation.md)打开项目。应用入口在 [EntryAbility.ets](entry/src/main/ets/entryability/EntryAbility.ets)，主页面在 [Index.ets](entry/src/main/ets/pages/Index.ets)。请保留 DevEco Studio 约定的工程根目录和模块路径。

| 想修改的内容 | 源码位置 | 相关测试 |
| --- | --- | --- |
| 授权、令牌、回环回调 | [services](entry/src/main/ets/services/) 下的 OAuth、Loopback 和 protocol | native、flow |
| 请求、模型、上下文与摘要 | [protocol.ts](entry/src/main/ets/services/protocol.ts)、[Transport.ets](entry/src/main/ets/services/Transport.ets) | native、summary、flow、render |
| 本机数据 | [Local.ets](entry/src/main/ets/services/Local.ets) | 真机验证保存、重启恢复、删除与退出 |
| 拍照、图片和文档 | [attachments](entry/src/main/ets/attachments/) | composer |
| 回复、Markdown 和数学公式 | [render](entry/src/main/ets/render/) | render、math |
| 页面、图标与主题 | [pages](entry/src/main/ets/pages/)、[resources](entry/src/main/resources/) | 真机验证浅色与深色模式 |

## 测试与构建

使用 Node.js 24 执行离线测试，无需安装 npm 包。

```sh
node --test tests/*.test.mjs
```

测试直接导入纯 TypeScript 模块。涉及鸿蒙系统调用的测试通过内存替身模拟浏览器、网络、文件、相机、密码学和套接字接口。GitHub Actions 只运行离线检查，不能代替 ArkTS 编译或真机验收。

在 DevEco Studio 中构建或使用已配置的华为命令行工具。

```sh
hvigorw --mode module -p module=entry@default -p product=default -p buildMode=debug assembleHap --no-daemon
```

本机构建输出位于 `entry/build/default/outputs/default/`。如涉及界面或系统能力，请按改动范围在真机检查登录、连续问答、停止生成、附件、历史恢复和退出等操作。

## 提交前

1. 添加能复现问题的脱敏测试用例，说明预期行为与验证结果。
2. 运行测试和 `git diff --check`，确认目录调整后模块导入与文档链接仍有效。
3. 用 `git status --short` 和 `git diff --cached` 检查准备提交的文件。特别检查已跟踪的 `build-profile.json5`，其中应只引用签名配置名称。不要提交个人签名材料、本机路径、授权凭据、安装包或设备数据。
4. 提交 Issue 或 PR 时请说明系统与工具版本。截图、错误信息和日志应先移除账号、设备标识、回调地址、令牌和私人对话。请勿在公开 Issue 中粘贴敏感信息。

公开提交前可在 GitHub 邮箱设置中确认是否希望公开提交邮箱。项目使用 [MIT 许可证](LICENSE)。
