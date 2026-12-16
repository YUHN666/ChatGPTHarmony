<p align="center">
  <img src="./AppScope/resources/base/media/app_icon.svg" width="88" height="88" alt="轻聊图标">
</p>

<h1 align="center">轻聊 · ChatGPTHarmony</h1>

<p align="center">面向鸿蒙手机和平板的非官方 ChatGPT 客户端，提供鸿蒙 4 兼容版（APK）和鸿蒙原生版（HAP）。</p>

<p align="center">
  <a href="https://github.com/YUHN666/ChatGPTHarmony/releases">下载与版本记录</a> ·
  <a href="./android/README.md">鸿蒙 4 兼容版指南</a> ·
  <a href="./docs/installation.md">鸿蒙原生版安装指南</a> ·
  <a href="#登录与报错排查">登录与报错排查</a> ·
  <a href="./CONTRIBUTING.md">参与开发</a> ·
  <a href="./LICENSE">MIT 许可</a>
</p>

使用自己的 ChatGPT 账号在系统浏览器中授权，返回轻聊即可在原生界面中聊天。设备直接连接 OpenAI，无需 Google Play 服务、个人 API Key 或自建中转服务器。

> [!IMPORTANT]
> **聊天需要 ChatGPT 账号、套餐使用授权和可用额度。** 请在 OpenAI 授权页同意轻聊使用你的 ChatGPT 套餐额度。如果只登录而未授权，或账号没有可用模型或额度，轻聊无法生成回复。
>
> **免费账号可以先尝试授权。** [OpenAI 的账号与套餐说明](https://help.openai.com/en/articles/20001542-using-your-chatgpt-plan-in-other-apps-and-sites)指出，受支持的开源工具向所有 ChatGPT 用户开放。轻聊不额外提供额度，实际可用性取决于账号权限、可用模型和剩余额度。推荐使用已有的 ChatGPT Plus 或 Pro 账号。部分免费账号登录时遇到 [HTTP 400](#登录与报错排查)，问题仍在排查。

## 选择安装包

| 版本 | 适用设备 | 安装方式 |
| --- | --- | --- |
| **鸿蒙 4 兼容版 v2.9.5 · APK** | 支持 64 位 APK 的 HarmonyOS 4.x 手机和平板，或已具备相应兼容环境的 HarmonyOS 5 及以上设备 | 在 [Releases](https://github.com/YUHN666/ChatGPTHarmony/releases) 的 **Assets** 中选择已签名的 `.apk`，用系统文件管理器打开 |
| **鸿蒙原生版 v2.3.0 · HAP** | HarmonyOS 5.0 及以上的手机和平板 | 未签名的 `.hap` 无法直接安装。可按[真机安装步骤](./docs/installation.md)用 DevEco Studio 配置个人调试签名并运行 |

想在手机和平板之间同步聊天，或使用联网搜索、Excel 和 Python，请选择 **鸿蒙 4 兼容版（APK）**。HarmonyOS 5 及以上设备如果已有支持 64 位 APK 的兼容环境，也可以尝试这个版本。浏览器授权回调、文件选择和 Python 隔离进程能否正常工作取决于兼容环境。

**升级前请保留旧应用。** 同一签名的 APK 可直接覆盖更新。建议先在「聊天同步」导出加密备份，卸载或清除应用数据会丢失本机聊天。APK 与 HAP 的记录相互独立，两个版本都不会自动导入 ChatGPT 官网历史。

## 登录与报错排查

**登录时出现 HTTP 400**

目前测试中有免费账号遇到 HTTP 400，也有 Plus 账号能正常登录。v2.9.5 未修改授权流程。仅凭状态码无法确定是否与套餐有关，升级套餐也不保证能解决问题。

### 浏览器授权后仍停在登录页

1. 关闭旧授权页面，回到轻聊重新发起一次登录。请勿刷新旧回调页、重复使用授权链接或换设备完成授权。
2. 在 OpenAI 授权页确认登录的是预期账号。如有多个工作区，先选择个人工作区。查看是否有允许轻聊使用 ChatGPT 套餐额度的选项，并按页面提示确认授权。
3. 保持轻聊运行。浏览器显示「已收到授权回调」后切回轻聊，等待身份验证。收到回调只说明浏览器已把授权结果交回应用，后续验证仍可能失败。
4. 如果 HAP 版仍报错，且设备支持 64 位 APK，可用同一账号在鸿蒙 4 兼容版 v2.9.5（APK）对照测试。无需卸载原版，两个版本的聊天记录相互独立。换版本不保证解决授权问题。

### 根据报错阶段继续排查

| 何时出现 | 建议操作 |
| --- | --- |
| 登录时提示「尚未授权使用 ChatGPT 套餐」或「无可用模型」 | 检查账号和工作区是否正确、是否允许使用套餐。能登录 ChatGPT 网页不代表已授权轻聊 |
| 进入聊天后，发送消息才报 HTTP 400 | 新建对话，使用默认思考等级，关闭思考摘要和联网搜索（如有），不添加附件，先发一条简短文字。成功后逐项恢复设置，找出触发条件 |
| HTTP 403 或提示账号不符合资格 | 核对[服务支持地区](https://help.openai.com/en/articles/7947663-chatgpt-supported-countries)、工作区权限及套餐资格。若明确提示无资格，请停止重复授权 |
| HTTP 429 或提示达到限制 | 暂停发送，在 [ChatGPT 用量设置](https://chatgpt.com/settings/usage)检查套餐和应用限额。单个应用达到限制时，账号仍可能有剩余额度 |

状态码只能帮助缩小范围，具体原因还需结合服务返回的错误代码。参见 [OpenAI 错误与恢复指南](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery)。

**仍有问题？** 请在 [GitHub Issues](https://github.com/YUHN666/ChatGPTHarmony/issues) 提供设备型号、系统版本、轻聊版本（HAP 或 APK）、套餐类型（如 Free 或 Plus）、出错步骤、是否看到套餐授权选项和「已收到授权回调」、脱敏后的错误提示。请勿公开邮箱、授权或回调链接、验证码、令牌、聊天内容或完整日志。

## 鸿蒙 4 兼容版功能

### v2.9.5 界面和交互更新

- **查找对话**　手机点左上角菜单，按标题搜索历史对话。宽屏平板常驻显示侧栏。右上角的书写图标可新建对话。
- **切换选项**　点顶部模型名切换模型，点地球或灯泡调整联网模式和思考等级。切换时保留阅读位置、已展开的思考摘要和草稿。
- **阅读长回复**　向上翻阅可暂停自动跟随，点向下箭头回到最新消息。短表格铺满正文区域，宽表格可左右滑动。
- **管理附件**　点「＋」打开附件与工具，点附件右侧的「×」单独移除。点底部圆环查看上下文用量。
- **自定义动画**　侧栏、菜单和工具面板保留开合动画，收起时聊天区不再因窗口遮罩而突然变亮。若看不到动画，点侧栏顶部的半圆图标，进入「外观与动画 → 动画设置」，试播并选择「兼容动画」。宽屏平板的半圆图标位于聊天区左上角。

### v2.8.0 新增本地 Python 运行器

点 **「＋ → Python 运行器 → 示例 → 运行 Python」**，可以试算四个数字的平均值和最大值。也可以点回答里 Python 代码块上的「运行」，检查或编辑代码，再手动启动。运行器支持预填标准输入、查看报错和耗时、随时停止，并可保存 `.py` 源码或 `.txt` 输出。

运行器内置 CPython 3.14.11 和部分标准库，每次在独立进程中运行，最长 12 秒。执行时不会自动把代码、输入或结果发给模型。仅运行你检查过的代码。暂不支持联网、读写用户文件、安装第三方包或使用 NumPy、pandas 等库。详见[运行示例与限制](./android/README.md#在本机运行-python)。

| 功能 | 入口与用途 |
| --- | --- |
| [联网搜索与网页读取](./android/README.md#联网搜索与网页读取) | 点地球图标选择关闭、自动或始终联网，查看回答引用。点「＋ → 读取网页」可预览公开网页，再决定是否发送 |
| [Excel 与图表](./android/README.md#表格绘图与文件导出) | 导入 XLSX、XLSM、CSV、TSV，切换工作表、查看统计结果，绘制折线图、柱状图、散点图或饼图并保存 PNG |
| 文件导出 | 在回答下方导出 Word、PDF、Markdown 或 TXT，也可把表格保存为 XLSX 或 CSV |
| [聊天同步](./android/README.md#聊天同步) | 默认关闭。可用坚果云 WebDAV 或可读写的云盘文件夹同步，也可以手动导入、导出加密记录 |
| [外观与窗口](./android/README.md#外观与窗口) | 跟随系统或选择浅色、深色、深夜模式，宽屏平板可同时查看对话侧栏和聊天内容 |

## 两个版本都支持

| 功能 | 说明 |
| --- | --- |
| 流式对话 | 选择账号可用的模型，按模型记住思考等级，支持中途停止 |
| 思考摘要 | 展示服务返回的公开摘要和首字用时，支持展开、收起和关闭 |
| 图片与文件 | 拍照、选择相册图片或上传文档，发送前可检查和移除附件 |
| 技术内容阅读 | 排版 Markdown、代码、表格和常见数学公式，可横向滚动和复制原文 |
| 上下文与用量 | 估算文本 token 数，提示省略的历史轮次，展示服务返回的用量 |
| 本机记录 | 加密保存对话，支持切换和删除历史记录 |

## 登录与隐私

1. 在 APK 版选择「使用 ChatGPT 登录」，在 HAP 版选择「Continue with ChatGPT」。在系统浏览器中确认账号和授权范围，完成后返回轻聊。请勿分享授权链接或登录令牌。
2. 选择账号可用的模型，输入问题或添加附件。发送前请检查附件和网页预览，尤其是工作表中的个人信息。
3. 了解各版本的数据处理方式，参阅 [APK 数据和功能边界](./android/README.md#数据和功能边界)、[HAP 使用指南](./docs/usage.md)和 [HAP 隐私说明](./docs/privacy.md)。

轻聊独立开发，与 OpenAI 无隶属关系。服务可用性取决于账号、工作区、模型权限和所在地区。提问和搜索可能消耗套餐额度或点数。详见 [OpenAI 套餐授权说明](https://developers.openai.com/siwc/token-sharing-open-source)和[支持地区](https://help.openai.com/en/articles/7947663-chatgpt-supported-countries)。

## 项目结构

```text
android/                    鸿蒙 4 兼容版（APK，Java）
├── app/src/main/           原生界面、对话、同步、网页与办公工具
├── python/                 Python 运行脚本和 JNI 接口
├── prepare_python.py       校验并打包 CPython 运行库
├── build.ps1               Windows 构建脚本
└── tests/                  APK 离线测试
AppScope/                   鸿蒙原生版应用标识、版本和图标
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
docs/                       鸿蒙原生版安装、使用及隐私说明
```

## 开发与验证

**鸿蒙 4 兼容版**　用 Android Studio 打开 `android/`，或在 Windows 上运行 `android/build.ps1`。构建依赖、签名方法和离线测试命令见 [APK 开发说明](./android/README.md#开发)。桌面测试可检查 APK 内容和 Python 脚本，设备上的隔离服务、停止和超时行为仍需真机验证。

**鸿蒙原生版**　用 [DevEco Studio](https://developer.huawei.com/consumer/cn/deveco-studio/) 打开仓库根目录，准备支持 API 18 的 HarmonyOS SDK。使用 Node.js 24 在根目录运行离线测试，无需登录或真实密钥。

```sh
node --test tests/*.test.mjs
```

鸿蒙原生版的编译和真机验收方法见[贡献指南](./CONTRIBUTING.md)。

## 许可

轻聊源码采用 [MIT 许可证](./LICENSE)。APK 内置的 CPython 及其组件保留各自的许可声明，见安装包内的 `assets/PYTHON-LICENSE.txt`。使用 OpenAI 服务还需遵守相应的服务条款。
