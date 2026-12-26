# Android 正式签名与发布

## 1. 准备版本

1. 在 [app/build.gradle.kts](../app/build.gradle.kts) 中维护版本分量。版本 `0.4.1` 对应安装序号 `401` 和标签 `v0.4.1`。确认版本号和安装序号都高于上一次正式版。
2. 在 `docs/releases/v0.4.1.md` 这类同名文件中编写发布说明。公开说明只包含面向用户的更新和安装指引。没有同名文件时工作流生成最简说明。
3. 将通过验收的改动合入 `main`。首次发布前确认签名密钥库已有独立的加密备份，并单独保管密码。自有渠道分发的后续 APK 需要延续同一签名身份。

## 2. 签名配置

### 2.1 GitHub Actions

在仓库的 **Settings → Environments → android-release** 限制允许部署的来源为分支 `main` 和标签 `v*.*.*`，只授权受信任的维护者创建版本标签和修改发布工作流。在该环境中配置以下两项秘密值。

| 名称 | 内容 |
|---|---|
| `ASMRMOON_KEYSTORE_BASE64` | PKCS12 密钥库的单行 Base64 编码 |
| `ASMRMOON_KEYSTORE_PASSWORD` | 密钥库与 `asmrmoon` 别名共用的密码 |

构建和测试阶段不读取签名材料。签名步骤将密钥库写入运行器的临时目录，用 Android SDK 的 `apksigner` 签名，退出时清除临时文件。公开证书的 SHA-256 指纹固定在[校验脚本](../scripts/verify-release.sh)中。证书不匹配时停止发布，先核实密钥库来源。

### 2.2 本机构建

仅在受信任的代码上显式传入 `ASMRMOON_KEYSTORE_PATH` 与 `ASMRMOON_KEYSTORE_PASSWORD`，Gradle 会签署 Release 变体。两项均未设置时生成未签名 APK，缺少其中一项时中止构建。Debug 和 Staging 继续使用本机调试签名。

在已配置钥匙串的维护者 Mac 上，可在仓库根目录执行以下命令。子进程退出后自动丢弃环境变量，不要开启命令跟踪。

```bash
(
  set -eu
  export ASMRMOON_KEYSTORE_PATH="$HOME/.android/asmrmoon-release/release.p12"
  ASMRMOON_KEYSTORE_PASSWORD="$(security find-generic-password -s 'AsmrMoon Release' -a dev.asmrmoon -w)"
  export ASMRMOON_KEYSTORE_PASSWORD
  ./gradlew --no-daemon --no-configuration-cache :app:assembleRelease
)
bash scripts/verify-release.sh app/build/outputs/apk/release/app-release.apk v0.4.1
```

密钥库、密码、未签名包和混淆映射均不进入 Git 或公开附件。调试签名与正式签名不同，同包名的测试安装不能直接替换为正式版。请使用独立设备或没有旧安装的测试环境验收正式版。

## 3. 创建草稿

- **发布前不公开标签**　在 GitHub 的 **Actions → Android Release 草稿 → Run workflow** 选择 `main`，输入完整版本标签。草稿目标为本次运行对应的提交。
- **已有发布标签**　将版本标签推送到 GitHub 即可触发。工作流会校验标签指向的提交已合入 `main`。推送标签会公开该 Git 引用，Release 仍需手动发布。

工作流串行处理同一版本。若已存在同名草稿或公开版本，则保留原附件并跳过创建。失败后先检查运行日志与草稿附件，若已出现不完整的草稿，核对版本和提交后再决定如何补齐。不要随意移动已发布的标签。

## 4. 发布前检查

1. 检查草稿的目标提交、版本、说明和三份附件。版本化 APK 与固定文件名 `AsmrMoon.apk` 的 SHA-256 应一致。后者供 README 的[最新版下载入口](https://github.com/MonarchMan/AsmrMoon/releases/latest/download/AsmrMoon.apk)使用。下载版本化 APK 和同名 `.sha256` 文件，在同一目录执行 `shasum -a 256 -c AsmrMoon-v0.4.1.apk.sha256`。
2. 用 `bash scripts/verify-release.sh AsmrMoon-v0.4.1.apk v0.4.1` 验证 APK 的包名、安装序号、版本、对齐和正式签名。
3. 确认安装、启动及主要功能正常后，由维护者手动点击 **Publish release**。工作流不执行此操作。
