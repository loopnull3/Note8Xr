# note8vr — Galaxy Note8 자체 VR 런타임

루팅된 Galaxy Note8(SM-N950N)을 일반 VR 박스에 끼워 쓰는 독립 VR 앱입니다.
Google Cardboard SDK로 렌즈 왜곡과 3DoF 머리 추적을 처리하고, ARCore로 6DoF 위치를,
MediaPipe로 양손을 추적하며, Android XR과 같은 방식의 공간 UI(Home Space / Full Space,
시선+핀치, 손 레이)로 조작합니다.

> 진행 상황: **1단계 완료** (Cardboard 스테레오 + 3DoF + QR 스캔, 큐브 씬)

## 설치 (Termux)

빌드는 GitHub Actions에서만 합니다. 로컬 빌드는 필요 없습니다.

### 방법 A — 최신 Actions 빌드 (`gh`)

```sh
pkg install gh
gh auth login
# 브랜치의 최신 성공 빌드 artifact 받기
gh run download -R loopnull3/Note8Xr -n note8vr-debug -D ~/note8vr
su -c pm install -r -d ~/note8vr/note8vr-debug.apk
```

특정 실행을 고르려면 `gh run list -R loopnull3/Note8Xr -w build`로 ID를 찾은 뒤
`gh run download <run-id> -R loopnull3/Note8Xr -n note8vr-debug -D ~/note8vr`.

### 방법 B — Release (v* 태그)

```sh
curl -L -o ~/note8vr.apk https://github.com/loopnull3/Note8Xr/releases/latest/download/note8vr-debug.apk
su -c pm install -r -d ~/note8vr.apk
```

`/sdcard`가 아닌 Termux 홈에 받은 APK를 `pm`이 못 읽으면 먼저 복사하세요:
`cp ~/note8vr.apk /data/local/tmp/ && su -c pm install -r -d /data/local/tmp/note8vr.apk`

모든 빌드는 저장소에 들어 있는 고정 디버그 키(`keystore/debug.keystore`)로 서명되므로
삭제 없이 `-r`(덮어쓰기)로 업데이트할 수 있습니다. `-d`는 다운그레이드를 허용합니다.

실행: `su -c am start -n dev.note8vr/.VrActivity`

## 빌드 (CI)

`.github/workflows/build.yml`

- 모든 브랜치 push → `assembleDebug` → artifact `note8vr-debug` 업로드
- `v*` 태그 push → 같은 APK를 GitHub Release에 첨부
- 캐시: Gradle(setup-gradle), Cardboard SDK 소스·손 모델(`third_party`), CMake 빌드(`app/.cxx`)
- 고정 버전: Gradle 8.11.1(wrapper), AGP 8.7.3, Kotlin 2.0.21, NDK 27.2.12479018, CMake 3.22.1
  (`gradle/libs.versions.toml`), Cardboard SDK 태그(`scripts/deps.env`)

`scripts/fetch_deps.sh`가 Cardboard SDK 소스를 고정 태그로 `third_party/cardboard`에 받고
손 추적 모델을 `app/src/main/assets/models`에 받습니다(둘 다 커밋하지 않음).

## 구조

```
app/src/main/cpp/          C++ (JNI) — GLES 3.0 렌더러
  vr_app.*                 Cardboard 헤드트래커 / 렌즈 왜곡 / 왜곡 렌더러, 눈별 FBO(+MSAA)
  scene_renderer.*         Kotlin이 만든 draw list 실행 (lit/unlit/OES/grid/sky 셰이더)
  meshes.*                 큐브·쿼드·구·실린더·링 메시
  yuv.*                    YUV_420_888 → RGBA 변환 (손 추적 입력)
app/src/main/java/dev/note8vr/
  XrRuntime.kt             프레임 루프: 머리 포즈 → 입력 → 씬 업데이트 → draw list → 네이티브 렌더
  xr/                      Entity / Component / SpatialEnvironment / XrScene (SceneCore와 같은 개념)
  input/                   SpatialPointer, InputSystem(hover/down/move/up + capture), 레티클/레이
  math/                    Vec3 / Quat / Pose / Ray
  render/                  NativeBridge(JNI), DrawList, VrRenderer
cardboard/                 Cardboard SDK의 Java/proto 부분을 빌드하는 Gradle 모듈
```

렌더 경로: Kotlin이 매 프레임 `DrawList`(draw 레코드 배열, direct FloatBuffer)를 만들고
JNI 한 번으로 넘기면, C++가 왼쪽/오른쪽 눈 FBO에 각각 그린 뒤
`CardboardDistortionRenderer_renderEyeToDisplay`로 화면에 왜곡 출력합니다.

## 단계별 진행 / 기기에서 확인할 것

### 1단계 — Cardboard 스테레오 + 3DoF + QR 스캔 (큐브 씬)

기기에서 확인할 것:
- [ ] 첫 실행 시 Cardboard QR 스캐너가 뜨는가. VR 박스 QR을 스캔하면 저장되고, 건너뛰면
      Cardboard v1 기본 파라미터로 동작하는가.
- [ ] 화면이 좌우 두 눈으로 나뉘고 렌즈 왜곡(배럴)이 적용되는가. 박스에 끼웠을 때 한 장으로 합쳐 보이는가.
- [ ] 고개를 돌리면 하늘(그라데이션+해)과 바닥 그리드, 정면의 큐브 6개가 자연스럽게 고정돼 보이는가
      (방향 반전·떨림 없음).
- [ ] 화면 중앙 레티클로 큐브를 보면 큐브가 밝아지고, 화면 터치(박스 버튼)로 색이 바뀌며 빠르게 도는가.
- [ ] 하단 톱니바퀴 → "Scan viewer QR code"로 다시 스캔 가능, "Recenter"로 정면 재설정.
- [ ] `adb logcat -s note8vr`에 `Eye targets ... msaa=4`, GL 정보가 찍히는가. 60fps 유지되는가.

## Decisions

모호한 부분은 아래처럼 결정했습니다.

1. **Cardboard SDK 포함 방식**: 소스를 모듈로 포함. CI가 `scripts/deps.env`의 고정 태그로
   `googlevr/cardboard`를 clone하고, Java/proto는 `:cardboard` Gradle 모듈이, 네이티브
   (`libGfxPluginCardboard.so`)는 앱 CMake가 `add_subdirectory`로 빌드합니다. 저장소에는
   커밋하지 않습니다(라이선스는 Apache 2.0).
2. **ABI**: Note8은 64비트이므로 `arm64-v8a`만 빌드합니다(APK 크기·빌드 시간 절감).
3. **서명**: 매 CI 빌드마다 디버그 키가 달라지면 `pm install -r`이 실패하므로 고정 디버그 키스토어를
   저장소에 커밋했습니다(비밀 키가 아닌 공용 디버그 키 용도).
4. **versionCode**: `GITHUB_RUN_NUMBER`. 태그 빌드는 `versionName`이 태그명(`v` 제외).
5. **시간 기준**: Cardboard 헤드트래커 예측 시각은 `CLOCK_BOOTTIME`(센서 타임스탬프와 같은 시계),
   기본 예측 50ms.
6. **눈 렌더 타깃**: 눈마다 별도 텍스처+FBO. 해상도 = 화면 절반 × `renderScale`(기본 0.85).
   `GL_EXT_multisampled_render_to_texture`가 있으면 4x MSAA(Mali는 타일 메모리에서 처리되어 저렴),
   없거나 FBO가 불완전하면 MSAA 없이 재시도합니다. 깊이 버퍼는 프레임마다 invalidate합니다.
7. **월드 좌표**: Y-up, 원점은 바닥. 머리 높이 기본 1.4m(설정에서 변경). -Z가 정면.
8. **Cardboard 버튼**: 화면 터치 down/up을 시선 포인터의 press/release로 사용(드래그 가능).
9. **오버레이 UI**: Cardboard 앱처럼 화면 중앙 구분선과 하단 톱니바퀴(QR 재스캔, 재센터, 종료).
