# MangaWeave 关键功能回归清单（出包前必跑）

这份清单只覆盖一件事：**防止已经做好的功能在下一次改动里悄悄丢失**。
任何一项 `FAIL` 都应阻断出包；`SKIP` 要确认原因属于「环境不满足」而不是「功能缺失」。

## 一、怎么跑

在项目根目录执行：

```bat
:: 1) 最快：只跑静态代码检查，无网络/无模拟器依赖，适合每次提交
tools\regression-check.cmd

:: 2) 出包前：装包 + 模拟器端到端（推荐）
tools\regression-check.cmd -WithEmulator -ApkPath app\build\outputs\apk\debug\app-debug.apk

:: 3) 全新安装默认值（会清空应用数据；历史相关端到端会 SKIP）
tools\regression-check.cmd -WithEmulator -FreshInstall -ApkPath app\build\outputs\apk\debug\app-debug.apk

:: 4) 附带 JVM 单测（自动镜像到 ASCII 临时目录，规避中文路径问题）
tools\regression-check.cmd -WithUnitTests
```

退出码：`0` = 无 FAIL；`1` = 有 FAIL。脚本末尾会分别列出 Failed / Skipped。
要求：模拟器/真机已连接（`adb devices` 可见 `device`），应用为 debug 包（`run-as` 才能读偏好与数据库）。

## 二、覆盖范围

| # | 功能 | 静态检查（代码层） | 模拟器自动验证 | 仍需人工复核 |
|---|------|------------------|----------------|--------------|
| 1 | **底栏与启动页** | `Nav.kt` 的 `bottomBar`/四个 tab/仅 tab 页显示/`restoreState`；`MainActivity` 的 `installSplashScreen`、不设置数据等待、无自定义退出动画；`avd_splash.xml` 入场动画；书架首份快照加载态 | 冷启动进入书架、四个 tab 标签齐全、书架标题含「N 部收藏」 | 启动页品牌动画的观感；深色/浅色下底栏图标选中态 |
| 2 | **阅读器与音量键翻页** | `dispatchKeyEvent` 拦截 VOLUME_UP/DOWN、长按只触发一次；`VolumeKeyPaging.handler` 注册/释放；音量下=下一页；`volumeKeyPaging` 偏好与设置开关 | 历史 → 详情 → 阅读器，按 VOLUME_DOWN 页码 +1；`history.page` 同步落库 | 真机实体音量键；条漫模式下音量键滚动一屏；RTL 模式下方向是否符合预期 |
| 3 | **阅读进度与阅读方向默认正序** | `ReadingDirection.LTR` 为默认值；`saveProgress`/`progressRepository.save`/`historyRepository.record`；详情页按作品进度定位章节并带页码；阅读器 `initialPage` | `-FreshInstall` 后断言 `reading_direction` 缺省=LTR、`volume_key_paging` 缺省=true；翻页后 DB 页码更新；返回重开落回保存页 | 设置里切到「从右往左」后整页翻页方向是否正确；跨作品/跨章节续读 |
| 4 | **远程源自动同步** | `FeedSyncManager.syncIfDue/sync/apply`、`feed:` 前缀、启动调用、周期节流；偏好 `autoSyncEnabled/feedUrl/lastSyncStatus`；设置页「远程源同步/自动同步源规则/立即同步」；内置源播种与 manifest 合法性 | 冷启动后偏好 `remote_last_sync_status` 为「成功：新增 N / 更新 N / 已是最新 N」；源数量 ≥ 10；feed 新增源入库 | 改订阅地址/断网后的失败提示；关闭自动同步后确实不再请求；用户改过的规则不被覆盖 |
| 5 | **发现页搜索与源分组** | `SearchGroupMode.SOURCE/CATEGORY`、「按源/按分类」、`直连/需要代理/直连失败/待检测`、线路并发探测与取消、仅 2xx 判定可用、「我的源」、`SearchSkip`、单源 30s 超时与失败隔离、`supportsSearch/searchUnavailableReason` | 关键词搜索后出现「已搜索 N/M 个源 · K 条 · X 个不支持」，结果页有「按源/按分类」，至少 1 条结果 | 无结果/全部失败时的空态；源内搜索；最近搜索；不支持搜索的源提示 |
| 6 | **书架 / 历史** | `libraryFlow`/`historyFlow`、书架搜索与「全部/在读」、首份快照加载态、空态、全部收藏网格；确认已移除书架更新模块；历史按日期分组、页码、清空、单条删除、路由注册 | 书架标题与收藏数、历史列表渲染；配合 #2 验证历史页码随翻页更新 | 收藏/取消收藏；历史清空/删除的确认交互 |

## 三、不能自动化、必须人工过一遍的步骤

1. **启动页**：冷启动（先 `am force-stop`）观察系统启动页的猫咪与圆环入场动画，随后直接进入书架；不应白屏、闪空书架或出现额外淡出等待。
2. **音量键（真机）**：打开任意章节，分别按音量上/下，确认整页模式翻页、条漫模式滚动，且长按不会连翻。
3. **阅读方向**：设置切到「从右往左」，确认整页翻页手势与页面排列方向都反转；再切回「从左往右」。
4. **远程源**：在设置里改一个无效订阅地址 → 立即同步 → 应显示失败原因且不崩溃；恢复地址后再次同步应成功。
5. **聚合搜索**：搜索一个生僻词，确认「0 条」空态与「N 个不支持」提示；断网搜索应给出可读错误而不是一直转圈。
6. **书架/历史**：收藏一个作品→书架出现；读一章→历史出现并显示正确页码；清空历史/删除单条生效。

## 四、SKIP 的常见原因（先排除环境问题）

- **无外网**：聚合搜索、远程同步会 SKIP（脚本用 TCP 建连判断，模拟器禁 ICMP 也能识别）。
- **历史为空**：音量键/进度的端到端会 SKIP。先在应用里读一页（产生一条历史）再跑。
- **站点 WebView 白屏**：阅读器加载不出页码时音量键端到端会 SKIP，这是站点/网络问题，不是 App 回归；换一个源或稍后重试。
- **未加 `-FreshInstall`**：默认值断言会 SKIP；出包前的「新装默认值」请单独跑一次带 `-FreshInstall` 的命令。
- **未连接模拟器/真机**：整个 emulator 段会 FAIL；先 `adb devices` 确认。

## 五、当前基线（2026-12-03）

- 静态检查：全部通过。
- `-WithEmulator -FreshInstall`：**161 PASS / 0 FAIL / 2 SKIP**（2 个 SKIP 是历史为空导致的阅读器端到端）。
- `-WithEmulator`（保留数据）：**158 PASS / 0 FAIL / 4 SKIP**。
- 已实测通过：冷启动与四 tab、发现页源分组、聚合搜索「已搜索 7/13 个源 · 103 条 · 2 个不支持」、远程同步「新增 4 / 更新 3 / 已是最新 5」、14 个源入库、音量键 1→2 且 `history.page` 落库。
- **本次修复的回归**：全新安装（清数据）启动即崩溃 `column 'feed_version' does not exist`。根因是 v9 的 `CREATE TABLE source` 漏了 `feed_*` 三列，只有老库升级路径补列。已在 `MangaDb.kt` 修复：建表补齐三列 + DB 版本升到 10 + `onUpgrade` 按列存在性幂等补齐（同时修复已经产生问题的 v9 新装库）。
