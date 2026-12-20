# 上游同步与定制发版规范

本文档固化 `ReadYouAI` 的上游跟踪方式、版本号规则、基线对齐流程与 `custom.N` 发版检查清单，避免跨会话遗忘。

## 1. 分支与远端约定

- **`upstream`**：`https://github.com/ReadYouApp/ReadYou.git`（只读上游）
- **`origin`**：`git@github.com:chenhaoc/ReadYouAI.git`（本仓库）
- **`main`**：**仅快进对齐上游正式 release tag**，不放任何本地定制提交
- **`main-custom`**：默认开发与发布分支，承载所有 `ReadYouAI` 定制提交

## 2. 版本号规则（`<upstream>-custom.N`）

- **上游前缀 `<upstream>`**：跟随当前已对齐的上游正式 release tag（例如 `0.16.1` → `0.16.2`）。
- **定制序号 `custom.N`**：**跨上游基线升级时持续顺延递增，不归零重置**。
  - 示例：`0.16.1-custom.10` → `0.16.2-custom.11` → `0.16.2-custom.12`
- **`versionCode`**：每次发版严格 `+1`（Android 覆盖安装只看 `versionCode`）。
- **应用内更新检测兼容性**：`Version.kt` 会先比较 `major.minor.point`，再比较 `custom.N`：
  - `0.16.2-custom.11 > 0.16.1-custom.10`
  - `0.16.2-custom.12 > 0.16.2-custom.11`
  - 对应单元测试见 [VersionTest.kt](../app/src/test/java/me/ash/reader/domain/model/general/VersionTest.kt)。

## 3. 上游同步流程

### 原则

- 默认只跟踪上游 **正式 release tag**，**不提前拉取上游 `main` 上未发版的功能 PR**，减少后续对齐时的合并与 cherry-pick 冲突（除非明确需要且评估过冲突成本）。
- 上游基线对齐**不必为了小修复立刻单独发一版**，可以在对齐后并入下一版 `custom.N` 一起发布。

### 操作步骤

1. **查看上游新版本与差异**：
   ```bash
   gh release list --repo ReadYouApp/ReadYou --limit 5
   gh release view <new-ver> --repo ReadYouApp/ReadYou
   gh api repos/ReadYouApp/ReadYou/compare/<old-ver>...<new-ver> \
     --jq '{ahead_by, commits: [.commits[] | (.sha[0:8] + " " + (.commit.message | split("\n")[0]))]}'
   ```
2. **快进更新本地 `main`（保持停留在 `main-custom`）**：
   ```bash
   git fetch upstream refs/tags/<new-ver>:refs/tags/<new-ver>
   git merge-base --is-ancestor main <new-ver>
   git branch -f main <new-ver>
   git log --oneline -n 3 main
   ```
3. **按需挑拣上游代码修复到 `main-custom`**：
   - 只合入有实际价值的代码修复（安全加固、Bug 修复、稳定性改进）。
   - 跳过上游 Weblate 翻译更新与上游版本号提交（避免与本地文案和 `<upstream>-custom.N` 冲突）。
4. **同步基线文档与文案清单**：
   - [docs/releases/custom.md](releases/custom.md)：更新顶部 `当前上游基线版本` 并记录下一版计划项。
   - **保留历史发布记录文件不删除**：例如 [docs/releases/0.16.1-custom.md](releases/0.16.1-custom.md) 保持归档并在顶部保留跳转至 `custom.md` 的提示，防止旧版本 APK 内「更新记录」链接 404。
   - [README.md](../README.md)：同步上游基线版本描述。
   - [AGENTS.md](../AGENTS.md)：同步当前基线与下一版 `custom.N` 示例。
   - [app/src/main/res/values/strings.xml](../app/src/main/res/values/strings.xml) 与 [app/src/main/res/values-zh-rCN/strings.xml](../app/src/main/res/values-zh-rCN/strings.xml)：更新 `tips_support_build_desc_ai`（`基于 ReadYou <new-ver> 的定制版。`）和 `tips_support_release_notes_desc`。
   - [app/src/githubAi/res/values/strings.xml](../app/src/githubAi/res/values/strings.xml) 与 [app/src/githubAi/res/values-zh-rCN/strings.xml](../app/src/githubAi/res/values-zh-rCN/strings.xml)：确保 `tips_support_release_notes_link` 指向不带基线版本号的 `docs/releases/custom.md`。
5. **验证**：
   ```bash
   ./scripts/build-github-debug.sh :app:compileGithubAiDebugKotlin
   ./scripts/build-github-debug.sh :app:testGithubAiDebugUnitTest
   ```

## 4. 发布新 `custom.N` 检查清单

1. **检查「提示与支持」中的「本版本特性」**：若有显著新功能，先更新 `TipsAndSupportPage.kt` 与中英文 `tips_support_feature_*` 文案。
2. **递增版本号**：更新 [app/build.gradle.kts](../app/build.gradle.kts) 的 `versionName`（`<upstream>-custom.N`）和 `versionCode`（`+1`）。
3. **补齐发布说明与 README**：
   - 在 [docs/releases/custom.md](releases/custom.md) 顶部追加 `## <upstream>-custom.N`（按「来源说明 / 新增功能 / 体验优化 / 稳定性修复 / 配套改动」组织）。
   - 同步 [README.md](../README.md) 的特性摘要。
4. **提交并打 tag**：先确认 commit message，提交发版改动后在最终提交上打附注 tag：
   ```bash
   git tag -a <upstream>-custom.N -m "<upstream>-custom.N"
   ```
5. **在最终提交与 tag 就位后再编译签名 release APK**（确保 `BuildConfig.GIT_COMMIT_HASH` 与 APK 文件名中的短 hash 对应最终 tag 提交）：
   ```bash
   ./scripts/build-github-debug.sh release
   ```
6. **真机覆盖安装与校验**：
   ```bash
   adb -s <serial> install -r app/build/outputs/apk/githubAi/release/ReadYouAI-<upstream>-custom.N-<shortHash>.apk
   adb -s <serial> shell dumpsys package me.ash.reader.ai | grep -E 'versionCode|versionName|lastUpdateTime|pkgFlags'
   ```
   确认无 `DEBUGGABLE`，并在「提示与支持」中核对 `构建：release · <shortHash>`。
7. **推送 GitHub 并发布 Release**：
   - 推送分支与 tag：`git push origin main-custom && git push origin <upstream>-custom.N`（若本次更新了本地 `main` 与上游 tag，一并推送 `git push origin main && git push origin <upstream-tag>`）。
   - 使用 `gh release create` 发布对应 Release，标题为 `<upstream>-custom.N`，正文取自 `docs/releases/custom.md` 对应章节，附上签名 APK 并标记 `--latest`。
