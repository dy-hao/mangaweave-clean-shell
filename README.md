# MangaWeave Clean Shell（喵漫·纯净壳）

## 项目定位

MangaWeave 是一个 Android 漫画阅读工具。`clean-shell` 是面向公开仓库的**无内容、无内置源、无自有服务端**分支：应用只提供规则解析、浏览、收藏、阅读与本地数据管理能力，不提供任何漫画、章节、图片、站点目录或规则订阅。

> **这是纯工具，不含任何源。** 首次安装后源列表为空。你需要自行准备并导入规则，且只能访问你有权访问的内容。

配套的规则创作与校验工具包：<https://github.com/dy-hao/mangaweave-rule-kit>

## 功能说明

- **源管理**：导入、编辑、启停、健康状态与最近使用时间；同一规则重复导入会复用既有条目。
- **浏览与搜索**：源内列表、最新更新、分类、站内搜索，以及跨源聚合搜索。
- **书架与历史**：多源副本、收藏、阅读进度、历史记录、按标题/作者过滤。
- **阅读器**：整页、双页、条漫三种模式；左右阅读方向；音量键翻页；前后章衔接；页面与图片本地缓存。
- **换源**：把作品迁移到另一个源并保留进度，支持撤销。
- **收藏更新检测**：纯本地运行，按用户已导入规则重新解析详情页，不依赖任何自有服务器。
- **数据管理**：源规则、书架、进度与历史可导出/导入 JSON 备份。
- **导入方式**：本地 JSON 文件、规则 URL、分享码、二维码、深链粘贴、原始 JSON，以及普通站点 URL 的启发式草稿。
- **不兼容 Tachiyomi/Mihon 扩展 APK**，也不提供规则市场或订阅。

## 目录结构

```text
mangaweave-src/
├── app/                    Android 应用（Compose UI、数据层、网络层）
├── source-rule/            规则解析与执行引擎（纯 JVM，可单测）
├── docs/
│   ├── SOURCE_RULE_FORMAT.md   规则格式、选择器、占位符说明
│   └── validation/             模拟器验证截图
├── fixture/                仅用于测试的虚构本地演示站
├── gradle/                 Gradle Wrapper
├── README.md
├── LICENSE                 GPL-3.0 全文
└── NOTICE                  第三方来源与“不含源”说明
```

`app/src/main/assets/` 下不存在任何内置源规则；`fixture/` 不会被打包进 APK。

## 快速开始

### 环境要求

- JDK 17 或更高版本（本次验证使用 JDK 21）；
- Android SDK Platform 35 / Build Tools 35；
- Gradle 8.9（仓库已包含 Wrapper）。

### 构建 Debug APK

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS / Linux：

```bash
./gradlew :app:assembleDebug
```

产物：

```text
app/build/outputs/apk/debug/app-debug.apk
```

本次交付的安装包为 debug 签名包，包名与版本：

```text
applicationId = app.mangaweave.clean
versionCode   = 11
versionName   = 1.0.9-clean
minSdk        = 26
targetSdk     = 35
```

`app.mangaweave.clean` 与个人自用版 `app.mangaweave` 不同，可同时安装，数据互不共享。正式公开发布前，请使用你自己的 release keystore 重新签名，不要复用任何个人签名或服务器配置。

### 运行测试

```powershell
.\gradlew.bat :source-rule:test :app:testDebugUnitTest
```

本次结果：**64 项测试全部通过，0 失败，0 跳过**（`source-rule` 58 项，`app` 6 项）。测试全部使用内存假 Fetcher、虚构 HTML 或 `127.0.0.1` fixture，不访问真实内容站点。

> 若项目位于包含非 ASCII 字符的 Windows 路径，个别 Gradle/JUnit 版本可能出现测试类 `ClassNotFoundException`。这是测试 worker 的路径问题；将源码复制到纯 ASCII 路径（例如 `C:\mw-clean-test`）后即可正常执行，APK 构建不受影响。

## 导入你自己的规则

首次启动后，可在以下位置进入导入页：

- 书架右上角 `+`；
- 书架空状态的「导入第一个源」；
- 发现页空状态的「导入源规则」；
- 设置 → 源管理 → 导入源规则。

支持：

1. 本地 UTF-8 JSON 文件；
2. 指向规则 JSON 的 HTTP(S) URL；
3. `MWR1:` 分享码；
4. 粘贴 `mangaweave://import?d=...` 或带 `d=` / `rule=` 参数的链接（当前需粘贴到导入框，未注册系统级 App Link）；
5. 二维码图片或相机扫码；
6. 直接粘贴规则 JSON；
7. 普通站点 URL：抓取首页后生成启发式草稿，由你检查和修改。

导入流程为「解析 → 预览字段与列表 → 保存并实际请求测试」。应用不会因为链接中带有 `d=` 就去下载额外的规则目录；分享码的内容就是规则 JSON 本身。

## 规则格式说明

规则是一份 UTF-8 JSON，描述「从哪里请求、如何选择字段」，不包含漫画内容。最小结构：

```json
{
  "schemaVersion": 1,
  "site": {
    "name": "我的源",
    "domain": "example.com",
    "indexUrl": "https://example.com/list-{page:1}.html",
    "indexRule": {
      "item":  { "selector": ".card" },
      "title": { "selector": ".title", "function": "text" },
      "cover": { "selector": "img", "function": "attr", "param": "data-src,src" },
      "url":   { "selector": "a.title", "function": "attr", "param": "href" }
    },
    "detailRule": {
      "title": { "selector": "h1", "function": "text" },
      "chapterRule": {
        "item":  { "selector": "#chapters li" },
        "title": { "selector": "a", "function": "text" },
        "url":   { "selector": "a", "function": "attr", "param": "href" }
      }
    },
    "galleryRule": {
      "item":  { "selector": "#reader img" },
      "image": { "selector": "this", "function": "attr", "param": "data-src,src" }
    }
  }
}
```

四段职责：

1. `indexRule`：列表页 → 作品条目（标题、封面、详情链接）；
2. `detailRule`：详情页 → 作品信息与 `chapterRule` 章节列表；
3. `galleryRule`：章节页 → 图片地址，章内多页时配置 `chapterPageUrl` / `nextPage` / `totalPages`；
4. `site`：名称、域名、入口、请求头、分类、搜索、镜像与扩展能力。

选择器对象支持 CSS / JSONPath、函数链、属性回退、正则替换与 URL 占位符。完整字段、函数、占位符、分类/搜索/镜像/WebView 写法与排查方法见：

- [docs/SOURCE_RULE_FORMAT.md](docs/SOURCE_RULE_FORMAT.md)
- 配套工具包 <https://github.com/dy-hao/mangaweave-rule-kit>（含离线校验脚本与虚构演示站）

## 纯净壳移除了什么

与个人自用版相比，本分支已从源码和资源中删除：

- `app/src/main/assets/builtin_sources/` 下全部生产源规则与清单；
- 启动时的内置源播种/升级逻辑；
- 远程 feed 拉取、定时同步、feed 地址及相关偏好；
- 代爬/更新服务器地址、访问 token 和对应请求接口；
- 收藏更新检测对服务端接口的依赖；更新检测只在本机按用户已导入规则重新解析详情页；
- 站点预设生成器、真实站点回归 fixture 与包含服务器地址的个人回归脚本；
- 指向个人服务器的硬编码。

数据库升级代码不再创建或写入 `builtin_*` / `feed_*` 元数据列。应用不连接任何 MangaWeave 自有服务器；网络请求只发往你导入的规则所指定的站点、规则 URL，以及系统已配置的代理。

个人自用版的完整状态保留在本地 `main` 分支。`clean-shell` 采用**无共同历史的 orphan 根提交**，避免公开 Git 历史中残留旧规则、服务器地址或 token；因此不要把 `main` 推送到公开远程。若必须公开历史，请先独立审计全部历史，而不是只检查当前文件。

## 隐私与数据

- 源规则、书架、章节、阅读进度和历史保存在本机 SQLite / 应用私有目录；
- 不使用账号、统计埋点或自有推送服务；
- 相机权限仅用于扫描导入二维码，也可以改用二维码图片；
- 导出备份可将源规则与阅读数据保存为 JSON；卸载前请自行备份；
- 页面、图片与章内分页会缓存在本机，可通过系统清除应用数据。

## 模拟器验证

验证日期：2026-12-06。环境：Android 16（API 36）、`sdk_gphone64_x86_64`、模拟器 `emulator-5554`。

流程与结果：

1. 卸载旧包后全新安装，启动显示「0 部收藏 · 0 个源」及无内置源引导；
2. 通过系统文件选择器导入自行准备的 `demo-rule.json`，识别出 6 个列表项、标题/封面/详情链接/章节/图片规则；
3. 保存并测试成功：「列表解析到 6 个条目」；
4. 进入源内浏览，显示 6 个虚构作品封面与标题；
5. 打开详情，显示作者、简介、来源与 5 个章节；
6. 进入阅读页，成功加载本地演示图片，显示 `1 / 3` 页；
7. 另通过 `http://10.0.2.2:8080/rule.json` URL 导入同一规则，预览同样成功；
8. 检查 APK：无 `builtin_sources` 资源、无 feed 组件，DEX 中无个人服务器 IP/token；`main` 分支仍保留这些自用内容。

验证所用站点是 `10.0.2.2` 指向的宿主机 **localhost 虚构演示站**，规则文件只存在于本地验证目录，没有作为内置源或仓库源发布。

| 全新安装、零源空状态 | 导入预览 |
| --- | --- |
| ![零源空状态](docs/validation/01-empty-library.png) | ![导入预览](docs/validation/02-import-preview.png) |

| 浏览用户导入的源 | 作品详情 |
| --- | --- |
| ![浏览](docs/validation/03-browse.png) | ![详情](docs/validation/04-detail.png) |

| 阅读页 |
| --- |
| ![阅读](docs/validation/05-reader.png) |

## 本地演示 fixture

`fixture/siteA`、`fixture/siteB` 与 `fixture/build_fixture.py` 只包含虚构作品，用于单元测试和本地界面验证，**不会打包进 APK**。

```powershell
# 可选：重新生成演示图片（需要 PowerShell + System.Drawing）
.\fixture\make_images.ps1

# 生成虚构站点 HTML（图片目录被 .gitignore 忽略）
python .\fixture\build_fixture.py

# 在 8080 / 8081 启动本地演示站点
python .\fixture\serve.py
```

演示图片和本地验证规则不属于产品内容，也不是推荐源。

## 常见问题

**为什么安装后没有任何源？**
这是纯净壳的设计。仓库不内置、不订阅、不下载任何源规则；请按「导入你自己的规则」自行导入。

**导入规则后列表是 0 条？**
先确认规则本身的 URL 可访问、站点结构没有变化，再用工具包里的 `validate_rule.py` 和样本 HTML 检查选择器。应用只负责执行规则，不会替站点修复结构。

**手机/模拟器打不开本地演示站？**
演示规则默认使用 `127.0.0.1`。模拟器访问宿主机要用 `10.0.2.2`；真机要用电脑的局域网 IP，并确保同一网络、防火墙放行端口。

**能安装 Tachiyomi/Mihon 的扩展吗？**
不能。本项目使用 JSON 站点规则，不加载 Tachiyomi 扩展 APK。

**能和自用版同时安装吗？**
可以。纯净壳的 `applicationId` 是 `app.mangaweave.clean`，与 `app.mangaweave` 数据独立。

**Release 里的 APK 能直接升级以后版本吗？**
Release APK 使用 Android debug 签名，仅用于测试。正式分发请用自己的 release keystore 重新签名；更换签名后不能直接覆盖升级。

**为什么测试在某些 Windows 路径下报 `ClassNotFoundException`？**
这是 Gradle/JUnit 测试 worker 对非 ASCII 路径的兼容问题。把源码复制到纯 ASCII 路径（如 `C:\mw-clean-test`）即可，APK 构建不受影响。

**怎么备份数据？**
设置 → 数据 → 导出备份，会生成包含源规则、书架、进度与历史的 JSON。卸载应用前请先导出。

## 贡献方式

欢迎提交 bug 修复、文档改进、性能优化和通用能力增强。提交前请：

1. 确认改动不包含真实站点规则、内容、账号 Cookie、token、分享码、feed 地址或私有服务器地址；
2. 不提交 APK、构建产物、keystore、`local.properties` 或个人路径；
3. 运行 `.\gradlew.bat :source-rule:test :app:testDebugUnitTest`，确保测试通过；
4. 使用约定式提交信息，例如 `fix: handle empty chapter list`、`docs: clarify rule import`；
5. 在 PR 中说明改动动机、验证方式和影响范围。

本仓库不接受“源目录”“规则合集”或内容抓取相关的 PR；这类内容请留在使用者本地。提交即表示同意按 GPL-3.0 授权你的贡献。

## 许可证与版权

本项目整体以 **GNU General Public License v3.0 only（GPL-3.0-only）** 发布，完整文本见 [LICENSE](LICENSE)，第三方来源与说明见 [NOTICE](NOTICE)。

选择 GPLv3 的理由：

- 代码注释和交互设计表明开发过程中参考过 Kotatsu（GPLv3）、Mihon/Tachiyomi（Apache-2.0）与 Yealico（Apache-2.0）。目前未发现可证实的逐字复制，也没有包含这些项目的源文件；但在来源无法完全回溯时，按兼容性最强的 GPLv3 发布可以避免把潜在的衍生代码以更宽松协议再授权。
- 对确属原创、且没有复制或衍生 GPL 代码的部分，权利人本来可以选择 Apache-2.0 或 MIT；但**本仓库作为一个整体不做双许可**，统一采用 GPLv3，修改和再分发须遵守其 source-offer、相同方式共享与版权声明要求。
- Yealico 的规则格式属于协议/数据格式兼容；若后续直接加入其代码，则必须同时保留 Apache-2.0 通知，并按 GPLv3 与 Apache-2.0 的兼容要求处理。

这不是法律意见。正式公开前，请结合完整开发历史、代码相似度审计和实际依赖清单，由权利人确认最终许可决定。发布二进制 APK 时，还应附上所有第三方依赖的完整开源许可证文本/NOTICE。

## 免责声明

本软件仅为通用的规则解析与本地阅读工具，不组织、不收录、不推荐、不提供任何漫画或其他内容，也不提供规则订阅、内容检索聚合服务或代爬服务。

使用者应自行确保其导入的规则、访问的站点及获取的内容符合所在地法律法规、站点服务条款和版权要求，并仅访问自己有权访问的内容。开发者不对用户导入的规则、第三方站点、网络内容或由此产生的任何损失、侵权或滥用承担责任。

本软件按「现状」提供，不保证任何第三方站点长期可用，也不保证规则适用于所有网站。请勿在公开 issue、PR 或规则分享中提交真实站点内容、账号 Cookie、token、个人服务器地址或其他敏感信息。
