# 源规则格式（MangaWeave / Yealico SiteRule 兼容子集）

MangaWeave 纯净壳**不附带任何站点规则，也不提供规则订阅或下载服务**。本文只说明如何编写由你自己提供、并对你有权访问的站点使用的 JSON 规则。规则描述「从哪里请求、如何选择 HTML/JSON 字段」，不包含漫画、图片或章节内容。

## 1. 导入与分享

支持以下入口：

- 本地 UTF-8 JSON 文件（系统文件选择器）；
- 指向规则 JSON 的 `http(s)` URL（在导入框粘贴）；
- 分享码 `MWR1:...`；
- `mangaweave://import?d=<分享码>`，或把 `d=` / `rule=` 参数放在任意 HTTP(S) 链接中（整段粘贴到导入框；本版本未注册系统级 App Link）；
- 二维码图片或相机扫码（二维码内容为分享码、分享链接或规则 JSON）；
- 直接粘贴原始 JSON；
- 普通站点 URL：应用抓取首页后生成**启发式草稿**，仍需你检查、预览并保存。

分享码只是对规则 JSON 做 gzip + URL-safe Base64，不包含任何内置源。可用应用内的分享/导出功能生成。

## 2. 顶层结构

推荐带 `schemaVersion` 和 `site` 包装；解析器也接受直接以站点字段为根对象的旧格式。

```json
{
  "schemaVersion": 1,
  "site": {
    "name": "我的测试站",
    "domain": "example.com",
    "indexUrl": "https://example.com/manga?page={page:1}",
    "latestUrl": "https://example.com/latest?page={page:1}",
    "searchUrl": "https://example.com/search?q={keyword:}&page={page:1}",
    "indexRule": {
      "item": { "selector": "ul.book-list > li.book-item" },
      "title": { "selector": ".book-title", "function": "text" },
      "cover": { "selector": "img", "function": "attr", "param": "data-src,src" },
      "url": { "selector": "a", "function": "attr", "param": "href" }
    },
    "detailRule": {
      "title": { "selector": "h1", "function": "text" },
      "cover": { "selector": ".book-cover img", "function": "attr", "param": "data-src,src" },
      "author": { "selector": ".author", "function": "text" },
      "description": { "selector": ".intro", "function": "text" },
      "chapterRule": {
        "item": { "selector": ".chapters a" },
        "title": { "selector": "this", "function": "text" },
        "url": { "selector": "this", "function": "attr", "param": "href" }
      }
    },
    "galleryRule": {
      "item": { "selector": ".reader img.page-image" },
      "image": { "selector": "this", "function": "attr", "param": "data-src,src" }
    }
  }
}
```

最小可用规则需要：`name`、`indexUrl`、`indexRule.item`、`detailRule`，以及能取到图片的 `galleryRule`（或 `ext.chapterApi`）。`domain` 建议填写，用于补全相对地址和线路检测。

## 3. 常用站点字段

| 字段 | 说明 |
| --- | --- |
| `name` | 源名称。 |
| `domain` | 站点域名，可含多个镜像时配合 `mirrors`。 |
| `indexUrl` | 浏览/列表地址，可含分页与关键词占位符。 |
| `latestUrl` | 「最新更新」地址；为空时回退 `indexUrl`。 |
| `searchUrl` | 搜索地址，通常应含 `{keyword:}`。 |
| `detailUrl` | 可选的详情 URL 模板，供生成器/迁移使用；实际打开条目仍以列表中的链接为准。 |
| `mirrors` | 镜像域名列表；主域遇到特定网络/挑战错误时按路径重试。 |
| `headers` | 页面请求头，例如 User-Agent、Referer、Cookie。不要提交你无权公开的凭据。 |
| `http1Only` | 仅对图片请求强制 HTTP/1.1。 |
| `indexRule` | 列表项解析规则。 |
| `searchRule` | 搜索结果规则；缺省回退 `indexRule`。 |
| `listRules` / `seriesRules` | 多套候选列表规则，配合 `pages` 覆盖选择。 |
| `category` | 源内分类总览及分类列表配置。 |
| `detailRule` | 详情字段、章节列表、标签和二级相册入口。 |
| `galleryRule` | 章节图片及章内分页配置。 |
| `searchPrepare` | 搜索前访问准备页并提取 token，注入 `searchUrl`。 |
| `ext` | 图片请求头、限速、搜索不可用原因、章节/图片异步接口等扩展。 |
| `pages` | 按页面覆盖部分站点配置；普通单页规则通常不需要。 |

## 4. 五参数选择器

`SelectorDef` 字段：

```json
{
  "selector": "CSS 选择器或 $.json.path",
  "function": "text",
  "param": "href",
  "regex": "(\\d+)",
  "replacement": "$1"
}
```

- `selector`：HTML 使用 jsoup CSS 选择器；以 `$` 开头时按 JsonPath 解析。`this` 表示当前列表项/章节项自身。
- `function`：执行链。基础函数为 `text`、`html`、`attr`；`attr` 的 `param` 可用逗号给出候选属性，如 `data-src,src`。
- 字符串函数：`replace`、`regexReplacement`、`decodeBase64`、`removingPercentEncoding`、`addingPercentEncoding`、`reversed`、`pageUrl`、`decompressFromBase64`、`decryptAES`。
- 多个函数可用 `.` 串联；逗号分隔的多条链按顺序尝试，返回第一个非空结果。
- `regex` / `replacement` 可在未显式调用 `regexReplacement` 时对最终结果提取；`$1`、`$2` 表示捕获组。`replacement` 中的 `{source:}` 表示未匹配时保留原文。
- 对多值 JsonPath，`replacement` 可用 `$1`、`$2` 等按值序号拼接。

列表项常用字段：`item`、`idCode`、`title`/`name`、`cover`/`thumbnail`、`author`、`category`、`url`/`link`、`rating`、`published`、`status`。章节项常用：`item`、`title`/`name`、`url`/`link`、`datetime`、`idCode`。

## 5. URL 占位符

| 占位符 | 含义 |
| --- | --- |
| `{page}` / `{page:1}` / `{page:1:2}` | 页码；可指定起始值与步长，默认 `1:1`。 |
| `{pageFormat:{page:1}}` | 第一页替换为空字符串，后续页才输出分页片段。 |
| `{keyword:}` | URL 编码后的搜索词。 |
| `{idCode:}` / `{cidCode:}` | 从条目提取的 ID / 章节 ID，URL 编码。 |
| `{domain:}` | 规则中的域名。 |
| `{urlScheme}`、`{urlHost}`、`{urlPort}` | 基于当前页面 URL 的组成部分。 |
| `{urlPath:n}` | 当前 URL 路径第 n 段（从 1 开始；负数倒数；`0` 为 host；`*` 为完整路径）。 |
| `{urlQuery:name}` / `{urlQuery:name|fallback}` | 读取查询参数或回退值；`*` 返回完整 query。 |
| `{json:{...}}` | 从模板中提取 JSON 请求体，模板其余部分作为 URL。 |
| `{post:{...}}` | 从模板中提取表单 POST 请求体。 |

`searchPrepare.params` 提取的变量也可通过 `{变量名}` 注入搜索 URL。

## 6. 分页、详情与图片

- 列表：`indexUrl` / `latestUrl` / `searchUrl` 中的 `{page:...}` 决定是否可翻页；重复条目、空页或没有分页模板会停止。
- 分类：`category.url + category.rule` 解析分类；`category.listUrl` 定义分类内第 2 页起的地址；也可用 `category.items` 静态列出分类。
- 详情：`detailRule.chapterRule` 解析章节；`photoAlbumLink` 可指定二级相册页。
- 章内分页：`galleryRule.chapterPageUrl`（单个模板）或 `chapterPageUrls`（按章节 URL 正则选择）。第 1 页始终使用章节原始 URL，模板用于后续页。
- `galleryRule.nextPage` 可用「下一页」链接逐页抓取；`totalPages` 可读取总页数。
- `imageSequence` 可从首图推导连续编号图片，适合单图页。
- 异步接口：配置 `ext.chapterApi` 的 `url`、`items`、`title`、`chapterUrl`、`pageApi`、`pageItems` 等字段；模板支持 `{id}`、`{slug}`、`{chapterSlug}`、`{cid}`、`{mid}`、`{origin}`、`{domain}`。
- 特殊图片载荷可用 `pageDecoder`；当前仅保留 `gmh` 解码兼容。普通 JSON 图片数组不需要解码器。

## 7. 本地验证建议

1. 先在浏览器确认规则中的 URL 可访问，且你有权访问其内容。
2. 导入后查看「字段探测结果」和列表预览，再保存并测试。
3. 依次验证：列表 → 详情标题/封面/章节 → 章节图片。
4. 若站点依赖 JavaScript、挑战页或懒加载，应用会尝试 WebView 渲染；仍失败时应检查选择器、请求头或站点条款，不要把规则或内容直接加入本仓库。
5. 提交规则问题时请只提供**你自己编写的最小测试 HTML/JSON 与脱敏后的规则**，不要提交真实站点内容、账号 Cookie、token 或服务器地址。

## 8. 仓库内无真实站点规则

`fixture/siteA` 与 `fixture/siteB` 是虚构的本地演示站，仅用于自动化测试和截图；它们不指向任何真实内容服务。运行：

```powershell
python fixture/build_fixture.py
python fixture/serve.py
```

前者会重建页面（图片需先执行 `fixture/make_images.ps1`），后者在 `8080` / `8081` 端口提供演示内容。演示规则应由测试代码或你手动生成，不属于内置源。
