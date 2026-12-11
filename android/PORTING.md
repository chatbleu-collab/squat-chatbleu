# iOS·Mac 전환 메모
- 그대로 옮길 수 있는 부분: `core/` (세트 규칙, 하강 감지)
- 안드로이드 전용: `Platform.kt`(저장·소리·진동·센서), `Updater.kt`(GitHub 업데이트), `Ui.kt`(Compose 화면)
- iOS는 CoreMotion의 축 방향·단위(g)가 달라 `Detector`에 넣기 전에 m/s²로 바꾸고 부호를 확인해야 한다.
