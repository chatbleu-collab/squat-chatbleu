#!/bin/bash
# 새 버전 배포: app/build.gradle.kts 의 versionCode·versionName 을 올린 뒤
#   ./release.sh "바뀐 점"
# GitHub Releases 에 올라가면, 설치된 앱이 다음에 켜질 때 업데이트를 알려준다.
set -e
cd "$(dirname "$0")"
V=$(grep -o 'versionName = "[^"]*"' app/build.gradle.kts | cut -d'"' -f2)
./gradlew testDebugUnitTest assembleRelease -q
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk dist/squat-counter.apk
gh release create "v$V" dist/squat-counter.apk -R chatbleu-collab/squat-chatbleu --title "운동카운터 $V" --notes "${1:-업데이트}"
