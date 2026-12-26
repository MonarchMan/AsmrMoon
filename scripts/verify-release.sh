#!/usr/bin/env bash
# 本地和 Actions 使用同一套检查。只有版本、安装序号和正式证书均匹配的 APK 才能进入草稿。
set -euo pipefail

apk=${1:?需要传入已签名的 APK 路径}
tag=${2:?需要传入 v主版本.次版本.修订号}
tools="${ANDROID_HOME:?需要设置 ANDROID_HOME}/build-tools/37.0.0"
certificate=eda9b4a19124c094ef4bc41a02affea63fe0dd3861d9c2a2443feae94ca9a465

# 1、从真实安装包核对版本，拒绝含前导零或超出两位的次版本和修订号。
if [[ ! "$tag" =~ ^v(0|[1-9][0-9]{0,5})\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)$ ]]; then
    echo '版本标签无效' >&2
    exit 1
fi
code=$((BASH_REMATCH[1] * 10000 + BASH_REMATCH[2] * 100 + BASH_REMATCH[3]))
badging=$("$tools/aapt" dump badging "$apk")
if [[ "$badging" != "package: name='dev.asmrmoon' versionCode='$code' versionName='${tag#v}' "* ||
      "$badging" == *"application-debuggable"* ]]; then
    echo 'APK 包名、版本或调试标志不符合发布要求' >&2
    exit 1
fi

# 2、检查安装包对齐、完整签名和证书指纹。仅凭签名有效无法排除本机调试证书。
"$tools/zipalign" -c -P 16 4 "$apk"
signers=$("$tools/apksigner" verify --print-certs "$apk")
actual=$(printf '%s\n' "$signers" | awk '/certificate SHA-256 digest:/ { print $NF }' | sort -u)
if [[ "$actual" != "$certificate" ]]; then
    echo 'APK 签名与 AsmrMoon 正式证书不匹配' >&2
    exit 1
fi
printf '已验证 AsmrMoon %s (%s)\n' "$tag" "$code"
