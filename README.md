# NativeGuide

NativeGuide is a voice guide for Android phones, built for the Sarvam Year-End Hackathon 2026. A person says what they want to do in their own language, for example "make the text bigger". NativeGuide then walks them through it on screen one step at a time: it says one instruction, highlights where to tap, waits for the person to act, and checks the screen before giving the next step.

NativeGuide never taps, types or navigates for the person. It is a hackathon prototype, not a published app.

## Status

| Part | State |
|------|-------|
| Backend (`backend/`) | Implemented and tested in fake mode (scripted Sarvam responses) |
| Android rules (`android/core/`) | Implemented and unit-tested; not yet connected to a phone |
| Android app (`android/app/`) | App shell and colour theme only. The accessibility service, overlays and voice recording are planned for the next phase |
| Sarvam API | The client code is written and unit-tested against fakes. **No live Sarvam call has succeeded yet** |

## Features implemented so far

**Backend (FastAPI)**
- `POST /v1/sessions` starts a guidance session; `POST /v1/step` plans the next single step from a description of the screen; `POST /v1/explain` describes a screen; `GET /healthz` reports the mode.
- Every reply is checked before it is returned: the target must be on the screen, and banking and payment apps are refused.
- Goals and answers that look like a password, OTP or PIN are never stored or repeated back.
- Requests need a demo token header. The Sarvam key stays on the backend machine and is never sent to the phone.
- Fake mode: without a Sarvam key the backend runs with scripted responses, for tests and demos.

**Android rules (pure Kotlin)**
- Builds a list of on-screen elements without reading password fields, typed text or secure windows.
- Matches labels across Indian scripts and checks whether a step was completed.
- A session state machine for listening, thinking, speaking and waiting.
- Network retry rules and WAV packaging within the 30-second limit.

## Sarvam models used

All AI features use Sarvam models only, called from the backend:

| Purpose | Model |
|---------|-------|
| Speech to text | `saaras:v4` |
| Step planning | `sarvam-105b` |
| Translation | `mayura:v1` |
| Text to speech | `bulbul:v4-flash` |

These calls have only been exercised against fakes so far. This section will be updated once live calls are verified.

## Technology

- Backend: Python 3.12, FastAPI, uv, pytest, ruff, mypy (strict)
- Android: Kotlin 2.2, Jetpack Compose, Gradle 8.14, minSdk 26, target SDK 35
- Shared: a JSON step contract in `shared/contract/`

## Repository layout

```
backend/          FastAPI service: sessions, step planning, Sarvam client
android/core/     Pure Kotlin rules, unit-tested on the JVM
android/app/      Android app (shell and theme so far)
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

## Checks

```powershell
pwsh scripts/check-backend.ps1         # ruff, mypy --strict, pytest with coverage
pwsh scripts/check-android.ps1         # Android unit tests, build and lint
pwsh scripts/no-automation-check.ps1   # fails if automation APIs appear in the app
pwsh scripts/secret-scan.ps1           # fails if a likely secret is in tracked files
```

## License

MIT. See `LICENSE`.
