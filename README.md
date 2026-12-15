<p align="center">
  <img src="./AppScope/resources/base/media/app_icon.svg" width="88" height="88" alt="轻聊图标">
</p>

<h1 align="center">轻聊 · ChatGPTHarmony</h1>

<p align="center">一个用 ArkTS 和 ArkUI 编写的非官方 ChatGPT 客户端，适用于 HarmonyOS 5.0 及以上的手机和平板。</p>

<p align="center">
  <a href="./docs/installation.md">编译与安装</a> ·
  <a href="./docs/usage.md">使用指南</a> ·
  <a href="./docs/privacy.md">隐私与数据</a> ·
  <a href="./CONTRIBUTING.md">参与开发</a> ·
  <a href="./LICENSE">MIT 许可</a>
</p>

轻聊使用系统浏览器完成 OpenAI 授权，在原生界面中聊天。应用通过设备直接连接 OpenAI，无需 Google Play 服务、个人 API Key 或自建中转服务器。

> **使用前请确认** 你的账号、工作区和所在地区支持相应服务。请求可能消耗你授权的 ChatGPT 套餐额度或点数。轻聊独立开发，与 OpenAI 无隶属关系。详见 [OpenAI 套餐授权说明](https://developers.openai.com/siwc/token-sharing-open-source)和[支持地区](https://help.openai.com/en/articles/7947663-chatgpt-supported-countries)。

## 功能

| 功能 | 说明 |
| --- | --- |
| 流式对话 | 选择账号可用的模型，按模型记住思考等级，支持中途停止 |
| 思考摘要 | 展示服务返回的公开摘要和首字用时，支持展开、收起和关闭 |
| 图片与文件 | 拍照、选择相册图片或上传文档，发送前可检查和移除附件 |
| 技术内容阅读 | 排版 Markdown、代码、表格和常见数学公式，可横向滚动和复制原文 |
| 上下文与用量 | 估算文本 token 数，提示省略的历史轮次，展示服务返回的用量 |
| 本机记录 | 使用加密数据库保存对话，支持切换、删除历史和深色模式 |

## 快速开始

1. 克隆仓库或下载源码 ZIP 并解压。用 [DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/) 打开包含 `AppScope/` 和 `entry/` 的根目录。
2. 准备支持 API 18 的 HarmonyOS SDK。连接自己的设备，配置个人调试签名，然后运行 `entry`。详见[真机安装步骤](./docs/installation.md)。
3. 在手机上打开「轻聊原生版」，点击 **Continue with ChatGPT**。在 OpenAI 授权页确认账号和权限，完成后返回轻聊。

调试签名与设备绑定。仓库只提供源码，不含可供任意设备直接安装的 HAP、开发者证书或账号数据。轻聊使用本机对话记录，无法同步 ChatGPT 官网历史。

## 项目结构

```text
AppScope/                   应用标识、版本和图标
entry/src/main/
├── ets/
│   ├── entryability/       应用入口
│   ├── pages/              聊天、登录和设置界面
│   ├── services/           授权、协议、网络请求和本机存储
│   ├── attachments/        拍照、文件选择和格式处理
│   └── render/             Markdown、公式排版和回复组件
├── resources/              主题、图标和页面路由
└── module.json5            模块与权限声明
hvigor/                     构建工具配置
tests/                      Node.js 离线测试
docs/                       安装、使用及隐私说明
```

## 离线验证

使用 Node.js 24 在仓库根目录执行以下命令。测试使用模拟服务，无需手机、登录或真实密钥。

```sh
node --test tests/*.test.mjs
```

完整的编译和真机验收方法见[贡献指南](./CONTRIBUTING.md)。

## 许可

本项目的代码采用 [MIT 许可证](./LICENSE)。使用 OpenAI 服务还需遵守相应的服务条款。
