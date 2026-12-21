#!/usr/bin/env bash
# 从源码构建一对本地测试包，并执行双端自动化验收。
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
bash tools/debug-signing.sh
(cd watch && npm ci --no-audit --no-fund && npm run build)
node --test tests/*.test.cjs
(cd android && ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug)
python3 tools/verify.py
mkdir -p artifacts
cp watch/dist/com.leonlee.velaai.debug.1.1.0.rpk artifacts/VelaAI-1.1.0-watch.rpk
cp android/app/build/outputs/apk/debug/app-debug.apk artifacts/VelaAI-1.1.0-android.apk
(cd artifacts && sha256sum VelaAI-1.1.0-watch.rpk VelaAI-1.1.0-android.apk > SHA256SUMS)
