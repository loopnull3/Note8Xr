# note8vr — Galaxy Note8 자체 VR 런타임

루팅된 Galaxy Note8(SM-N950N)을 일반 VR 박스에 끼워 쓰는 독립 VR 앱입니다.
Google Cardboard SDK로 렌즈 왜곡과 3DoF 머리 추적을 처리하고, ARCore로 6DoF 위치를,
MediaPipe로 양손을 추적하며, Android XR과 같은 방식의 공간 UI(Home Space / Full Space,
시선+핀치, 손 레이)로 조작합니다.

> 진행 상황: **5단계 완료** (공간 UI 셸: Home/Full Space, Android View 패널, 런처·설정·디버그)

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
  xr/                      Entity / Component / PanelEntity / SpatialEnvironment / XrScene / Physics
                           (SceneCore와 같은 개념)
  input/                   SpatialPointer, InputSystem(hover/down/move/up + capture), 레티클/레이,
                           HandGestures(핀치·주먹·손바닥), HandRay(어깨 추정), DirectTouch, HandInteraction(잡기·던지기)
  content/                 데모 큐브(잡기·던지기), 터치 패드(입력 테스트)
  panel/                   PanelSurface(VirtualDisplay+Presentation → OES 텍스처), PanelHost, PanelContent
  shell/                   Shell(Home/Full Space, 패널 배치), 런처·설정·디버그 패널(일반 Android View)
  tracking/                ARCore(Shared Camera) / Camera2 폴백, HeadPoseFusion(6DoF), 패스스루 쿼드
  hands/                   MediaPipe HandLandmarker, 2D→3D 리프팅, One Euro 필터, 예측/보간, 손 렌더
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

### 2단계 — ARCore 6DoF + 패스스루

기기에서 확인할 것:
- [ ] 카메라 권한 요청 후(필요하면 "Google Play 서비스(AR)" 설치 화면) 패스스루가 배경으로 보이는가.
- [ ] 패스스루가 거꾸로/좌우 반전되지 않고, 실제 물체 크기와 비슷한 배율로 보이는가
      (카메라 화각만큼 가운데 영역에만 보이는 것이 정상).
- [ ] 앞뒤·좌우로 걸으면 큐브에 가까워지거나 돌아가 볼 수 있는가(6DoF). 큐브가 방 안에 고정돼 보이는가.
- [ ] 고개를 빠르게 돌렸다가 멈춘 뒤 몇 초 지나도 큐브가 원래 방향에 머무는가(Cardboard/ARCore yaw 정렬).
- [ ] 카메라를 손으로 가리면(트래킹 상실) 위치가 멈추고 회전은 계속되며, 손을 떼면 튐 없이 이어지는가.
- [ ] 톱니바퀴 → "Passthrough on/off"로 하늘/그리드와 패스스루가 페이드 전환되는가.
- [ ] 톱니바퀴 → "Disable ARCore"로 재시작하면 3DoF + Camera2 패스스루로 동작하는가.
- [ ] `adb logcat -s note8vr.ArCore note8vr.Tracking`: `Camera config: image 640x480 ...`,
      `ARCore resumed (app image stream: true)`가 찍히는가. `false`면 3번째 스트림이 거부된 것
      (패스스루·6DoF는 동작, 손 추적용 ImageReader만 없음).

### 3단계 — 손 추적 (MediaPipe 2D → 3D)

기기에서 확인할 것:
- [ ] 톱니바퀴 → "2D landmarks on"을 켜면 패스스루 위에 손 관절(점·뼈)이 실제 손과 겹쳐 보이는가
      (패스스루 평면 위에 그려지므로 손 바로 위에 붙어 보여야 함).
- [ ] 2D 오버레이를 끈 상태에서 3D 손(관절 구 + 뼈 실린더)이 실제 손 위치·깊이를 따라오는가.
      손을 앞뒤로 밀고 당기면 3D 손도 멀어지고 가까워지는가.
- [ ] 왼손/오른손 색이 바뀌지 않는가(왼손 파랑 계열, 오른손 주황 계열). 양손을 동시에 들어도 둘 다 보이는가.
- [ ] 손을 빠르게 흔들 때 지연이 크게 느껴지지 않고, 멈췄을 때 떨림이 적은가(One Euro 필터).
- [ ] 손을 시야 밖으로 빼면 약 0.2초 뒤 손이 사라지는가.
- [ ] `adb logcat -s note8vr.Hands`: `HandLandmarker ready on GPU`(실패 시 `CPU`)와 5초마다
      `hands NN fps, GPU, latency NN ms, pose skew NN ms`. **hands ≥15fps**, latency는 GPU에서 대략 30–60ms.
      `pose skew`가 수백 ms 이상이면 이미지/포즈 시계가 다른 것(손이 머리 회전에 늦게 따라옴) — 결과를 알려 주세요.
- [ ] 손 위치가 일정하게 옆으로/위로 어긋나면 카메라→눈 오프셋(설정 `camOffsetX/Y/Z`, 기본 6.9/0/9cm)을 조정.
- [ ] 손 추적 켠 상태로 렌더가 60fps를 유지하는가.

### 4단계 — 입력 모델

(5단계부터) 큐브는 Full Space에, 터치 패드는 런처의 "Input test"로 엽니다. 런처 "Reset scene"으로 원위치.

기기에서 확인할 것:
- [ ] 손등을 앞으로 하고 손을 들면 손에서 가느다란 레이가 나가고, 맞은 곳에 작은 레티클이 뜨는가.
      손바닥을 얼굴 쪽으로 돌리거나 주먹을 쥐면 레이가 사라지는가.
- [ ] 레이로 큐브를 가리키고 엄지-검지 핀치 → 큐브 색이 바뀌는가. 핀치할 때 레이가 목표에서 크게 튀지 않는가.
      핀치하는 동안 손이 파란빛으로 밝아지는가.
- [ ] 레이가 아무것도 안 가리킬 때 큐브를 **바라보며** 핀치 → 시선으로 선택되는가(시선+핀치).
      VR 박스 버튼(화면 터치)도 계속 시선 선택으로 동작하는가.
- [ ] 핀치가 너무 쉽게/어렵게 걸리면 `adb logcat -s note8vr.Input`의 `pinch down X cm` / `pinch up X cm`
      값을 알려 주세요(현재 진입 2.0cm, 해제 3.5cm).
- [ ] 터치 패드: 검지 끝을 10cm 안으로 가져가면 레이가 사라지고 패드 위에 링 커서가 나타나 가까워질수록
      작아지는가. 손가락으로 아래쪽 영역을 누르면 점이 그려지는가(손을 떼고 다시 누르기 가능).
- [ ] 터치 패드 위쪽 타일 줄: 핀치(또는 손가락)로 누른 채 좌우로 끌면 스크롤되고, 놓으면 관성으로 미끄러지는가.
- [ ] 패드 아래 막대를 핀치로 잡아 끌면 패드가 이동하며 나를 향해 돌아서는가. 오른쪽 아래 점을 끌면 크기가 바뀌는가.
- [ ] 큐브 가까이에서 주먹을 쥐면 큐브를 잡아 손을 따라오는가(회전 포함). 던지듯 휘두르며 손을 펴면
      날아가 바닥에 튕긴 뒤 평평하게 멈추는가. 멀리 있는 큐브는 레이로 가리킨 채 주먹 → 레이에 붙어 움직이고,
      손을 앞뒤로 밀고 당기면 멀어지고 가까워지는가.
- [ ] 손바닥을 위로 펴고 0.5초 유지하면 손 위 점이 채워진 뒤 메뉴가 앞에 뜨는가(5단계부터는 런처 패널).
      한 번 뜬 뒤 손바닥을 계속 들고 있어도 깜빡이지 않는가.
- [ ] 양손을 쓰는 동안 렌더 60fps 유지.

### 5단계 — 공간 UI 셸

기기에서 확인할 것:
- [ ] 시작하면 패스스루 위 정면에 런처 패널(제목, `Home Space · 6DoF · 60 fps` 상태, 3×3 타일)이 뜨고
      글자가 읽히는가. `adb logcat -s note8vr.Panel`에 `launcher: 760x540 @200dpi on display N`.
- [ ] 시선이나 손 레이를 타일에 올리면 타일이 밝아지고 패널 테두리가 빛나는가. 핀치(또는 박스 버튼, 손가락 직접 터치)로
      누르면 동작하는가. 손이 떨려도 탭이 스크롤로 바뀌지 않는가.
- [ ] Settings → 런처 왼쪽에 설정 패널. 스위치 토글, 슬라이더(핀치 유지 드래그) 조절, 목록을 위아래로 끌어 스크롤
      (관성 포함). "Render scale"이 즉시 반영되는가. "Pinch start/release"로 핀치 감도를 맞출 수 있는가.
- [ ] Debug → 런처 오른쪽에 디버그 패널, 값이 0.5초마다 갱신(렌더/손/카메라 fps, 추적 상태, 머리 위치, 메모리).
- [ ] 패널 아래 막대를 잡아 끌면 패널이 따라오며 나를 향하는가. X 버튼으로 닫히는가. 오른쪽 아래 링을 끌면 커지거나
      작아지고, 놓으면 글자 크기는 그대로인 채 내용이 다시 배치되는가.
- [ ] Full Space → 패스스루가 하늘·바닥 그리드로 바뀌고 앞에 큐브 6개. 잡기·던지기 동작. 손바닥 위로 → 런처 →
      Home Space로 돌아오면 패널들이 그대로 있는가.
- [ ] Passthrough 타일이 공간별로 따로 켜고 끄는가. Recenter 후 런처가 다시 정면에 오는가.
- [ ] Input test 타일로 4단계 터치 패드가 열리는가. Exit 타일로 종료되는가.
- [ ] 패널 3개를 연 상태에서 렌더 60fps 유지(디버그 패널 render 값).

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
10. **머리 위치/회전 융합**: 회전은 항상 Cardboard(저지연, 50ms 예측). 위치는 ARCore 물리 카메라
    포즈에 카메라→머리 extrinsic(기본 x=+6.9cm, y=0, z=+9cm, 카메라 GL 좌표: x 오른쪽, y 위, z 사용자 쪽;
    Note8 후면 카메라가 가로 모드에서 화면 왼쪽 뒤에 있음)을 더한 값입니다. 두 좌표계 yaw 차이는
    머리가 느리게 돌 때(<25°/s)만 시정수 2.5s로 추적하고, 25° 넘게 어긋나면(재센터·재위치추정) 즉시 맞춥니다.
11. **위치 예측**: ARCore 프레임 속도(지수 평활)로 렌더 시점까지(최대 100ms) 외삽. 설정에서 끌 수 있음.
    한 프레임에 30cm 넘게 튀면 연속성 보정으로 흡수.
12. **패스스루**: 카메라 텍스처를 촬영 순간의 카메라 포즈 앞 2.5m(설정)에 월드 고정 쿼드로 그립니다.
    CPU 이미지(4:3)와 GPU 텍스처(16:9)의 크롭 차이는 `transformCoordinates2d`로 계산.
    시차 없는 단일 평면이라 가까운 물체는 양안 깊이가 맞지 않습니다(알려진 한계).
13. **ARCore 설정**: 30fps, 640x480 CPU 이미지 + 가장 작은 GPU 텍스처, 평면 감지·조명 추정·깊이 끔(CPU 절약),
    초점 AUTO(손이 가까워서). 바닥은 감지하지 않고 시작 머리 높이 기준(1.4m)으로 둡니다.
14. **세 번째 스트림 실패 시**: 캡처 세션 구성이 실패하면 앱 ImageReader 없이 다시 열어 6DoF/패스스루는 유지.
15. **폴백**: ARCore 미지원/설치 거부/세션 생성 실패 → Camera2(텍스처 1280x720 + YUV 640x480) + 3DoF.
16. **손 입력 이미지**: ARCore 3번째 스트림(또는 Camera2) YUV 640x480을 네이티브에서 RGBA로 변환해 Bitmap으로
    MediaPipe에 넣습니다. 가로 모드(ROTATION_90)에서 Note8 후면 센서(방향 90°) 이미지는 이미 똑바로 서 있으므로
    회전하지 않습니다. 동시에 한 프레임만 처리(진행 중이면 새 프레임은 버림)해 지연이 쌓이지 않게 합니다.
17. **손 3D 위치**: MediaPipe world landmarks(미터, 손 중심 기준 모양)를 손바닥 폭(검지 MCP 5 ↔ 새끼 MCP 17,
    기본 7.5cm)으로 스케일한 뒤, 2D 랜드마크에 재투영 오차가 최소가 되는 평행이동을 가중 선형 최소제곱으로 풉니다
    (손목·MCP 가중치 1, 손가락 끝 0.25). 깊이 8cm–2.5m 밖이면 버립니다. 합성 데이터로 오차 0을 확인했습니다.
    좌표는 그 프레임의 촬영 시각에 해당하는 카메라 포즈(PoseHistory 보간)로 월드에 변환합니다.
18. **왼손/오른손**: MediaPipe는 셀피(좌우 반전) 이미지를 가정하므로 후면 카메라에서는 라벨을 뒤바꿉니다.
    두 손이 같은 라벨이면 두 번째 손을 반대쪽으로 둡니다. MediaPipe 버전마다 `handedness()`/`handednesses()`
    이름이 달라 리플렉션으로 찾습니다.
19. **필터/예측**: 손목 위치는 One Euro(minCutoff 0.9Hz, beta 4), 관절 모양은 (2.5Hz, beta 12). 렌더 시점까지
    속도로 외삽(기본 30ms, 최대 80ms), 새 관측이 오면 45ms 시정수로 부드럽게 보정, 220ms 동안 관측이 없으면 추적 해제.
20. **Delegate**: GPU 먼저, 생성 실패 또는 런타임 오류 3회면 CPU로 재생성. 모델은 `float16/1` hand_landmarker.task를
    CI가 받아 APK `assets/models/`에 넣습니다(APK 검증 단계에서 존재 확인).
21. **핀치**: 필터된 3D 관절의 엄지 끝–검지 끝 거리. 2.0cm 미만에서 시작, 3.5cm 초과에서 해제(설정값).
    추적 시작 후 3프레임 이후에만 시작하고, 주먹이면 핀치를 끕니다.
22. **손 레이**: 어깨 추정(몸통 yaw는 머리 yaw를 ±30° 데드존 밖에서 즉시, 안에서는 1.5s로 따라감. 어깨는 머리 기준
    좌우 17cm, 아래 21cm, 뒤 6cm) → 검지 MCP 방향, 시작점은 손. 방향은 손 속도에 따라 적응형 평활(정지 시 90ms,
    빠를 때 15ms), 핀치 시작/해제 후 180ms는 250ms로 더 강하게 평활(핀치할 때 MCP가 움직여 레이가 튀는 것 방지).
    표시 조건: 손바닥이 얼굴 쪽이 아님, 머리에서 20cm 이상, 주먹·손바닥 위·직접 터치 근접·잡기 중이 아님.
23. **시선+핀치 라우팅**: 핀치가 **시작되는 순간** 그 손의 레이가 무언가를 가리키면 레이로, 아니면 머리 시선 포인터로
    보냅니다(핀치가 끝날 때까지 유지). 박스 버튼은 항상 시선. 핀치 중 레이가 새로 켜져도 눌림으로 치지 않습니다.
24. **직접 터치**: `InteractableComponent(acceptsDirectTouch = true)`인 Quad만. 10cm 안이면 근접(레이 숨김, 링 커서),
    앞쪽에서 1.2cm 이내로 들어오면 DOWN, 2.8cm 넘게 물러나면 UP. 단안 깊이 오차 때문에 표면 뒤 6cm까지는 터치 유지,
    뒤에서 나타난 손가락은 누르지 않습니다. 범위를 벗어나면 CANCEL.
25. **주먹/잡기**: 손가락 펴짐 = 손끝–MCP 거리 / 손바닥 길이(펴면 ~1.0, 핀치 검지 ~0.7, 주먹 ~0.4). 검지·중지 < 0.5와
    약지 또는 새끼 < 0.6이면 주먹, 검지 > 0.65 또는 중지 > 0.7이면 해제. 주먹 순간 손바닥 중심이 물체 경계구에서 7cm
    이내면 손에 붙여 잡고(손바닥 포즈 기준, 위치 30ms·회전 60ms 평활), 아니면 최근 0.35s 안에 레이가 가리킨 물체를
    레이에 붙여 잡습니다(손을 레이 방향으로 밀고 당긴 거리 ×3만큼 깊이 이동).
26. **던지기/물리**: 손을 펴서 놓으면 최근 120ms의 최고 손바닥 속도(추적을 잃어 놓친 경우 350ms), 레이 잡기는 ×2, 최대 7m/s.
    단순 물리: 중력, 바닥 y=0, 반발 0.38, 마찰, 바닥에서 가장 가까운 면으로 눕기. 한 번 잡은 큐브는 리셋 전까지 떠 있지 않습니다.
27. **손바닥 위로**: 손바닥 법선 y > 0.72(해제 0.5), 손을 편 상태로 0.5s 유지 → 한 번만 발동. 4단계에서는 퀵 메뉴(구슬 4개)를
    열고, 5단계에서 런처 패널로 바꿉니다. 손바닥 법선은 좌우 손에 따라 (검지MCP−손목)×(새끼MCP−손목) 부호를 바꿔 계산.
28. **터치 패드**: 4단계 입력 검증용 표면. 위쪽 = 스크롤(드래그+관성), 아래쪽 = 그리기, 막대 = 이동, 모서리 = 크기.
    5단계 View 패널이 같은 이벤트 모델(DOWN/MOVE/UP + uv)을 씁니다.
29. **패널 렌더링**: OES 텍스처 ← SurfaceTexture ← 비공개 VirtualDisplay(`OWN_CONTENT_ONLY`, 권한 불필요) ←
    Presentation(어두운 Material 테마)에 일반 Android View를 올립니다. 1000px = 1m, 200dpi(1.25배).
    런처 760×540px(0.76×0.54m), 설정 640×760, 디버그 600×520. 1.1–1.15m 원 위에 배치, 설정/디버그는 런처 기준
    좌/우 40°. 모서리 둥글림·호버 테두리는 OES 셰이더에서 처리.
30. **패널 입력**: 공간 InputEvent를 패널 픽셀 좌표의 MotionEvent(SOURCE_TOUCHSCREEN)로 바꿔 메인 스레드에서
    Presentation decor view에 전달. 패널당 동시에 한 포인터. 누른 뒤 14px 안의 움직임은 전달하지 않아
    (손 레이/단안 깊이 떨림) 탭이 스크롤로 바뀌지 않게 합니다. 호버는 마우스 hover 이벤트로 보내 state_hovered 배경을 씁니다.
    포커스는 막았습니다(FOCUS_BLOCK_DESCENDANTS). 키보드(IME) 입력은 아직 지원하지 않습니다.
31. **패널 크기 조절**: 모서리를 끄는 동안은 확대/축소로 보이고, 놓으면 같은 비율로 픽셀 크기를 바꿔
    (VirtualDisplay.resize) 글자 크기는 유지한 채 내용이 다시 배치됩니다. 360–1400px.
32. **Home/Full Space**: Home = 패널(설정·디버그·입력 테스트) + 패스스루(기본 켬). Full = 하늘·바닥 그리드
    (패스스루 기본 끔) + 현재 시선 방향 앞에 큐브. 패스스루 설정은 공간별로 기억. 런처는 두 공간 모두에서 쓰는 시스템
    패널이고, 설정/디버그를 열면 Home Space로 돌아갑니다. Recenter 후 런처를 정면에 다시 놓습니다.
33. **SceneCore 대응**: Entity/PanelEntity/InteractableComponent/InputEvent/SpatialEnvironment는 같은 이름의
    SceneCore 개념에, `Shell.requestFullSpaceMode/requestHomeSpaceMode`는 SceneCore의 Full/Home Space 요청에 대응.
    패널 내용은 `PanelContent`(View 생성)로 분리되어 SceneCore PanelEntity로 옮길 때 그대로 쓸 수 있습니다.
34. **GL 컨텍스트 재생성**: 패널 텍스처/SurfaceTexture를 다시 만들고 `VirtualDisplay.setSurface`로 새 Surface에 연결.
    4단계 퀵 메뉴는 런처로 대체되어 삭제했습니다.
