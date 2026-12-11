#!/bin/bash
# 새 버전 배포: app/build.gradle.kts 의 versionCode·versionName 을 올린 뒤 ./release.sh
# 구글 드라이브의 같은 파일 위에 덮어쓰면, 설치된 앱이 다음에 켜질 때 업데이트를 알려준다.
# 파일을 지우고 새로 만들면 ID가 바뀌어 업데이트가 끊기므로 cp 로만 덮어쓴다. (구글 드라이브 앱이 켜져 있어야 함)
set -e
cd "$(dirname "$0")"
ID=1K1nDniRUaYIepG7rPJss9KMtPjbZ-FHb
FILE=$(ls -d "$HOME"/Library/CloudStorage/GoogleDrive-*/"내 드라이브"/apk파일모음/운동카운터.apk)
# 드라이브 앱의 목록에서 이 ID가 지우지 않은 '운동카운터.apk'인지 확인
N=$(for db in "$HOME/Library/Application Support/Google/DriveFS"/*/metadata_sqlite_db; do sqlite3 "file:$db?mode=ro" "select count(*) from items where id='$ID' and local_title='운동카운터.apk' and trashed=0;"; done | head -1)
[ "$N" = "1" ] || { echo "드라이브 파일 ID가 다릅니다. 중단."; exit 1; }
pgrep -x "Google Drive" >/dev/null || open -g -a "Google Drive"
./gradlew testDebugUnitTest assembleRelease -q
cp app/build/outputs/apk/release/app-release.apk "$FILE"
echo "드라이브에 덮어썼습니다. 확인 링크: https://drive.google.com/file/d/$ID/view"
