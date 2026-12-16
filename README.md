# ☁️ Dream Memo

꿈 기록용 메모 앱 — 단일 HTML 페이지(`app/src/main/assets/index.html`)를 Android WebView로 감싼 앱입니다.

- 패키지: `com.dreammemo.app` · 버전 1.0 (versionCode 1)
- minSdk 24 (Android 7.0) / targetSdk·compileSdk 34
- 인터넷 권한만 사용하고, 메모는 기기 안(WebView localStorage)에 저장됩니다.

## 빌드

JDK 17 과 Android SDK(`platforms;android-34`, `build-tools;34.0.0`)가 필요합니다.

```bash
./gradlew assembleDebug
# 결과물: app/build/outputs/apk/debug/app-debug.apk
```

## GitHub Actions

`.github/workflows/build-apk.yml` 은 main 브랜치에 푸시될 때(`workflow_dispatch` 로 수동 실행도 가능)
디버그 APK를 빌드해서 `DreamMemo-debug-apk` 아티팩트로 올립니다.
아티팩트는 해당 워크플로 실행 페이지의 Artifacts에서 내려받을 수 있습니다.

## 설치

APK를 폰으로 옮긴 뒤 "출처를 알 수 없는 앱 설치"를 허용하고 설치하면 됩니다.
디버그 키로 서명된 테스트용 빌드입니다.
