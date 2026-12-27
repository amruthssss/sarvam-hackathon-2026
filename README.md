# NativeGuide

NativeGuide is a hackathon prototype of a voice guide for Android phones. A person says a goal in their own language (for example "I want bigger text"). NativeGuide then guides them through the app on screen one step at a time: it speaks one instruction, highlights the target, waits for the person to act, and checks the screen changed before the next step.

**It never taps for the user.** This is a prototype. It is not production-ready and is not published on Google Play.

Tested languages: Kannada (`kn-IN`), Hindi (`hi-IN`), English (`en-IN`). Eight more Indian languages can be selected and are marked untested. Speech, planning and translation use Sarvam AI models only, called from the backend.

## Safety rules

- The app performs no taps, gestures, global actions or typing in other apps. An automated check enforces this.
- The app never reads or sends password fields, OTPs, PINs or secure-window content. When a password field has focus, it asks the person to type it themselves.
- Banking and payment apps are refused: no guidance is given there.
- The screen is read only during a session the person started. Nothing is recorded continuously.
- The Sarvam API key lives only on the backend machine in a git-ignored file. It is never in the app, the repository or the logs.

## Layout

```
backend/          Python 3.12 FastAPI service (uv). Holds the Sarvam key, plans each step.
android/core/     Pure Kotlin rules (element list, step checks, session state), unit-tested.
android/app/      Android app: accessibility service, overlays, audio, settings screens.
shared/contract/  The step API contract and JSON examples, shared by both sides.
scripts/          Check scripts (PowerShell 7).
docs/             Design spec and implementation plans.
```

## Prerequisites

- Python 3.12 and [uv](https://docs.astral.sh/uv/)
- JDK 17 or newer, and the Android SDK (platform 35)
- PowerShell 7 (`pwsh`)

## Checks

Run from the repository root:

```powershell
pwsh scripts/check-backend.ps1         # ruff, mypy --strict, pytest with coverage
pwsh scripts/check-android.ps1         # :core tests, :app build and lint
pwsh scripts/no-automation-check.ps1   # fails if automation APIs appear under android/
pwsh scripts/secret-scan.ps1           # fails if a likely secret is found in tracked files
```

Each script exits with code 0 on success and non-zero on failure.

## Configuration

The backend reads its settings from environment variables or a local `backend/.env` file, which git ignores. `backend/.env.example` lists the variable names with empty values. Without a Sarvam key the backend runs in fake mode with scripted responses, which is enough for the automated tests.

## Status

See `docs/superpowers/specs/` for the design and `docs/superpowers/plans/` for the phase plans. Each phase is marked implemented, tested, untested or blocked in its report.
