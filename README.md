# 喵漫 / MangaWeave

MangaWeave 是一个 Android 通用阅读器与自定义规则引擎。它负责执行用户提供的 JSON 规则、解析网页或接口响应、管理本地书架与阅读进度；**不提供、不内置、不分发任何漫画内容、站点规则、内容链接或规则订阅服务**。

首次安装后应用不附带任何站点。你需要自行导入或添加有权使用的规则与网址。请仅访问自己有权访问的内容，并确保相关行为符合所在地法律法规、站点服务条款和版权要求。

本分支为 **Clean Shell 纯净壳**，`applicationId` 为 `app.mangaweave.clean`，可与 `app.mangaweave` 自用版同时安装，数据相互独立。当前版本为 `1.0.9-clean.2`（versionCode 12），可从旧纯净壳覆盖升级并保留书库。

## 功能

- 本地 JSON 文件、规则分享码、二维码、剪贴板文本导入；
- 从普通网址生成启发式规则草稿，再由用户检查、测试和修改；
- CSS / JSONPath 选择器、函数链、正则替换、URL 占位符与分类配置；
- 规则校验、列表试跑、人工 WebView 验证与会话 Cookie / UA 复用；
- 书架、历史、阅读进度、章节换源、离线下载与备份导出；
- 整页 / 双页 / 条漫模式、阅读方向、音量键翻页与自动翻页；
- 按用户已导入规则进行聚合搜索和本地收藏更新检测；
- 所有源规则、书库、进度与历史保存在本机，不依赖账号或自有内容服务器。

网络请求只会发往你导入的规则或主动提交的规则 URL 所指定的地址。应用不连接 MangaWeave 自有的规则下发、远程同步、代爬或更新检测服务。

## 导入自己的规则

可从以下入口添加：

- 书架右上角 `+`；
- 书架空状态的添加 / 导入入口；
- 发现页空状态；
- 设置 → 源管理 → 添加源。

支持：

1. 本地 UTF-8 JSON 文件；
2. 指向规则 JSON 的 HTTP(S) URL；
3. `MWR1:` 分享码；
4. 包含 `d=` / `rule=` 参数的导入链接或粘贴文本；
5. 二维码图片或相机扫码；
6. 直接粘贴规则 JSON；
7. 普通站点 URL：抓取首页后生成启发式草稿，由你检查和修改。

导入流程为「解析 → 预览字段与列表 → 保存并实际请求测试」。分享码只承载规则 JSON 本身，不是规则目录，也不会触发额外的订阅或下发请求。

## 规则格式

规则是一份 UTF-8 JSON，描述「从哪里请求、如何选择字段」，不包含漫画内容。最小示例使用保留的虚构域名：

```json
{
  "schemaVersion": 1,
  "site": {
    "name": "我的规则",
    "domain": "example.test",
    "indexUrl": "https://example.test/list-{page:1}.html",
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

规则主要段落：

1. `indexRule`：列表页 → 作品条目（标题、封面、详情链接）；
2. `detailRule`：详情页 → 作品信息与章节列表；
3. `galleryRule`：章节页 → 图片地址；
4. `site`：名称、域名、入口、请求头、分类、搜索、镜像与扩展能力。

选择器支持 CSS / JSONPath、函数链、属性回退、正则替换和 URL 占位符。规则协议参考 Yealico SiteRule 的数据格式；本项目不包含其扩展加载器，也不兼容 Tachiyomi / Mihon 扩展 APK。

## 构建与测试

环境要求：JDK 17、Android SDK 35。规则字段与写法见 [规则格式说明](docs/SOURCE_RULE_FORMAT.md)；早期纯净壳的导入、浏览、详情与阅读验收截图见 `docs/validation/`（截图对应旧版界面，仅作流程参考）。

```powershell
.\gradlew.bat :source-rule:test :app:testDebugUnitTest
.\gradlew.bat :app:assembleRelease
```

仓库包含 Gradle Wrapper。签名信息通过 `local.properties`（已被忽略）或环境变量提供，不应提交密钥、密码或个人路径；未提供 release 签名时，可使用 `assembleDebug` 构建测试包。

`fixture/siteA`、`fixture/siteB` 是仅用于离线测试的虚构站点，不是内置源、推荐源或内容目录；它们不会打包进 APK。`fixture` 与 `tools` 中的脚本只应包含 `localhost`、保留域名或公共网络检测地址，不得写入真实站点规则、私有服务器地址、token、Cookie 或个人分享码。

## 隐私与数据

- 源规则、书架、章节、阅读进度和历史保存在本机 SQLite / 应用私有目录；
- 不使用账号、统计埋点或自有推送服务；
- 相机权限仅用于扫描导入二维码，也可改用二维码图片；
- 导出备份可将源规则与阅读数据保存为 JSON；备份中的验证 Cookie 不会导出；
- 页面、图片与章内分页会缓存在本机，可通过系统清除应用数据；
- 卸载前请自行导出备份。

## 常见问题

**为什么首次安装没有任何源？**

这是设计行为。应用不内置、不订阅、不下发任何站点规则，请自行导入。

**导入规则后列表为 0 条？**

检查规则 URL 是否可访问、选择器是否仍匹配页面结构，并用编辑页的测试与人工验证能力排查。应用只执行用户提供的规则，不维护或更新第三方站点规则。

**能安装 Tachiyomi / Mihon 扩展吗？**

不能。本项目使用 JSON 站点规则，不加载扩展 APK。

**如何备份？**

设置 → 数据 → 导出备份。卸载应用前请先导出。

## 开源许可与依赖

本项目整体以 **GNU General Public License v3.0 only（GPL-3.0-only）** 发布，完整文本见 [LICENSE](LICENSE)。第三方项目来源、协议兼容性说明与依赖声明见 [NOTICE](NOTICE)。

应用使用 AndroidX、Compose、Kotlin、OkHttp、Gson、jsoup、JsonPath、kotlinx.coroutines 和 ZXing 等开源依赖。发布二进制 APK 时，应随包附上所有实际依赖版本要求的完整许可与 NOTICE 文本。

## 免责声明

本软件仅为通用的规则解析与本地阅读工具，不组织、不收录、不推荐、不提供、不分发任何漫画或其他内容，也不提供规则目录、规则订阅、内容检索聚合、远程代爬或更新代理服务。

使用者应自行确保其导入的规则、访问的站点及获取的内容符合所在地法律法规、站点服务条款和版权要求，并仅访问自己有权访问的内容。开发者不对用户导入的规则、第三方站点、网络内容或由此产生的任何损失、侵权或滥用承担责任。

请勿在公开 issue、PR、测试夹具或分享文本中提交真实站点内容、账号 Cookie、token、私有服务器地址或其他敏感信息。
