# NativeGuide

NativeGuide is a voice guide for Android phones, built for the Sarvam Year-End Hackathon 2026. A person says what they want to do in their own language, for example "make the text bigger". NativeGuide then walks them through it on screen one step at a time: it says one instruction, highlights where to tap, waits for the person to act, and checks the screen before giving the next step.

NativeGuide never taps, types or navigates for the person. The person performs every action. It is a hackathon prototype, not a published app.

## Status

| Part | State |
|------|-------|
| Backend (`backend/`) | Implemented. Tested with scripted Sarvam responses (1474 tests, 100% line coverage) |
| Android rules (`android/core/`) | Implemented and unit-tested on the JVM |
| Android app (`android/app/`) | Implemented: accessibility service, on-screen bubble, highlight and captions, voice recording and playback, home screen with setup checks. Unit-tested on the JVM (986 tests across app and core). **Not yet verified on a physical phone** |
| Sarvam API | A small live smoke test of the backend's Sarvam calls passed on 28 Dec 2026. The full live validation and on-device voice runs are still to do |

## How it works

1. Open the app you need help with, then tap the NativeGuide bubble and say the task.
2. NativeGuide shows what it heard and asks you to confirm. It does not look at the screen before you confirm.
3. It speaks one instruction and highlights the element to tap.
4. You perform the step. NativeGuide checks the screen and gives the next step, or asks again if the step did not complete.

## Features

**Guidance**
- One step at a time: a spoken instruction, an on-screen caption and a highlight on the element to tap.
- Each step's outcome is checked against the screen, so a step only counts as done when the screen shows it.
- If the screen changes before a step is shown, the step is planned again rather than pointing at the wrong place.
- Works in the 11 languages Sarvam supports: Kannada, Hindi, English, Bengali, Gujarati, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu. Kannada, Hindi and English are the tested languages; each language has its own voice.

**Privacy and safety**
- NativeGuide never acts for the person, and the app contains no automation of taps, gestures or typing.
- Banking and payment apps are not guided, and protected screens such as the lock screen and notification panel are not read.
- Password fields, typed text and one-time codes are kept out of what is sent. These filters are not complete, and NativeGuide is not designed for sensitive screens.
- Every planned step is checked in code before it is spoken: the target must be on the screen, and links, phone numbers, amounts and codes that are not on the screen are not read out.
- The Sarvam key stays on the backend machine and is never sent to the phone. The person's recorded voice is never saved to disk, and logs carry no transcripts, screen text or goals.

**Backend (FastAPI)**
- `POST /v1/sessions` starts a guidance session; `POST /v1/step` plans the next single step from a description of the screen; `POST /v1/explain` describes a screen; `GET /healthz` reports the mode.
- Requests need a demo token header.
- Fake mode: without a Sarvam key the backend runs with scripted responses, for tests and demos.

## Sarvam models used

All AI features use Sarvam models only, called from the backend:

| Purpose | Model |
|---------|-------|
| Speech to text | `saaras:v4` |
| Step planning | `sarvam-105b` |
| Translation | `mayura:v1` |
| Language detection | Sarvam text language identification |
| Text to speech | `bulbul:v4-flash` |

## Technology

- Backend: Python 3.12, FastAPI, uv, pytest, ruff, mypy (strict)
- Android: Kotlin 2.2, Jetpack Compose, Gradle 8.14, minSdk 26, target SDK 35
- Shared: a JSON step contract in `shared/contract/`

## Repository layout

```
backend/          FastAPI service: sessions, step planning, speech, Sarvam client
android/core/     Pure Kotlin rules: session state, step checks, screen policy
android/app/      Android app: accessibility service, overlay, audio, home screen
shared/contract/  Step API contract and JSON examples
scripts/          Run and check scripts (PowerShell 7)
docs/             Design spec and phase plans
```

## Setup

Prerequisites: Python 3.12 and [uv](https://docs.astral.sh/uv/), JDK 17+, the Android SDK (platform 35), and PowerShell 7 (`pwsh`).

```powershell
cd backend
uv sync
copy .env.example .env     # then fill in values locally; .env is git-ignored
```

`DEMO_TOKEN` (at least 16 characters) is required. `SARVAM_API_KEY` is optional: leave it empty to run in fake mode.

## Run

```powershell
pwsh scripts/run-backend.ps1               # serves http://127.0.0.1:8000
```

Build the Android app:

```powershell
cd android
./gradlew :app:assembleDebug               # APK in app/build/outputs/apk/debug/
```

After installing, open NativeGuide, enter the backend address and demo token, allow the microphone, and turn on the NativeGuide accessibility service. On Android 13 and later, a sideloaded app may first need "Allow restricted settings" from its App info page.

## Checks

```powershell
pwsh scripts/check-backend.ps1         # ruff, mypy --strict, pytest with coverage
pwsh scripts/check-android.ps1         # Android unit tests, build and lint
pwsh scripts/no-automation-check.ps1   # fails if automation APIs appear in the app
pwsh scripts/secret-scan.ps1           # fails if a likely secret is in tracked files
```

## License

MIT. See `LICENSE`.
