# 编译、安装与登录

[返回首页](../README.md) · [使用指南](usage.md) · [隐私与数据](privacy.md)

## 准备环境

- 一台安装了 [DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/) 的电脑，以及支持目标 API 18 的 HarmonyOS SDK。
- HarmonyOS 5.0 及以上的手机或平板。项目使用 Stage 模型，最低兼容 API 12。
- 用于真机调试签名的华为开发者账号。聊天时另外使用自己的 OpenAI 账号授权。

## 运行到真机

1. 在 GitHub 仓库页面选择 **Code → Download ZIP** 并解压，或使用 Git 克隆仓库。用 DevEco Studio 的 **Open** 打开含 `AppScope`、`entry` 和 `build-profile.json5` 的项目根目录，等待同步完成。
2. 在设备上开启开发者模式和 USB 调试。连接数据线，确认调试授权，在 IDE 的设备列表中选中自己的设备。
3. 打开 **File → Project Structure → Project → Signing Configs**，选择 **default** 并登录自己的华为开发者账号。启用 **Automatically generate signature**。若界面提供 **Support HarmonyOS**，也勾选该项。参见[华为自动签名说明](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/ide-signing-auto/)。
4. 如果提示包名被占用，请将 [AppScope/app.json5](../AppScope/app.json5) 中的 `bundleName` 改为个人唯一包名，再配置签名。更换包名会创建独立应用，已有本机记录不会自动迁移。
5. 选择 **entry → Run ▶**。安装后设备桌面显示「轻聊原生版」。更新时保持包名和签名一致，选择覆盖安装，避免先卸载导致记录丢失。

## 首次登录

1. 在轻聊中点 **Continue with ChatGPT**。系统浏览器会打开授权页，在输入账号信息之前确认 OpenAI 授权页域名为 `auth.openai.com`。可使用原有登录方式，例如 Google。
2. 选择自己的账号与工作区，阅读应用名称、权限和额度说明后再确认授权。
3. 浏览器返回手机上的 `127.0.0.1` 回调页并显示已收到回调时，切回轻聊，等待验证和模型列表加载。不要把完整回调地址发给他人。

## 常见问题

| 现象 | 如何处理 |
| --- | --- |
| 安装报错 `9568320` 或 `no signature file` | 检查调试签名并重新构建。文件名含 `unsigned` 的 HAP 无法直接安装。 |
| 提示签名来源不受信任 | 检查调试 Profile 是否包含当前设备。新设备需要重新签名。参见[华为真机调试说明](https://developer.huawei.com/consumer/cn/doc/app/agc-help-debug-overview-0000001955332054/)。 |
| 浏览器停在本机回调页或授权超时 | 在四分钟内完成授权，确保在同一手机上使用系统浏览器。如果应用在后台被冻结，可分屏打开轻聊与浏览器后重试。 |
| 身份验证失败 | 核对设备日期、时间和网络后重新授权。客户端会拒绝无法验证的凭据。 |
| 授权无资格或无可用模型 | 核对个人工作区、套餐和应用权限。网页登录成功不保证可用套餐授权。 |
| 401 或登录过期 | 重新授权原来的账号。 |
| 403 或地区不支持 | 核对[支持地区](https://help.openai.com/en/articles/7947663-chatgpt-supported-countries)和工作区权限。 |
| 429 或达到限额 | 点击 **管理用量**，核对可用额度和应用限额。 |
| 503 或断流 | 应用会恢复本次问题，稍后可手动重试。 |
| 退出时未确认远程撤销 | 可在 ChatGPT 设置中检查并断开应用授权。 |

需要排查时请仅提供脱敏后的错误码、系统版本和复现步骤。不要上传个人证书、令牌、授权链接或聊天数据库。
