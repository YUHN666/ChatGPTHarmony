# 隐私与数据流向

[返回首页](../README.md) · [安装与登录](installation.md) · [使用指南](usage.md)

轻聊是独立的原生客户端。应用直接连接 OpenAI，项目没有部署用于转发消息的服务器。当前的[模块配置](../entry/src/main/module.json5)只声明联网权限。

## 哪些数据会离开设备

| 操作 | 数据流向 |
| --- | --- |
| 登录或重新授权 | 系统浏览器打开 OpenAI 授权页。授权结果通过本机回环地址交回应用，随后向 OpenAI 换取并验证凭据。 |
| 获取模型和发送问题 | 通过 `api.openai.com` 查询当前账号的模型，发送本次问题、选中的附件和需要的对话历史。 |
| 查看套餐 | 点击 **管理用量** 时通过浏览器打开 ChatGPT 设置页面。 |
| 草稿与本机排版 | 应用在本机估算上下文、排版 Markdown 和公式。不会为了估算或排版单独上传草稿，也不会自动抓取回复中的链接。 |

每次发送最多带入最近 **20 轮完整对话**，按问题和历史合计 **48,000 个 UTF-16 代码单元**控制。历史附件原件、保存的思考摘要与首字用时不会自动重发。请求使用 `store: false` 和 `stream: true`，OpenAI 仍需接收和处理请求。服务端的数据处理以 [OpenAI 的隐私政策](https://openai.com/policies/privacy-policy/)为准。

## 本机存储与清理

- 应用使用[沙箱内的加密数据库](../entry/src/main/ets/services/Local.ets)保存账号标识、访问和刷新凭据、模型偏好、已完成的文字对话、文件名、摘要和用量信息。官网聊天历史、项目、记忆与轻聊本地会话相互独立。
- 文件和图片通过系统选择器或相机获取。应用会清理用于拍照的临时文件。本机聊天记录保留附件文件名，不保存附件原件。草稿和未完成的回答不持久保存。
- 可以在对话列表删除单条会话。关闭思考摘要会隐藏已有摘要。要删除已保存的摘要，可删除所属会话。
- 退出账号时，应用尝试撤销远程授权并清除本机登录凭据，保留账号名称、注册映射和历史记录。需要彻底清除本机数据时，可在系统设置中清除应用数据，此操作会删除本机记录。
- 主动复制的内容会写入本机剪贴板。分享截图和粘贴文本前请核对是否包含个人信息。

## 授权与用量

应用使用动态客户端注册、PKCE、state、nonce 和 RS256 验签。回调只监听本机回环地址，校验路径、Host、会话状态和客户端注册。授权完成、取消或超时后，回调服务会拒绝新的授权请求。

能否使用 ChatGPT 套餐取决于账号、所在地区、工作区和服务端授权。请在 [ChatGPT 设置](https://chatgpt.com/settings/usage) 中管理限额。轻聊不会在套餐请求失败后改用另行计费的 API Key。

协议参考：[授权与登录](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) · [模型与推理](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference) · [当前限制](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
