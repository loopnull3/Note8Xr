# note8vr — Galaxy Z Flip5 (One UI 9) 자체 VR 런타임

Galaxy Z Flip5(SM-F731x, One UI 9 / Android 17)를 펼쳐서 일반 VR 박스에 끼워 쓰는 독립 VR 앱입니다.
처음 대상이던 Galaxy Note8(SM-N950N)과 Galaxy S26 / S26+ / S26 Ultra도 기기 프로필로 지원합니다(모델 번호로 자동 인식).
Google Cardboard SDK로 렌즈 왜곡과 3DoF 머리 추적을 처리하고, ARCore로 6DoF 위치를,
MediaPipe로 양손을 추적하며, Android XR과 같은 방식의 공간 UI(Home Space / Full Space,
시선+핀치, 손 레이)로 조작합니다.

> 진행 상황: **6단계 모두 완료 + Galaxy Z Flip5 / One UI 9 대응** — 스테레오/3DoF/QR → ARCore 6DoF·패스스루 →
> 양손 3D 추적 → 입력 모델 → 공간 UI 셸 → 루트 옵션·디버그 HUD·발열 대응 → Flip5(펀치홀, 120Hz 패널, 힌지,
> Snapdragon/Adreno, Android 17 발열 API) → 손 추적 개선(원근 보정, 칼만 필터·전체 지연 보상, 좌우 손 트랙 유지,
> 뼈 길이 고정, 60fps 카메라, 초광각 모드, 시야 테두리 힌트). 각 단계의 "기기에서 확인할 것"은 아래에 있습니다.

## 조작법

| 동작 | 방법 |
|---|---|
| 선택(시선) | 보는 곳의 레티클 + 엄지·검지 핀치(손 레이가 아무것도 안 가리킬 때) 또는 VR 박스 버튼 |
| 선택(손 레이) | 손등을 앞으로 해서 손을 들면 레이가 나옴 → 가리키고 핀치 |
| 드래그·스크롤 | 핀치(또는 버튼)를 유지한 채 이동 |
| 직접 터치 | 가까운 패널을 검지 끝으로 누름(10cm 안에서 링 커서 표시) |
| 잡기·던지기 | 큐브 근처에서 주먹(먼 큐브는 레이로 가리킨 채 주먹) → 휘두르며 손을 펴기 |
| 런처 | 손바닥을 위로 0.5초 / 화면 하단 톱니바퀴 → "Launcher" |
| 패널 이동·크기·닫기 | 패널 아래 막대 끌기 / 오른쪽 아래 링 끌기 / 막대 옆 X |
| Home ↔ Full Space | 런처의 "Full Space" / "Home Space" 타일 |

모든 설정(핀치 거리, 카메라 오프셋, 손바닥 폭, 렌더 배율, 루트 옵션 등)은 런처 → Settings 패널에서 바꿉니다.

**기본값은 모든 기능 켬**입니다(손 추적·레이·시선 핀치·직접 터치·잡기·손바닥 런처, 초광각 손 카메라, 카메라 60fps,
루트 성능·화면 옵션, 발열 대응). 디버그용 "Show 2D landmarks"만 꺼져 있습니다. 단, **초광각 손 카메라가 켜져 있고
폰이 초광각을 앱에 공개하면 머리 추적은 3DoF**입니다(ARCore와 함께 쓸 수 없음). 걸어 다니는 6DoF가 필요하면
Settings → Hands → **Ultra-wide hand camera**를 끄세요(앱 재시작). 초광각을 공개하지 않는 폰은 자동으로 ARCore 6DoF.

## Galaxy Z Flip5 준비

- **완전히 펴서** 끼웁니다. 화면을 볼 때 **Flex Window(커버 화면)가 있는 쪽이 왼쪽**(앱은 가로 고정이라
  반대로 끼우면 영상이 뒤집힙니다). 접히는 선이 화면 중앙의 흰 세로선(두 눈 경계)과 겹치면 됩니다.
  덜 펴져 있으면 런처 상단에 `⚠ unfold flat (xx°)`가 뜹니다.
- **카메라 창**: 이 자세에서 후면 카메라는 뒷면 **위쪽 가장자리, 접히는 선 근처**에 있습니다(앞에서 보면 중앙에서
  약 2cm 왼쪽, 뒤에서 보면 약 2cm 오른쪽). VR 박스 앞 덮개가 이 부분을 가리면 패스스루·6DoF·손 추적이 모두
  안 되므로 덮개를 열거나 그 자리에 창을 냅니다.
- **카메라 컷아웃**: 설정 → 디스플레이 → 전체 화면 앱(카메라 컷아웃)에서 note8vr에 "카메라 컷아웃 숨기기"를
  켜지 마세요. 디버그 패널 `display` 줄에 `NOT FULL SCREEN`이 보이면 이 설정을 확인합니다.
- **주사율**: 앱이 60Hz를 요청하므로 "모션 부드럽게 표시"는 그대로 둬도 됩니다(루트가 있으면 VR 중에는
  표준(60Hz)으로 바꿨다가 나갈 때 되돌립니다).
- **ARCore**: Google Play 서비스 AR이 필요합니다(첫 실행 때 설치 안내). 지원되지 않으면 자동으로 3DoF로 동작합니다.
- **루트는 선택**입니다. 없으면 루트 옵션만 꺼지고 나머지는 모두 동작합니다.

## 손 추적 잘 쓰는 법

손은 휴대폰 **후면 카메라 한 개**로 봅니다. 헤드셋처럼 아래쪽·옆까지 보지 못하므로:

- 손을 **가슴~얼굴 높이, 몸 앞 30–60cm**에 두세요. 손이 카메라 시야 가장자리에 가까워지거나 벗어나면
  팔 길이 거리에 **시야 테두리**가 잠깐 보이고, 손이 나간 쪽 변이 파랗게 빛납니다.
- **Ultra-wide hand camera**(기본 켬)는 초광각 카메라로 손을 봐서 손을 아래로 내려도 잡힙니다(손 범위가 훨씬 넓음).
  대신 ARCore를 쓸 수 없어 머리 추적이 3DoF가 됩니다. 6DoF가 더 중요하면 Settings → Hands에서 끄세요.
- 밝은 곳이 좋습니다. 어두우면 셔터가 길어져 빠른 손이 번집니다(카메라는 고정 프레임레이트라 셔터가
  1프레임보다 길어지지는 않음).
- Settings → Hands → **Palm width**를 자기 손바닥 폭(검지 뿌리~새끼 뿌리, 보통 7–8.5cm)으로 맞추면 깊이가 정확해집니다.
- 손이 출렁이면 Hand prediction을 낮추고(예: 60ms), 늦게 따라오면 높입니다(기본 100ms).

## 이 폰에서 되는 것 확인 (Device check)

카메라로 할 수 있는 일은 폰마다 다르고 제조사 문서에도 없습니다. 앱이 시작할 때 직접 확인해서
Settings 맨 위 **Device check**에 보여 줍니다:

| 줄 | 의미 |
|---|---|
| `Ultra-wide: YES, own camera id N` | 앱이 초광각을 바로 쓸 수 있음(Ultra-wide hand camera 동작) |
| `Ultra-wide: HIDDEN …` / `via zoom 0.60x` | 초광각은 있지만 숨은 물리 카메라 또는 줌으로만 접근 가능 — 아직 앱이 이 경로를 쓰지 않음 |
| `Ultra-wide: NOT available` | 앱이 초광각을 쓸 수 없음(자동으로 ARCore 6DoF) |
| `Two back cameras at once: YES` | 후면 카메라 두 대를 동시에 열 수 있음 → 6DoF + 초광각 손을 함께 쓸 가능성 |
| `Depth (ToF) camera: YES` | 깊이 센서가 있음 → 손 깊이를 추정이 아니라 실측할 수 있음 |
| `ARCore: … Depth API … ToF …` | ARCore가 쓰는 카메라와 깊이 지원 |

전체 보고서는 **다운로드 폴더의 `note8vr_camera_check.txt`**(Android 9 이하는 앱 전용 폴더)와
`adb logcat -s note8vr.Probe`에 있습니다. 이 파일을 보내 주면 그 폰에서 가능한 경로를 바로 넣을 수 있습니다.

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
- 고정 버전: Gradle 8.11.1(wrapper), AGP 8.7.3, Kotlin 2.0.21, NDK 27.2.12479018, CMake 3.22.1,
  ARCore 1.46.0, MediaPipe tasks-vision 0.10.20, libsu 6.0.0 (`gradle/libs.versions.toml`),
  Cardboard SDK 태그 v1.26.0·손 모델 URL(`scripts/deps.env`)
- APK 검증(`scripts/verify_apk.sh`): 매니페스트의 모든 Activity 클래스가 dex에 있는지, 네이티브 라이브러리와
  손 모델이 들어 있는지 확인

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
  DeviceProfile.kt         기기별 기본값(Flip5 / Note8 / 기타): 카메라 오프셋, 렌더 배율, 루트 기본값
  xr/                      Entity / Component / PanelEntity / SpatialEnvironment / XrScene / Physics
                           (SceneCore와 같은 개념)
  input/                   SpatialPointer, InputSystem(hover/down/move/up + capture), 레티클/레이,
                           HandGestures(핀치·주먹·손바닥), HandRay(어깨 추정), DirectTouch, HandInteraction(잡기·던지기)
  content/                 데모 큐브(잡기·던지기), 터치 패드(입력 테스트)
  panel/                   PanelSurface(VirtualDisplay+Presentation → OES 텍스처), PanelHost, PanelContent
  shell/                   Shell(Home/Full Space, 패널 배치), 런처·설정·디버그 패널(일반 Android View)
  tracking/                ARCore(Shared Camera) / Camera2 폴백, HeadPoseFusion(6DoF), 패스스루 쿼드
  hands/                   MediaPipe HandLandmarker, 2D→3D 리프팅(원근 보정), 손 트랙 연결(HandAssociation),
                           RayKalman(깊이 방향 이방성 칼만)+뼈 길이 고정(HandSlot), 시야 테두리 힌트, 손 렌더
  math/                    Vec3 / Quat / Pose / Ray
  render/                  NativeBridge(JNI), DrawList, VrRenderer
  system/                  RootController(libsu: governor·화면 설정 적용/복원), ThermalMonitor(발열 단계),
                           HingeMonitor(폴더블 힌지 각도), CameraProbe(카메라 기능 확인 → Device check)
cardboard/                 Cardboard SDK의 Java/proto 부분을 빌드하는 Gradle 모듈
```

렌더 경로: Kotlin이 매 프레임 `DrawList`(draw 레코드 배열, direct FloatBuffer)를 만들고
JNI 한 번으로 넘기면, C++가 왼쪽/오른쪽 눈 FBO에 각각 그린 뒤
`CardboardDistortionRenderer_renderEyeToDisplay`로 화면에 왜곡 출력합니다.

## 단계별 진행 / 기기에서 확인할 것

각 단계 목록은 그 단계에서 추가된 기능 기준입니다. 5단계부터 시작 화면은 패스스루 위 런처이고,
1–4단계의 큐브 관련 항목은 런처 → **Full Space**에서, 터치 패드는 런처 → **Input test**에서 확인합니다.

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
      (초광각을 앱에 공개하는 폰은 먼저 Settings → Hands → Ultra-wide hand camera를 끔 — 기본은 켬)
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

### 6단계 — 루트 옵션 · 디버그 HUD · 발열 대응

기기에서 확인할 것:
- [ ] 첫 실행 시 Magisk 루트 요청이 뜨는가(허용). 설정 패널 "System (root)"에
      `available · session tweaks applied`가 표시되는가. 루트가 없으면 `not available (root options disabled)`.
- [ ] VR 중 `su -c cat /sys/devices/system/cpu/cpufreq/policy*/scaling_governor`가 `performance`,
      `su -c cat /sys/kernel/gpu/gpu_governor`가 performance/Booster인가. 앱을 나가면(홈 버튼) 원래 값
      (보통 `schedutil`/`interactive`, GPU `Default`)으로 돌아오는가. `adb logcat -s note8vr.Root`.
- [ ] VR 중 `settings get system screen_brightness_mode`가 0, `screen_off_timeout`이 2147483647이고,
      나가면 원래 값으로 돌아오는가.
- [ ] 앱을 강제 종료(`am force-stop dev.note8vr`)한 뒤 다시 실행하면 이전 값이 먼저 복원되는가(로그 `restored N values`).
- [ ] 디버그 패널에 render/hands fps, 추적 상태, `thermal NORMAL battery xx.x°C soc xx°C`, `governor cpu …· gpu …`,
      root 상태가 표시되는가.
- [ ] 오래 쓰거나 기기를 데우면 `adb logcat -s note8vr.Thermal`에 `thermal NORMAL -> WARM …`이 찍히고,
      디버그 패널 `limits:`에 손 fps·해상도·렌더 배율 제한이 표시되며 손 fps가 20 → 15 → 10으로 내려가는가.
      식으면 1.5°C 여유를 두고 다시 올라가는가.
- [ ] **30분 연속 사용**: 크래시 없이 렌더 60fps(발열 단계에 따라 배율만 낮아짐), 손 15fps 이상 유지되는가.
      디버그 패널 memory가 계속 증가하지 않는가.

### 7단계 — Galaxy Z Flip5 / One UI 9 대응

기기에서 확인할 것:
- [ ] `su -c pm install -r -d …`로 설치되고 실행되는가. 디버그 패널 첫 줄이 `device Galaxy Z Flip5`,
      다음 줄이 `SM-F731N · One UI 9.0 · Android 17 (SDK 37)`처럼 나오는가(설정 패널 맨 위에도 표시).
- [ ] 디버그 패널 `display 2640x1080 60 Hz, surface 2640x1080`. `NOT FULL SCREEN`이면 위 "카메라 컷아웃" 설정 확인.
      `adb logcat -s note8vr`의 `display modes …, requested 2640x1080@60`, `surface 2640x1080, display 2640x1080 @60.0 Hz, dpi …`.
- [ ] 박스 버튼(화면 터치)을 눌러도 60Hz가 유지되는가(`display … 60 Hz`). 깜빡임·떨림이 없는가.
- [ ] QR 스캔 후 박스에 끼웠을 때 두 눈 영상이 하나로 합쳐 보이는가. 접히는 선이 두 눈 경계에 있어 거의 안 보이는가.
- [ ] 완전히 펴면 디버그 패널 `hinge 180° flat`, 조금 접으면 `NOT FLAT`과 런처 상단 `⚠ unfold flat (xx°)`가 뜨는가
      (`adb logcat -s note8vr.Hinge`).
- [ ] 박스 덮개를 연(창을 낸) 상태에서 패스스루가 보이고, Ultra-wide hand camera를 끄면 6DoF가 되는가.
- [ ] 6DoF 오프셋: 제자리에서 고개만 좌우·위아래로 돌릴 때 패널과 큐브가 제자리에 있는가. 세상이 같이 미끄러지면
      Settings → Camera to eyes offset을 조정(기본 X +2.0 / Y −2.3 / Z +8.8cm, "Reset to Galaxy Z Flip5 default"로 복귀).
- [ ] `adb logcat -s note8vr.Hands`가 `HandLandmarker ready on GPU`(Adreno 740)이고 NORMAL에서 손 25fps 이상인가.
- [ ] 디버그 패널 `thermal NORMAL batt xx.x°C headroom 0.xx sys none`처럼 headroom 숫자가 나오는가(NaN이면 SoC
      zone 온도로 대체). 오래 쓰면 headroom이 오르면서 WARM/HOT으로 바뀌는가(`note8vr.Thermal`).
- [ ] (루트) Performance governors를 켜면 VR 중 `su -c cat /sys/class/kgsl/kgsl-3d0/devfreq/governor`가
      `performance`이고 나가면 원래 값(보통 `msm-adreno-tz`)으로 돌아오는가. 모든 기기 기본 켬.
- [ ] (루트) VR 중 `settings get secure refresh_rate_mode`가 0이고 나가면 원래 값으로 돌아오는가.
- [ ] **30분 연속 사용**(Flip5): 크래시 없이 렌더 60fps, 손 15fps 이상. 발열이 오르면 손 fps → 렌더 배율 순서로 낮아지는가.

### 8단계 — 손 추적 개선

기기에서 확인할 것:
- [ ] 디버그 패널 `camera xx.x/60 fps`(60fps 구성이 있으면 60, 없으면 30) — `adb logcat -s note8vr.ArCore`의
      `Camera configs: 60 fps available / not offered`와 `Camera config: … fps [60, 60]`. 60에서 세션 구성이 실패하면
      30으로 자동 재시도(`capture session configure failed … 60 fps` 다음 `fps [30, 30]`)하고 손 추적은 유지되는가.
- [ ] 디버그 패널 `hands xx/60 fps GPU infer xx ms`, `cam->result`, `cam->display`(보통 90–130ms)가 나오고 `(est.)`가
      없는가(`(est.)`면 카메라 타임스탬프가 BOOTTIME이 아니라서 지연을 추정 중).
- [ ] 손을 가만히 들고 있을 때 떨림이 이전보다 적은가(특히 앞뒤 방향). 빠르게 휘둘렀다 멈출 때 손이 덜 늦고
      너무 튀어나가지 않는가. 튀면 Hand prediction을 낮춤.
- [ ] 화면 가장자리 쪽(시야 30°쯤 옆·위아래)에 둔 손의 방향·깊이가 가운데와 같게 맞는가(원근 보정).
- [ ] 두 손을 교차하거나 빨리 움직여도 왼손/오른손 색(파랑/주황)이 바뀌지 않는가. 디버그 `swaps`는 거의 0이어야 함.
- [ ] 손가락 길이가 프레임마다 늘었다 줄었다 하지 않는가(뼈 길이 고정). 핀치가 더 안정적으로 걸리는가.
- [ ] 손을 시야 밖으로 빼면 시야 테두리가 보이고 나간 쪽 변이 파랗게 빛났다가 1.5초 안에 사라지는가.
      디버그 `lost: edge N / in view M` — in view가 크면 시야 안에서 놓치는 것(조명·속도 문제).
- [ ] `detect xx%`: 손을 시야 안에 두었을 때 90% 이상인가.
- [ ] 첫 실행(Ultra-wide hand camera 기본 켬) 상태가 `3DoF (ultra-wide 1xx° hand camera)`, 디버그 `img 1280x960
      ultra-wide 1xx°`인가(`adb logcat -s note8vr.Camera2`의 `back cameras: …`). 손을 허리 높이로 내려도 잡히는가.
      초광각을 앱에 공개하지 않는 폰이면 `note8vr.Tracking` 로그에 `ultra-wide hand camera requested but not exposed:
      keeping ARCore`가 찍히고 ARCore 6DoF(`img … main`)로 동작하는가. 끄면 앱이 재시작되고 ARCore 6DoF가 되는가.
- [ ] 발열 단계에 따라 손 fps가 60 → 40 → 30 → 20(Flip5)으로 내려가는가.

### 9단계 — 기기 확인(Device check) + Galaxy S26 프로필

기기에서 확인할 것:
- [ ] Settings 맨 위 Device check에 `checking cameras…`가 잠깐 뒤 결과 4줄 + `ARCore: camera 0 · Depth API …`로 바뀌는가.
- [ ] 다운로드 폴더에 `note8vr_camera_check.txt`가 생기고, 다시 실행하면 새 내용으로 바뀌는가(파일이 늘어나지 않음).
- [ ] `adb logcat -s note8vr.Probe`에 카메라마다 `[id] back  LEVEL_3  fov …°  focal … mm`, 동시 카메라 조합,
      `--- result ---`가 찍히는가.
- [ ] (S26 시리즈) Settings 둘째 줄이 `Galaxy S26` / `Galaxy S26+` / `Galaxy S26 Ultra`인가. 6DoF에서 고개만 돌릴 때
      세상이 미끄러지면 Camera to eyes offset을 조정(기본값은 추정치).
- [ ] (S26 / S26+ 엑시노스) `adb logcat -s note8vr.Hands`가 `ready on GPU`인가, CPU로 떨어지는가(Xclipse GPU).

## 알려진 한계

- 패스스루는 단일 평면(기본 2.5m)이라 가까운 물체의 양안 시차가 맞지 않습니다(카메라 1개).
- 손 깊이는 단안 추정(손바닥 폭 가정)이라 수 cm 오차가 있습니다. 손바닥 폭을 실제 값으로 맞추면 좋아집니다.
- 패널 텍스트 입력(IME)은 지원하지 않습니다.
- 카메라 화각 밖(아래쪽·옆)의 손은 추적되지 않습니다. 레이를 쓸 때는 손을 시야 앞쪽에 두세요
  (시야 테두리 힌트, 초광각 모드 참고).
- **Quest 3와의 차이**: Quest 3는 넓은 화각의 추적 카메라 여러 대(스테레오)와 전용 칩·학습 모델로 손을 봅니다.
  이 앱은 휴대폰 후면 카메라 하나(단안)라 다음은 하드웨어적으로 따라갈 수 없습니다: 손을 볼 수 있는 범위(특히 아래쪽),
  스테레오 깊이(여기는 손바닥 크기로 추정 → 수 cm 오차), 손가락이 서로 가릴 때의 추정, 어두운 곳.
  대신 지연(전체 보상), 떨림(깊이 방향 필터), 좌우 손 뒤바뀜, 원근 왜곡, 손가락 길이 흔들림은 이번 개선으로 줄였습니다.
- Cardboard SDK의 QR 스캐너는 Google Play 서비스의 (지원 종료된) Mobile Vision 바코드 API를 씁니다.
  One UI 9에서 스캔이 안 되면 건너뛰면 Cardboard v1 기본 파라미터로 동작합니다.
- Flip5 카메라 위치(오프셋 기본값)는 사양과 사진으로 추정한 값입니다(±1cm). 기기에서 한 번 맞추는 것을 권장합니다.
  S26 시리즈 값은 본체 크기와 일반적인 렌즈 배치로 추정해 오차가 더 클 수 있습니다(±1.5cm).
- **휴대폰 깊이 센서**: ARCore 기기 목록에서 후면 ToF(깊이 센서)가 있는 폰은 2019–2020년 모델뿐입니다(Galaxy S10 5G,
  Note10+, A80, S20+, S20 Ultra, LG V60, AQUOS R5G). Galaxy S25/S26·Pixel 10은 소프트웨어 Depth API만 있어
  움직이는 손의 깊이에는 쓸 수 없습니다. 그래서 최신 폰에서도 손 깊이는 추정입니다.

## 문제 해결

- 화면이 검고 아무것도 안 보임: `adb logcat -s note8vr`에서 GL/Cardboard 오류 확인. QR을 다시 스캔(톱니바퀴).
- 패스스루가 안 보임: 카메라 권한 확인. `note8vr.ArCore`/`note8vr.Camera2` 로그. 톱니바퀴 → ARCore 끄기로 Camera2 폴백 확인.
- 손이 자주 끊김: 디버그 `lost: edge`가 크면 손이 시야 밖으로 나가는 것(시야 테두리 힌트를 보며 손 위치 조정,
  또는 Ultra-wide hand camera). `in view`가 크면 조명을 밝게 하고 Camera 60 fps를 켜 보세요.
- 손이 안 잡힘: 디버그 패널 hands fps가 0이면 `note8vr.Hands` 로그(`HandLandmarker ready on …`, 오류).
  ARCore 3번째 스트림이 거부되면(`app image stream: false`) 설정에서 ARCore를 끄면 Camera2로 손 추적이 됩니다.
- 손 위치가 실제와 어긋남: Settings → Camera to eyes offset(X/Y/Z), Palm width 조정.
- (Flip5) 영상이 한쪽으로 밀려 있거나 한쪽에 검은 띠: 디버그 패널 `display` 줄 확인 → `NOT FULL SCREEN`이면
  전체 화면 앱(카메라 컷아웃) 설정. 양쪽 초점이 다르거나 영상이 기울어 보이면 힌지를 끝까지 펴세요.
- (Flip5) 패스스루가 검거나 6DoF가 안 됨: VR 박스 덮개가 카메라(뒷면 위쪽, 접히는 선 근처)를 가리는지 확인.
- 걸어도 위치가 안 바뀜(3DoF): 상태가 `3DoF (ultra-wide … hand camera)`면 Settings → Hands → Ultra-wide hand camera를
  끄세요(기본 켬). ARCore 6DoF로 재시작합니다.

## Decisions

모호한 부분은 아래처럼 결정했습니다.

1. **Cardboard SDK 포함 방식**: 소스를 모듈로 포함. CI가 `scripts/deps.env`의 고정 태그로
   `googlevr/cardboard`를 clone하고, Java/proto는 `:cardboard` Gradle 모듈이, 네이티브
   (`libGfxPluginCardboard.so`)는 앱 CMake가 `add_subdirectory`로 빌드합니다. 저장소에는
   커밋하지 않습니다(라이선스는 Apache 2.0).
2. **ABI**: Flip5와 Note8 모두 64비트이므로 `arm64-v8a`만 빌드합니다(APK 크기·빌드 시간 절감).
3. **서명**: 매 CI 빌드마다 디버그 키가 달라지면 `pm install -r`이 실패하므로 고정 디버그 키스토어를
   저장소에 커밋했습니다(비밀 키가 아닌 공용 디버그 키 용도).
4. **versionCode**: `GITHUB_RUN_NUMBER`. 태그 빌드는 `versionName`이 태그명(`v` 제외).
5. **시간 기준**: Cardboard 헤드트래커 예측 시각은 `CLOCK_BOOTTIME`(센서 타임스탬프와 같은 시계),
   기본 예측 50ms.
6. **눈 렌더 타깃**: 눈마다 별도 텍스처+FBO. 해상도 = 화면 절반 × `renderScale`(기본 0.85, Flip5 1.0).
   `GL_EXT_multisampled_render_to_texture`가 있으면 4x MSAA(Mali는 타일 메모리에서 처리되어 저렴),
   없거나 FBO가 불완전하면 MSAA 없이 재시도합니다. 깊이 버퍼는 프레임마다 invalidate합니다.
7. **월드 좌표**: Y-up, 원점은 바닥. 머리 높이 기본 1.4m(설정에서 변경). -Z가 정면.
8. **Cardboard 버튼**: 화면 터치 down/up을 시선 포인터의 press/release로 사용(드래그 가능).
9. **오버레이 UI**: Cardboard 앱처럼 화면 중앙 구분선과 하단 톱니바퀴(QR 재스캔, 재센터, 종료).
10. **머리 위치/회전 융합**: 회전은 항상 Cardboard(저지연, 50ms 예측). 위치는 ARCore 물리 카메라
    포즈에 카메라→머리 extrinsic(카메라 GL 좌표: x 오른쪽, y 위, z 사용자 쪽; 기본값은 기기 프로필 — Note8은
    x=+6.9cm, y=0, z=+9cm(후면 카메라가 가로 모드에서 화면 왼쪽 뒤), Flip5는 42번)을 더한 값입니다. 두 좌표계 yaw 차이는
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
    MediaPipe에 넣습니다. 가로 모드(ROTATION_90)에서 후면 센서(일반적인 방향 90°, Note8·Flip5 동일) 이미지는 이미 똑바로 서 있으므로
    회전하지 않습니다. 동시에 한 프레임만 처리(진행 중이면 새 프레임은 버림)해 지연이 쌓이지 않게 합니다.
17. **손 3D 위치**: MediaPipe world landmarks(미터, 손 중심 기준 모양)를 손바닥 폭(검지 MCP 5 ↔ 새끼 MCP 17,
    기본 7.5cm)으로 스케일한 뒤, 2D 랜드마크에 재투영 오차가 최소가 되는 평행이동을 가중 선형 최소제곱으로 풉니다
    (손목·MCP 가중치 1, 손가락 끝 0.25). 깊이 8cm–2.5m 밖이면 버립니다. 합성 데이터로 오차 0을 확인했습니다.
    좌표는 그 프레임의 촬영 시각에 해당하는 카메라 포즈(PoseHistory 보간)로 월드에 변환합니다.
18. **왼손/오른손**: MediaPipe는 셀피(좌우 반전) 이미지를 가정하므로 후면 카메라에서는 라벨을 뒤바꿉니다.
    두 손이 같은 라벨이면 두 번째 손을 반대쪽으로 둡니다. MediaPipe 버전마다 `handedness()`/`handednesses()`
    이름이 달라 리플렉션으로 찾습니다.
19. **필터/예측**: (처음 버전) 손목 One Euro + 속도 외삽 30ms. 8단계에서 칼만 필터와 전체 지연 보상으로
    바꿨습니다(51–52번). 관절 모양은 One Euro(2.5Hz, beta 12) 그대로, 새 관측이 오면 45ms 시정수로 부드럽게 보정,
    220ms 동안 관측이 없으면 추적 해제.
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
    런처 760×540px(0.76×0.54m), 설정 640×760, 디버그 640×700(스크롤). 1.1–1.15m 원 위에 배치, 설정/디버그는 런처 기준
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
35. **루트 옵션**: libsu로 백그라운드 스레드에서 실행(첫 세션에 Magisk 허용 창). onResume에 적용, onPause에 복원.
    바꾸기 전 원래 값을 SharedPreferences에 저장해 두고, 앱이 비정상 종료되면 다음 시작 때 먼저 복원합니다.
    CPU: 모든 cpufreq policy의 `scaling_governor` → performance(사용 가능 목록에 있을 때).
    GPU(삼성 Exynos Mali): `/sys/kernel/gpu/gpu_governor` → performance, 없으면 Booster, `gpu_min_clock` = `gpu_max_clock`.
    그 밖의 devfreq GPU(이름에 mali/gpu) → performance. 화면: `screen_off_timeout`=2147483647,
    `screen_brightness_mode`=0, `peak/min_refresh_rate`=60(Note8은 60Hz 고정 패널이라 사실상 무변화).
    Flip5(Snapdragon/Adreno)에서 바뀐 점은 45번.
    설정에서 끄고 켜면 즉시 복원/재적용. 루트가 없으면 이 옵션들은 비활성이고, 60Hz는 루트 없이
    `preferredDisplayModeId`로만 요청하며 화면은 `FLAG_KEEP_SCREEN_ON`으로 켜 둡니다.
36. **발열 대응**: 2초마다 배터리 온도(ACTION_BATTERY_CHANGED)와 가장 뜨거운 CPU/GPU thermal zone을 읽어
    배터리 40/43/46°C 또는 SoC 72/82/90°C에서 WARM/HOT/CRITICAL(내려올 때 1.5°C 히스테리시스).
    WARM: 손 20fps·절반 해상도(320×240 처리). HOT: 손 15fps, 렌더 배율 ≤0.75, MSAA ≤2.
    (8단계부터 손 fps는 기기 최대값의 비율: Note8 30/20/15/10, Flip5 60/40/30/20 — 57번)
    CRITICAL: 손 10fps, 배율 ≤0.65, MSAA 끔. "카메라 해상도 하향"은 손 처리 해상도를 절반으로 낮추는 방식입니다.
    ARCore 카메라 설정을 바꾸려면 세션을 다시 시작해야 하고 그동안 추적이 끊기므로 640×480 스트림은 유지합니다.
    커널 자체의 열 제한은 그 위에서 그대로 동작합니다. Android 10+/11+의 시스템 발열 API는 46번.
37. **디버그 HUD**: 머리에 고정된 HUD 대신 Home Space의 디버그 패널로 둡니다(시야를 가리지 않고 옮기거나 닫을 수 있음).
    0.5초마다 갱신, governor 요약은 3초마다 읽습니다.
38. **안정성(30분)**: 손 추적은 동시에 한 프레임만 처리하고 버퍼·Bitmap을 재사용, draw list는 고정 크기 direct buffer,
    패널은 보일 때만 갱신, MotionEvent는 즉시 recycle. 발열 단계가 올라가면 렌더 배율부터 낮춰 60fps를 우선합니다.
39. **Release**: `v*` 태그를 push하면 같은 디버그 서명 APK가 `note8vr-debug.apk`로 Release에 붙습니다
    (`git tag v0.1.0 && git push origin v0.1.0`). versionName = 태그명(`v` 제외).
40. **대상 기기 변경**: 주 대상을 Galaxy Z Flip5(SM-F731x, Snapdragon 8 Gen 2 / Adreno 740, 6.7" 2640×1080 120Hz,
    One UI 9 / Android 17)로 바꿨습니다. 패키지·applicationId(`dev.note8vr`)·저장소 이름은 그대로 둡니다
    (바꾸면 기존 설치 위에 `pm install -r`로 덮어쓸 수 없고 설정·스크립트가 모두 바뀜). Note8은 프로필로 계속 지원합니다.
41. **기기 프로필**: `Build.MODEL`이 `SM-F731`로 시작(또는 `Build.DEVICE` `b5q`)하면 Flip5, `SM-N950`이면 Note8,
    그 밖은 Note8과 같은 기본값. 프로필은 **기본값만** 정합니다. 사용자가 바꾼 값은 저장되어 그대로 우선하며,
    카메라 오프셋은 설정 패널의 "Reset to … default"로 프로필 값으로 되돌릴 수 있습니다.
42. **Flip5 카메라 오프셋**: 가로 모드(위쪽이 왼쪽)로 펼쳤을 때 후면 카메라는 Flex Window 아래쪽, 힌지 바로 옆에 있어
    화면 기준 중앙에서 약 2cm 왼쪽·2.3cm 위, 두께 6.9mm. 그래서 머리 중심 = 카메라 기준 x +2.0cm, y −2.3cm,
    z +8.8cm(Note8보다 1.7mm 얇음). 사양·사진으로 추정한 값이라 오차가 ±1cm 있을 수 있습니다(7단계 확인 항목).
43. **디스플레이 컷아웃**: Flip5 안쪽 화면은 펀치홀이 있어 기본 모드에서는 가로 화면의 그쪽 짧은 변이 레터박스됩니다.
    그러면 GL 화면이 2640px보다 좁고 한쪽으로 밀려 렌즈 중심과 어긋나므로 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`
    (API 30+, 28–29는 `SHORT_EDGES`)로 화면 전체에 그립니다. 펀치홀은 한쪽 눈 바깥쪽 가장자리라 거의 안 보입니다.
    로그와 디버그 패널에서 GL surface와 실제 화면 크기를 비교해 보여 줍니다.
44. **60Hz 고정(120Hz 패널)**: 루트 없이 `preferredDisplayModeId`(+`preferredRefreshRate`)로 60Hz 모드를 고르고,
    GL Surface에 `setFrameRate(60, FIXED_SOURCE, CHANGE_FRAME_RATE_ALWAYS)`를, Android 15+에서는 터치 부스트를 끕니다
    (`Window.setFrameRateBoostOnTouchEnabled(false)`; compileSdk 34라 리플렉션 호출). 터치 부스트가 켜져 있으면
    박스 버튼(화면 터치)마다 120Hz로 바뀌어 프레임 간격이 흔들립니다. 120Hz 옵션은 두지 않았습니다: 사양의 목표가
    60fps이고, 작은 Flip 본체에서 GPU 부하·발열이 두 배가 되며 손 입력 평활 값은 60Hz 기준으로 맞췄기 때문입니다.
45. **루트 옵션(Flip5)**: GPU는 Adreno kgsl devfreq(`/sys/class/devfreq/*kgsl-3d0*`, 기본 `msm-adreno-tz`) →
    performance, 삼성 `/sys/kernel/gpu`가 있으면 그것도. GPU 버스(`gpubw`)는 건드리지 않습니다. 이 두 경로는 같은 값을
    가리킬 수 있어 한쪽을 쓴 뒤 다른 쪽을 읽으면 우리 값이 "원래 값"으로 저장되므로, **모든 원래 값을 먼저 저장한 뒤**
    씁니다. 화면 옵션은 삼성 "모션 부드럽게 표시"(`secure refresh_rate_mode`)도 0(표준 60Hz)으로 — 키가 있을 때만.
    처음에는 Flip5에서 Performance governors 기본값을 껐지만(Snapdragon 8 Gen 2는 기본 governor로도 60fps가 충분하고
    최고 클럭 고정은 발열을 앞당김), 사용자 요청으로 **모든 기기 기본 켬**으로 바꿨습니다(60번). 루트가 없으면
    아무 일도 하지 않고, 발열 단계 하향(손 fps → 렌더 배율)은 그대로 동작합니다. 발열이 빨리 오면 이 옵션을 끄세요.
46. **발열(Android 10+/11+)**: 최신 Android는 앱이 `/sys/class/thermal`을 읽지 못하는 경우가 많아
    `PowerManager.getThermalHeadroom(10s)`(API 30+, 1.0 = 심한 스로틀링 시작)를 SoC 신호로 씁니다:
    0.70/0.85/0.95에서 WARM/HOT/CRITICAL, 내려올 때 0.05 히스테리시스. 시스템 발열 상태(API 29+)도 반영
    (light→WARM, moderate→HOT, severe 이상→CRITICAL). 배터리 온도 기준(40/43/46°C)은 그대로. headroom이 없을 때만
    thermal zone 온도를 단계 판단에 쓰고(Snapdragon은 코어별 zone이 순간적으로 튀므로), 있으면 표시만 합니다.
    zone 목록에서 `socd`(전압 강하 제한, 온도 아님)·PMIC·배터리 등은 뺍니다.
47. **힌지**: `Sensor.TYPE_HINGE_ANGLE`(API 30+)로 170° 이상이면 펼침, 165° 미만이면 접힘(히스테리시스).
    접혀 있어도 렌더링은 계속하고 런처 상단·디버그 패널·로그에 경고만 띄웁니다(박스 안에서 살짝 덜 펴진 정도로
    앱이 멈추면 더 불편함).
48. **SDK 수준**: targetSdk/compileSdk는 34로 둡니다. Android 17도 targetSdk 34 앱을 설치·실행하며, 35+로 올리면
    edge-to-edge 강제 등 동작 변경이 생기지만 이 앱에 얻는 것은 없습니다. 16KB 페이지: Flip5는 OS 업데이트 후에도
    4KB 커널을 유지하므로 변경하지 않았습니다.
49. **Flip5 렌더 기본값**: 렌더 배율 1.0(Adreno 740은 2640×1080 양안 + 4x MSAA에 여유가 있음), MSAA 4x.
    발열 단계의 상한(HOT ≤0.75, CRITICAL ≤0.65)은 그대로 적용됩니다.
50. **원근 보정 리프팅**: MediaPipe world landmarks는 손 주변을 잘라낸 이미지(crop) 기준 3D라 z축이 광축이 아니라
    "손을 향한 시선"입니다. 그대로 쓰면 화면 중앙에서 30° 떨어진 손은 방향이 30° 틀어지고 깊이도 어긋납니다.
    손바닥 중심(손목+MCP 4개)의 2D 위치를 지나는 광선으로 z축을 돌리는 회전(최소 회전, Rodrigues)을 먼저 적용한 뒤
    기존처럼 손바닥 폭 스케일 + 최소제곱 평행이동을 풉니다. 합성 데이터(최대 39° 비축)에서 관절 오차 0 확인.
51. **손목 위치 필터 = RayKalman**: 등속 칼만 필터(월드 좌표). 측정 잡음을 이방성으로: 광선 방향(깊이)
    σ = 6mm + 4%·거리, 옆 방향 σ = 2.5mm + 0.4%·거리(단안 깊이는 옆 방향보다 약 10배 시끄러움). 과정 잡음
    q = 0.5 m²/s³이고, 정규화 혁신이 χ² 99.9%(16.3)를 넘으면 그 단계만 과정 잡음을 키워 다시 예측(빠른 동작 추종).
    합성 손 움직임(측정 잡음 옆 3mm·깊이 18mm, 촬영→표시 110ms)에서 예전(One Euro+30ms 외삽) 대비,
    30fps: 정지 떨림 15.4→12.2mm, 뻗기 61→43mm, 빠른 뻗기 86→68mm, 흔들기 63→36mm(RMS),
    60fps: 17.6→10.0, 67→42, 95→70, 71→35mm. 실제 MediaPipe 잡음은 기기에서 확인해야 합니다(8단계).
52. **지연 보상**: 예측 기준을 결과 도착 시각이 아니라 **촬영 시각**으로 바꿔 카메라+추론 지연(약 50ms)까지
    포함한 촬영→표시 전체(보통 90–130ms)를 보상합니다. 외삽은 감쇠형 v·τ·(1−e^(−Δt/τ)), τ = Hand prediction
    (기본 100ms, 0 = 끔, 최대 200ms 앞까지)이고, 속도가 0.25m/s보다 느리면 g = s²/(1+s²)로 줄여(정지 시 거의 0)
    가만히 있는 손이 떨리지 않게 합니다. 카메라 타임스탬프가 BOOTTIME이 아니면(도착−촬영이 0–500ms 밖)
    추론 시간+35ms로 촬영 시각을 추정합니다(디버그 `(est.)`). 예전 설정 키(`hand_prediction_ms`)는 의미가 달라
    새 키(`hand_prediction_tau_ms`)를 씁니다.
53. **뼈 길이 고정**: 트랙마다 21개 관절의 부모-자식 길이를 평균(처음 20개는 산술 평균, 이후 지수 평균 α 0.03)하고,
    필터된 모양을 방향은 유지한 채 이 길이로 다시 세웁니다(손목→MCP→…→손끝 순서). 손가락이 늘었다 줄었다 하지
    않아 핀치 거리와 손끝 위치가 안정됩니다.
54. **손 트랙 연결**: 매 결과마다 왼/오른쪽 트랙에 배정하는 비용 = 그 트랙의 예측 손목과의 거리(트랙이 없으면 12cm,
    최대 36cm) + MediaPipe 라벨이 다르면 8cm×신뢰도. 두 손이면 두 배정 중 비용이 작은 쪽. 그래서 라벨이 깜빡여도
    계속 움직이는 손은 같은 쪽에 남습니다(합성 테스트 6개). 라벨이 계속 반대라고 하면(증거 < −0.45, 8회 이상)
    반대쪽이 비어 있을 때 트랙을 옮깁니다(디버그 `swaps`). 새 트랙은 관측 2회 이후에 보여 한 프레임짜리 유령 손을 막습니다.
55. **MediaPipe 임계값**: 손바닥 검출 0.5(유령 손 방지)는 그대로, 존재·추적 0.4(기본 0.5)로 낮춰 이미 잡은 손이
    번짐·가장자리에서 덜 끊기게 했습니다.
56. **카메라 60fps**: ARCore는 60fps 구성(`TARGET_FPS_60`, 기기가 제공할 때)을 먼저, 세 번째 스트림과 함께 세션
    구성이 실패하면 30fps 구성으로, 그것도 실패하면 기존처럼 앱 스트림 없이. 캡처 요청의 AE fps 범위를 구성 값으로
    고정([60,60] 또는 [30,30])해 어두워도 프레임레이트가 떨어지지 않고 셔터가 1프레임을 넘지 않게 합니다.
    Camera2는 [60,60] 범위가 있고 두 스트림 모두 60fps가 되는 크기일 때만 60. 모든 기기 기본 켬(60번; 처음에는
    Note8 기본 끔). 기기가 60fps를 제공하지 않으면 30fps로 동작하므로 켜 두어도 손해가 없습니다.
57. **손 fps 상한**: 기기 프로필의 최대값(Flip5 60, Note8 30) × 발열 단계 비율(1 / 0.67 / 0.5 / 0.34).
    Note8의 값(30/20/15/10)은 이전과 같습니다.
58. **초광각 손 카메라(기본 켬, 60번)**: 켜면 ARCore 대신 Camera2로, 앱에 공개된 후면 카메라 중 화각이 가장 넓은 것을
    엽니다(초점거리와 활성 센서 폭으로 화각 계산). 손 이미지는 1280×960(넓은 화각에서 손이 작게 보이므로),
    패스스루도 그 카메라. 머리 추적은 3DoF. ARCore는 메인 카메라만 쓰고 삼성 폰은 보통 두 후면 카메라를 동시에 열 수
    없어 6DoF와 초광각 손을 함께 쓸 수는 없습니다. 앱 시작 때 메인보다 화각이 5° 이상 넓은 후면 카메라가 공개돼
    있는지 먼저 확인하고, 없으면 이 설정을 무시하고 ARCore 6DoF로 시작합니다(초광각도 없는데 6DoF만 잃지 않도록).
    Camera2 내재 파라미터는 활성 픽셀 영역 기준 센서 폭으로 계산하도록 고쳤습니다.
59. **시야 테두리 힌트**: 추적 중인 손의 손바닥 중심이 이미지 가장자리 8% 안이거나, 가장자리 10% 안에서 손을
    잃었을 때(1.5초 동안 서서히 사라짐) 카메라 시야를 45cm 거리에 얇은 선으로 그리고 가장 가까운 변을 강조합니다.
60. **기본값 = 모든 기능 켬**(사용자 요청 "기본값으로 다켜줘"): 초광각 손 카메라, 카메라 60fps, 루트 Performance
    governors(Flip5 포함)를 기본 켬으로 바꿨습니다. 나머지 기능 스위치(손 추적, 레이, 시선 핀치, 직접 터치, 잡기,
    손바닥 런처, ARCore, 자동 초점, 위치 예측, 루트 화면 옵션, 발열 대응)는 이미 켬. 디버그 오버레이
    "Show 2D landmarks"만 끔으로 두었습니다(원시 점이 손 모델 위에 겹쳐 보여 일반 사용에 방해). 충돌: 초광각과
    ARCore 6DoF는 동시에 안 되므로 초광각이 이깁니다(손 범위를 우선) — 단 폰이 초광각을 공개하지 않으면 ARCore(58번).
    이미 설치해 설정을 바꾼 적이 있으면 저장된 값이 우선합니다(기본값은 아직 바꾸지 않은 설정에만 적용).
61. **기기 확인(CameraProbe)**: 초광각 접근, 후면 카메라 동시 사용, ToF, 60fps는 모델별 공식 문서가 없어(검색으로
    S26도 확인 불가) 앱이 시작할 때 Camera2로 직접 조사합니다. 목록의 카메라 + 논리 카메라 뒤의 숨은 물리 카메라
    (API 28+, `getPhysicalCameraIds`)의 화각, 하드웨어 레벨, 줌 비율 범위(API 30+), fps 범위, DEPTH_OUTPUT,
    `getConcurrentCameraIds`(API 30+). ARCore는 세션을 만든 뒤 `isDepthModeSupported`와 ToF 구성 유무를 덧붙입니다.
    카메라 권한 없이 되는 조회만 하므로 첫 실행에도 결과가 나옵니다. 보고서는 MediaStore로 다운로드 폴더에
    저장(권한 불필요, 같은 이름의 이전 파일은 지우고 새로 씀). 숨은 물리 카메라·줌으로만 초광각이 되는 경우와 두 카메라
    동시 사용은 실제 기기 결과를 보고 다음 단계에서 구현합니다(검증 없이 넣으면 카메라 열기 실패 위험).
62. **Galaxy S26 프로필**: 모델 번호 SM-S942(S26) / SM-S947(S26+) / SM-S948(S26 Ultra)로 인식. 렌더 배율 1.0,
    손 최대 60fps, 성능 governor 기본 켬. 카메라 오프셋은 실측이 아니라 본체 크기(149.6×71.7 / 158.4×75.8 /
    163.6×78.1mm)와 갤럭시 S의 렌즈 배치(뒷면 왼쪽 위 세로 열의 가운데가 메인)로 추정: 가로(폰 위쪽이 왼쪽)에서
    메인 카메라가 화면 중심보다 약 4.8–5.1cm 왼쪽, 2.2–2.3cm 위. S26/S26+ 한국판은 엑시노스 2600(Xclipse GPU)이라
    MediaPipe GPU가 안 되면 기존처럼 CPU로 자동 전환합니다.
