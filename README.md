# 右医阅读 (YouYi Reader)

面向中文小说网站的纯净阅读 Android 应用。自用开源项目，无广告、无登录、无互动功能。

## 功能

- **网址直达阅读**：输入书籍页/章节页网址，自动提取正文进入阅读模式；未适配站点自动降级 WebView 网页浏览，可一键"净化阅读"
- **站点规则引擎**：`app/src/main/assets/site_rules.json` 声明式配置（正文选择器、目录选择器、分页合并规则），新增站点只需加一条 JSON
- **阅读排版**：字号 / 行距 / 段距 / 页边距调节，白纸 / 护眼 / 羊皮纸 / 夜间四套背景，实时重排
- **翻页模式**：上下翻页（默认）/ 左右翻页 / 仿真 / 滚动
- **书架**：宫格管理，置顶（📌）优先排序，长按管理
- **全本/章节下载**：全本 / 当前章至最新 / 自定义范围三档；低并发 + 间隔延时的礼貌抓取；断点续传（已下载章节自动跳过）；已下载章节离线可读
- **书签**：记录书 + 章节 + 页位置，一键跳回
- **本地书导入**：TXT（GBK/UTF-8 编码自动识别、按"第X章"智能切分）/ EPUB（OPF spine 解析），与网络书共用阅读体验
- **编码防乱码**：响应头 → meta 声明 → juniversalchardet 嗅探三级识别
- **省电设计**：原生文本渲染替代 WebView；网页模式禁止自动播放、不可见时暂停 WebView

## 技术栈

Kotlin · Room · OkHttp · Jsoup · ViewPager2 · Material3 · 自研 StaticLayout 分页引擎

## 构建

### 云端构建（零本地环境）

推送代码到 main 分支后 GitHub Actions 自动构建，在 Actions 运行记录的 Artifacts 中下载 `youyi-reader-apk`，解压得到 `app-debug.apk` 安装即可。也可在 Actions 页手动 Run workflow。

### 本地构建

```bash
gradle assembleDebug
```

需要 JDK 17 + Android SDK（compileSdk 34，minSdk 26）。

## 添加新站点

编辑 `app/src/main/assets/site_rules.json`，参照速读谷规则填写 CSS 选择器与 URL 正则即可，无需改动其他代码。

## 声明

仅供个人学习阅读使用，请尊重源站服务成本（已内置低并发与抓取间隔限制），勿用于批量抓取传播。
