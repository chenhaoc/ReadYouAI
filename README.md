# ReadYouAI

<p align="center">
  <img src="docs/branding/readyouai-icon.png" alt="ReadYouAI icon" width="168">
</p>

[ReadYou](https://github.com/ReadYouApp/ReadYou) 是一个以 Material You 风格呈现的 Android RSS 阅读器，支持订阅管理、阅读、朗读和多种数据源接入。

ReadYouAI 是基于 ReadYou 的个人增强版，当前重点增强 AI 阅读能力、TTS 与音视频播放体验、信息流整理，以及整体阅读交互体验。

当前默认分支是 `main-custom`，上游同步基线当前对应 `ReadYou 0.16.2`。

完整版本记录见 [docs/releases/custom.md](docs/releases/custom.md)（历史 `0.16.1-custom.1 ~ 10` 见 [docs/releases/0.16.1-custom.md](docs/releases/0.16.1-custom.md)）。

## 这个分支相对原版增加了什么

### AI 阅读助手

- 实现文章 AI 摘要，可在阅读页直接查看中文结构化摘要，并支持信息流卡片 AI 摘要预览（默认替换导语）
- 实现 AI 每日聚合简报，提供独立列表页与阅读页、自定义 Prompt、按账号来源筛选、同步后自动补齐、简报内 AI 追问与已读联动
- 实现自动摘要，可按订阅源开启，新文章同步后自动生成摘要，历史未读文章也可补齐摘要
- 支持配置摘要最小正文长度以自动跳过过短文章，并提供后台摘要运行详情与缺摘要未读诊断
- 实现阅读页 AI 问答，可围绕当前文章继续追问，并查看带格式的回复内容
- 支持 AI 问答联网搜索，并可在设置页直接测试当前配置是否支持联网搜索
- 实现订阅级文章翻译，文章列表和阅读页都可以展示标题翻译、正文翻译和翻译预览
- 支持多套 AI 配置的新增、复制、切换与测试，并支持按场景（摘要、翻译、问答、摘要播报、每日简报）独立绑定模型配置

### 听读与播放

- 实现 TTS 播放列表，阅读页、信息流页和订阅页都可以加入队列或立即播放
- 实现全文模式、摘要模式与每日简报独立播报模式，支持切换全局/未读生成或载入缓存简报并回跳详情页
- 支持 TTS、音频、视频独立语速、统一睡眠定时与跨文章音视频断点续播
- 实现 AI 推荐摘要播放列表，可从候选文章中挑选更适合收听的内容，并支持自定义推荐提示词
- 优化播放控制，支持队列排序、上一条/下一条、播放进度和模态列表
- 支持悬浮播放器、通知栏和耳机媒体键控制播放
- 支持在播放卡片和通知栏直接切换当前文章收藏状态
- 支持原生内嵌音频播放器与原声播放模式，可直接播放或加入播放队列
- 支持原生 Media3 视频播放器、统一视频封面卡片，以及站点内嵌视频原地播放与全屏横竖屏切换

### 阅读体验

- 支持在 WebView 和 native 阅读模式中显示内联摘要卡片
- 支持阅读页长按打开原文
- 支持阅读页长按下一篇跳转文末，并优化拉动切篇手感与文末留白
- 支持本机繁体中文自动转简体阅读
- 支持一键导出文章知识笔记为 Markdown 与 Obsidian（含双语正文、摘要与 AI 问答记录）
- 支持显示字数统计和阅读时长估算
- 支持在订阅分组中显示文章数量
- 优化网页内容清洗，避免嵌入视频等控件文字混入正文和朗读内容

### 信息流与整理

- 支持按日期快速跳转信息流
- 支持对日期项长按执行批量操作，可按日期加入播放列表、追加或替换摘要列表
- 支持按日期批量标记已读或未读，并提供当前、较新、较旧和全选等快捷选择
- 支持关键词与正则过滤规则（全局/分组/订阅源范围），可自动标已读、隐藏或高亮标签

### 数据与设置

- 实现应用配置备份与恢复，支持导出和导入设置、账号、AI 配置和订阅源信息
- 支持未读自动归档与单订阅保留上限，并支持按分类和订阅源分别覆盖保留策略
- 优化设置页结构，集中管理 AI 摘要、每日简报、翻译、问答、后台摘要、过滤规则和播放相关选项
- 增加提示与支持页面，用于查看版本与构建信息（含构建类型与 commit 号）、更新入口、开源许可和支持入口
- 提供 `githubAi` 发布包，可与原版 ReadYou 并行安装

## 分支说明

- `main-custom`
  默认开发与发布分支，也是 GitHub 默认展示分支
- `main`
  保留用于跟踪上游主线和做同步对比

## 下载

- GitHub Releases: [chenhaoc/ReadYouAI/releases](https://github.com/chenhaoc/ReadYouAI/releases)
- GitHub Actions: [chenhaoc/ReadYouAI/actions](https://github.com/chenhaoc/ReadYouAI/actions)

如果某个版本还没有单独发布，可以直接使用仓库里的本地构建脚本生成 APK。

## 本地构建

最常用的是 `githubAiDebug`：

```bash
./scripts/build-github-debug.sh
```

需要签名的 `githubAiRelease` 时：

```bash
./scripts/build-github-debug.sh release
```

输出位置：

- Debug APK: `app/build/outputs/apk/githubAi/debug/`
- Release APK: `app/build/outputs/apk/githubAi/release/`

## 上游来源与致谢

- 上游项目： [ReadYouApp/ReadYou](https://github.com/ReadYouApp/ReadYou)
- 感谢原版 `ReadYou` 项目持续提供的产品设计、架构基础与开源维护，这个仓库的所有定制工作都建立在上游项目之上
- 这个仓库的目标不是替代上游，而是在上游基础上持续维护个人定制能力
- 当上游继续演进时，`main-custom` 会按需要做同步、挑拣和本地重整

## 许可证

沿用上游许可证： [GNU GPL v3.0](LICENSE)
