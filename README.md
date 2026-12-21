# DeepMilk

**如果你喜欢DeepMilk，请不要忘记点亮star⭐！这是对我们最大的肯定😊！**

源码版本：1.2.3 · 版本代码：27

**该项目完成过程中大量使用AI，当前Readme也为AI生成，预计近期进行人工整理。**

DeepMilk 是一款 Android AI 聊天应用，支持流式对话、深度思考、联网搜索和富文本回复。

## 功能

- 对话：多轮聊天、消息编辑、重新生成、回复版本切换、停止与继续生成。
- 回复：Markdown、公式、表格、代码高亮、Mermaid 图表、文本选择和复制。
- 搜索：联网搜索、链接阅读、来源引用和来源详情。
- 会话：历史搜索、置顶、多选、会话记忆、上下文压缩和导入导出。
- 附件：图片、文档、拍照、预览、裁剪和标记。
- 语音：按住说话、转写、朗读和音色选择。
- 界面：浅色、深色、中英文、字号、思考过程和个性化设置。

## 使用

1. 打开侧边栏底部的设置入口。
2. 在「调用管理」中配置 API Key 和所需接口，默认 API 地址为 `https://api.deepseek.com`。
3. 创建会话，输入消息；通过输入区的按钮切换思考、搜索或添加附件。

「调用管理」提供聊天、图片、文档、语音和搜索等功能的接口设置，以及请求体、响应字段和提示词配置。

在「设置 → 思考过程」中选择自动折叠、始终折叠或始终展开。默认在正式回答开始时自动折叠。点击单条回复的思考标题可以临时展开或收起，不会改变全局设置。

## 项目结构

```text
app/
  src/main/java/studio/deepsink/study/      Android 应用逻辑
  src/main/java/com/amrdeveloper/codeview/ JSON 编辑控件
  src/main/assets/chat-renderer/           离线回复渲染资源
  src/main/assets/i18n/                    界面翻译
  src/main/assets/licenses/                第三方许可证
  src/main/res/                           图标、布局和主题
  src/test/                               Java 单元测试
renderer/
  index.tsx                               渲染入口与原生通信
  horizontalScroll.ts                     横向滚动提示
  selection.ts / selectors.ts             文本选择与 DOM 选择器
  adapters/                               主题、剪贴板和滚动适配
  upstream/                               富文本组件与解析服务
  test/                                   渲染测试
  build.mjs                               渲染资源构建脚本
gradle/wrapper/                           Gradle Wrapper
README.md                                项目说明
LICENSE                                  MIT 许可证
```

## 模块职责

| 功能 | 主要文件 |
| --- | --- |
| 页面与导航 | MainActivity、ChatPage、SettingsPage |
| 会话数据与导入导出 | ChatStore、HistoryStorage、HistoryArchive |
| API 请求与配置 | DeepSeekClient、DeepSeekHttp、AdvancedApi |
| 回复渲染与缓存 | ChatMarkdown、NativeMarkdown、NativeReplyLayout、ReplyArtwork、ChatRichText、ReplyRenderCache |
| 附件与相机 | AttachmentPanel、NativePhotoCamera、CameraReviewActivity、PhotoPreviewDialog |
| 录音、转写与朗读 | VoiceCapture、VoiceDraftStore、DeepSeekSpeech、ReplySpeech |
| 账户、翻译与外观 | ProfileStore、AppLanguage、Ui |

## 构建

环境：JDK 17、Android SDK Platform 35、Build Tools 35.0.0。项目使用 Gradle 8.11.1 和 Android Gradle Plugin 8.9.1，最低支持 Android 7.0。

在项目根目录的 `local.properties` 中填写 SDK 路径：

```properties
sdk.dir=C:/Android/Sdk
```

Windows：

```powershell
.\gradlew.bat --no-daemon --max-workers=1 :app:assembleRelease
```

macOS / Linux：

```sh
bash ./gradlew --no-daemon --max-workers=1 :app:assembleRelease
```

APK 输出到 `app/build/outputs/apk/release/app-release.apk`。

### 修改回复渲染器

普通文字、列表、表格、代码块和公式优先使用 Android 原生排版。包含 Mermaid、HTML 等内容的回复可交给 WebView 渲染。修改 WebView 渲染器时，使用 Node.js 20+ 在项目根目录执行以下命令。

```sh
cd renderer
npm ci
npm run build
cd ..
```

生成的资源位于 `app/src/main/assets/chat-renderer/`，Android 构建直接使用这些资源。`renderer/index.tsx` 通过本地 WebView 与原生页面交换内容、高度、选区和来源数据。

### 运行检查

```powershell
.\gradlew.bat --no-daemon --max-workers=1 :app:testReleaseUnitTest :app:lintRelease
npm --prefix renderer test
```

## 界面翻译与数据

`app/src/main/assets/i18n/en.json` 以简体中文文案为键、英文为值。添加界面文案时，在字典中补充翻译，并通过 `AppLanguage.text` 显示。

聊天记录和设置保存在应用私有目录，API Key 使用 Android Keystore 加密保存。会话导入导出位于「设置 → 数据管理」。

## 开源项目与许可

DeepMilk 使用 MIT 许可证，见 [LICENSE](LICENSE)。

回复渲染使用 [chat-demo](https://github.com/deepseek-ai/chat-demo)、React、KaTeX、Prism 和 Mermaid；编辑功能使用 [CodeView](https://github.com/AmrDeveloper/CodeView)，原生排版使用 Markwon、CommonMark、Prism4j 和 JLatexMath Android。第三方许可证位于 `app/src/main/assets/licenses/`。

感谢 DeepSeek 和相关开源项目的贡献者。

## 检查更新

应用从 [ZnPlus666/DeepMilk](https://github.com/ZnPlus666/DeepMilk) 的正式发布中检查更新。已发布的安装包见 [GitHub Releases](https://github.com/ZnPlus666/DeepMilk/releases/latest)。

## 赞助支持

如果 DeepMilk 对你有帮助，欢迎给作者补个🥚，补充一点蛋白质。

- 点亮 Star ⭐
- 推荐给朋友
- [微信赞赏码](sponsor/wechat.png)
