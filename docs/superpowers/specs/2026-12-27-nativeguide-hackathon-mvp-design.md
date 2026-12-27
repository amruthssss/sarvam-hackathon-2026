# NativeGuide hackathon MVP: design

Date: 2026-12-27
Status: awaiting approval (approaches agreed in conversation; reviewer questions settled by the builder, see sections 7.3, 7.4, 7.8)
Source research: `../../../../nativeguide-research/` (especially `HACKATHON_BUILD_PLAN_SARVAM_ONLY.md`, `16_STEP_BY_STEP_GUIDANCE_ENGINE.md`, `04_ANDROID_ACCESSIBILITY_TECHNOLOGIES.md`, `13_SARVAM_INTEGRATION.md`)

## 1. Intent

NativeGuide helps people who are not comfortable with English-first phone screens. The first users are elderly and first-time smartphone users in India. They speak a goal in their own language, such as "I want bigger text". NativeGuide then guides them through whatever app is on screen, one step at a time, in four moves:

1. It says one instruction aloud.
2. It highlights the target on screen.
3. It waits for the user to act.
4. It checks the screen changed before giving the next step.

**It never taps for the user.**

This build is the hackathon prototype. It has to work on any Android phone a judge or user hands us. It uses only Sarvam's API, and it has to be built like a professional product: phased, test-first and verified, with a calm, accessible interface.

## 2. Goals

- G1. An Android app (`minSdk 26`, Android 8.0+) with an accessibility service, a floating bubble and a spotlight highlight. It works on any OEM phone that allows accessibility services.
- G2. A FastAPI backend that holds the single Sarvam key and does all the reasoning: plan, language check, speech.
- G3. A verified guidance loop: speak → highlight → wait → re-read the screen → check `done_when` → next step.
- G4. Three tested languages, Kannada (`kn-IN`), Hindi (`hi-IN`) and English (`en-IN`). The other 8 Bulbul languages (bn, gu, ml, mr, od, pa, ta, te) can be selected but are marked "untested".
- G5. Three demo tasks that each complete 3 times in a row, in Kannada and in Hindi:
  - T1: font size in Settings;
  - T2: connect to Wi-Fi;
  - T3: send a photo on WhatsApp.
- G6. "Explain this screen": a 2–3 sentence description of the current screen in the user's language.
- G7. Test-first development, with automated tests for every pure-logic unit on both sides and a one-command check script per side.

## 3. Non-goals

- Publishing on Google Play, and everything that exists only for Play: Play Integrity, declarations, disclosure video, internal tracks.
- Production infrastructure: Postgres, Valkey, Langfuse, cloud deployment, JWT refresh.
- Realtime streaming speech: WebSocket STT and TTS, VAD and barge-in. The prototype uses push-to-talk with REST.
- Form filling, MediaProjection screen share, the desktop browser extension, iOS.
- The 22-language coverage. Tier B and C languages are out.
- Native-reviewed PhraseBank templates. The LLM writes instructions, guarded by language checks.

## 4. Anti-goals: failure even if it "works"

- The app performs any tap, gesture, global action or text entry in another app. The release and debug sources contain no `performAction`, `dispatchGesture` or `performGlobalAction` calls, and an automated check enforces this.
- The Sarvam key appears in the APK, the repository, logs or chat.
- The app reads or sends password fields, OTP fields or secure windows, or is demoed on banking or UPI apps.
- The screen is captured continuously or outside a user-started session.
- The interface looks AI-generated: gradients, purple palettes, emoji, glassmorphism, or tiny low-contrast text.
- The app claims to be production-ready.

## 5. Constraints

- **Sarvam only for models:**
  - `saaras:v4` for speech to text;
  - `sarvam-105b` for planning and wording;
  - `/text-lid` and `mayura:v1` for the language check and repair;
  - `bulbul:v4-flash` for text to speech;
  - optional `gemma4` (Sarvam Token Factory) for the screenshot fallback.
- **Time.** A hackathon of about 3 days. Every phase must leave a demoable state.
- **Machine.**
  - Windows 11, JDK 21, Gradle 8.14.1.
  - Android SDK: platforms 35/36, build-tools 34–36.1, emulator, and system images for API 33–36.1. No virtual phone exists yet.
  - Python 3.12, uv, Docker, git.
  - No Sarvam key yet. Live calls are gated on `SARVAM_API_KEY` in `backend/.env`, which git ignores.
- **Any Android phone.** The supported range is API 26–36. OEM differences must be handled in onboarding, not assumed away:
  - battery killers on Xiaomi, Oppo, Vivo, Realme and OnePlus;
  - Samsung's own settings layout;
  - "restricted settings" for sideloaded apps on Android 13+.
- **Distribution.** A debug or release APK, sideloaded with `adb install` or by file transfer.

## 6. Approaches considered

| Approach | What it is | Trade-offs | Decision |
| --- | --- | --- | --- |
| **A. Accessibility companion app + FastAPI backend** | The app reads the accessibility tree, draws overlays and records audio. The backend holds the key and calls Sarvam. | Works across apps on API 26+, with exact element bounds and no per-session consent dialog. Needs the user to enable an accessibility service, with OEM-specific quirks. | **Chosen.** It is the only route that sees other apps' structure on every Android version. The research package reached the same conclusion. |
| B. Screen-share (MediaProjection) + vision model | The app captures frames and `gemma4` finds the target by pixels. | No accessibility toggle, but a consent dialog every session. The vision model is not Indic-tuned, coordinates are imprecise, it is slower, and Android 14+ adds token rules. | Rejected for the MVP. It may come back later as a fallback. |
| C. Web demo on our own pages | A guide widget that reads its own DOM | Easiest to build, but cannot guide inside real phone apps, which is the point of the product | Rejected |

Within A, the phone talks to the backend over one REST endpoint per step, not a WebSocket. That makes it simpler to build, test and debug in 3 days. The research's realtime design stays the later path.

## 7. Decided design

### 7.1 Repository layout (`d:\sarvam_hackathon\nativeguide`)

```
nativeguide/
├── backend/            Python 3.12, FastAPI, uv-managed
│   ├── src/nativeguide/
│   │   ├── api/        FastAPI app, routes, auth dependency
│   │   ├── domain/     pure logic: models, state machine, planner guards, prompts
│   │   ├── sarvam/     SarvamPort protocol, HTTP adapter, FakeSarvam
│   │   └── services/   step orchestration, TTS cache, session store
│   ├── tests/          pytest (unit + API via httpx ASGI), live smoke tests marked `live`
│   └── pyproject.toml  ruff, mypy, pytest config
├── android/            Kotlin, Gradle Kotlin DSL, single :app module plus a pure-Kotlin :core module
│   ├── core/           pure Kotlin/JVM: element list builder, done_when evaluator, session state machine, DTOs (JUnit 5)
│   └── app/            Android: accessibility service, overlays, audio, API client, Compose screens
├── shared/contract/    step-api.md + JSON examples (the single source for request and response shapes)
├── scripts/            check-backend.ps1, check-android.ps1, no-automation-check.ps1
└── docs/               specs, plans, demo script
```

`android/core` holds every rule that can be tested without a device. `android/app` stays thin.

### 7.2 Backend contract (summary; the full version goes in `shared/contract/step-api.md`)

All endpoints require the header `X-Demo-Token` to match `DEMO_TOKEN` in `backend/.env`.

- `GET /healthz` → `{ "status": "ok", "sarvam": "live" | "fake" }`
- `POST /v1/sessions` with `{ language, goal_text? }` → `{ session_id }`
- `POST /v1/step`, multipart:
  - a JSON part `{ session_id, language, screen: ScreenSnapshot, last_step: { id, result: "done" | "not_done" | "skipped" }? }`;
  - an optional `audio` part (WAV, 16 kHz mono, up to 30 s).
  - It returns a `StepResponse`: `{ status: next_step | task_done | need_user | user_input | cannot_see | refused, step_id, element_id?, bounds?, instruction, done_when?, audio_mp3_b64?, delivery: spoken | text_only, transcript? }`.
- `POST /v1/explain` with `{ session_id, language, screen }` → `{ text, audio_mp3_b64, delivery }`

Amended 2026-12-27 (approved after the Phase 1 report): speech is time-limited and falls back to text only (`delivery: text_only`). A first spoken goal that gives a secret is not kept or echoed. The explain safety check reads unmasked text. `shared/contract/step-api.md` has the details.

`ScreenSnapshot` is `{ package, title?, has_focused_password, focused_password_bounds?, elements: [{ id: "e1", role, label, state?, bounds: [l, t, r, b], clickable }] }`, with at most about 60 elements. The phone never sends password fields, or any text from secure windows.

### 7.3 Backend behaviour

1. **First turn.** If audio is present, transcribe it with `saaras:v4`, `mode=codemix`, the user's `language_code`, and up to 50 element labels as `keyterms`. The transcript becomes the session goal.
2. **Plan.** Call `sarvam-105b` with `reasoning_effort=low`, `response_format=json_schema` (strict) and `max_tokens≈1024`. The prompt holds the goal, the steps done, the last result and the element list, with screen text wrapped as untrusted data. If the schema mode fails in the hour-1 test, a config flag switches to `json_object` plus Pydantic validation.
3. **Guards.**
   - Reject an `element_id` that is not in the snapshot, and retry once with the error stated.
   - Reject instructions over 40 words, or any that mention OTP, PIN or password requests.
   - After 2 failures, return `need_user`.
4. **Language check, with label protection** (builder's call).
   - **Label marking.** The planner must wrap every quoted on-screen label in `⟦ ⟧` markers, copied exactly as the screen shows it, for example "⟦Display⟧ ಮೇಲೆ ಒತ್ತಿ". A guard checks that every marked label exists in the snapshot.
   - **Masking.** Before `/text-lid` or a repair, each marked label is replaced with a numbered placeholder, and restored after.
   - **The check.** `/text-lid` runs on the masked text, so English labels inside a Kannada sentence do not count as a mismatch. A mismatch triggers a `mayura:v1` repair of the masked text, which never applies to `en-IN`. A second mismatch returns the text anyway, flagged in the logs.
   - **Output.** The markers are stripped before TTS and before display. The phone shows labels in bold.
5. **Speak.** Call `bulbul:v4-flash` with `pace=0.85` and mp3 output. Audio is cached by (text, language, speaker) in memory.
6. **Sensitive screens** (builder's call: two different behaviours).
   - **Deny-listed packages** (banking and UPI): the backend returns `refused` with a fixed, localised safety line and makes no plan call.
   - **Focused password field elsewhere**, such as the Wi-Fi password in T2: the backend returns a fixed, localised `user_input` step ("Type your password yourself. I'll wait.") with no plan call. Its `done_when` is `screen_changed`, so the step is complete when the field's screen is left. The phone sends only `has_focused_password: true` and the field's bounds, never its contents. The planner then resumes from the next snapshot.
   - `user_input` joins the `StepResponse.status` values.
7. **Latency budget** (builder's call; an assumption to re-measure).
   - **Target:** the user acts, then the first audio of the next instruction plays within 6 s at p50 and 10 s at p95.
   - **Levers:**
     - the phone plays a short local "thinking" tone at once;
     - `reasoning_effort=low`;
     - `max_tokens` 1024;
     - no language check for `en-IN`;
     - the TTS cache;
     - fixed phrases (refusal, `user_input`, "Well done") pre-synthesised at startup.
   - Each Sarvam call's time is logged per step, so the slow stage is visible.
8. **Session state machine** (pure, tested): IDLE → LISTENING → PLANNING → SPEAKING → WAITING → VERIFYING → (PLANNING | DONE | NEED_USER). `last_step` results drive the transitions. Sessions live in memory and expire after 30 minutes idle.

`SarvamPort` is a Python Protocol with `transcribe`, `chat`, `identify_language`, `translate` and `speak`. `FakeSarvam` returns scripted responses for tests and for running with no key. The HTTP adapter uses `httpx.AsyncClient` with timeouts (STT 20 s, chat 30 s, TTS 15 s) and one retry on 429/5xx.

### 7.4 Android behaviour

**Accessibility service.** The config sets:
- `canRetrieveWindowContent=true`;
- `canPerformGestures=false`;
- `canTakeScreenshot=true` (used only on API 30+);
- flags `flagRequestAccessibilityButton|flagRetrieveInteractiveWindows|flagReportViewIds`;
- event types window state and content changed.

The service is idle unless a session is active. While idle it reads no tree.

**Element list builder** (`core`, pure):
- walks a node abstraction (`UiNode` interface; the app adapts `AccessibilityNodeInfo` to it);
- skips password and invisible nodes;
- keeps clickable, checkable or editable nodes and labelled text;
- merges a clickable parent's child labels;
- assigns stable IDs in reading order (top-to-bottom, left-to-right);
- caps the list at 60 elements.

**done_when evaluator** (`core`, pure) supports these kinds:
- `text_visible`
- `element_gone`
- `screen_changed` (package or title or element-set hash differs)
- `toggle_state`

**Bubble.** A `TYPE_ACCESSIBILITY_OVERLAY` window that can be dragged to either edge.
- One tap starts listening and a second tap stops it.
- A long press opens a small menu: Repeat, Explain this screen, Stop.
- It shows state with an icon and a short label: Listening, Thinking, Speaking, Waiting.

**Highlight.** A full-screen, non-touchable accessibility overlay. It dims the screen with 55% slate, cuts out the target bounds with an 8 dp margin, and draws a 4 dp amber (#F59E0B) ring with a gentle 1.2 s pulse. The pulse is turned off when the system's "remove animations" setting is on.

**Audio.** `AudioRecord` at 16 kHz mono PCM, wrapped as WAV with a 30 s cap. Recording starts from the bubble tap (a user interaction). On API 29+ the app starts a short-lived foreground service of type `microphone` for the recording. A typed-goal text box in the bubble menu is the fallback when the microphone is unavailable. Playback uses `MediaPlayer` from a temp file, with audio focus `AUDIOFOCUS_GAIN_TRANSIENT`.

**Verification.**
1. Playback ends, and the app moves to WAITING.
2. On a window event, the app waits for a 500 ms quiet period, then re-reads the tree.
3. It evaluates `done_when`. Pass sends `last_step=done`.
4. If there is no pass and the package changed unexpectedly, or 45 s pass, it sends `not_done` and the backend re-explains.

**Networking** (builder's call, after review).
- **Settings.** The backend URL and demo token are set on a settings screen, which can also be filled by scanning a QR code shown by the backend at `/connect`.
- **Recommended demo setup: a public HTTPS tunnel** (`cloudflared tunnel --url http://localhost:8000`) with the phone on mobile data. The phone can then change Wi-Fi networks during T2 without losing the backend, and the release build needs no cleartext.
- **Also supported:** a LAN IP, or `http://10.0.2.2:8000` on the emulator. Cleartext is allowed only in the debug build, through a debug network security config.
- **Client.** OkHttp with kotlinx.serialization, 35 s call timeout, and retries on network change: up to 3 attempts with backoff, re-sending the same `step_id`.
- **Resuming.** The backend keeps the session, and a repeated `step_id` gets back the cached response, so a dropped connection never loses progress.

**Any-phone onboarding** (Compose):
1. Language picker (11 languages, three marked tested).
2. A plain-language consent screen: what is read, what is sent, that nothing is recorded outside a session, and that the app never taps for you.
3. Microphone permission.
4. "Turn on NativeGuide" opens `Settings.ACTION_ACCESSIBILITY_SETTINGS`, with brand-aware illustrated steps. On Android 13+ sideloads, it first explains "Allow restricted settings" with a button to App info.
5. A battery and autostart step chosen by `Build.MANUFACTURER`:
   - **Xiaomi, Redmi, POCO:** autostart plus "No restrictions".
   - **Oppo, Realme, OnePlus:** allow background activity.
   - **Vivo, iQOO:** background power plus autostart.
   - **Samsung:** "Never sleeping apps".
   - **Others:** the standard battery-optimisation exemption request.

   Each brand step tries its known settings intent and falls back to App info if that intent is missing.
6. A "Test it" screen that speaks a sample phrase and highlights a demo button inside our own app.

**Screenshot fallback (optional, last).** On API 30+, when fewer than 3 labelled elements exist, the app:
1. takes a screenshot with the service;
2. draws numbered boxes on the phone over candidate clickable bounds;
3. downscales it to 1080 px wide JPEG;
4. sends it to the backend, which asks `gemma4` for the box number.

It is never used on deny-listed packages or when a password field is present.

### 7.5 Visual design

- **Framework.** Material 3 with a custom colour scheme (light theme required; dark theme derived).
- **Palette:**

  | Role | Colour | Hex |
  | --- | --- | --- |
  | Text | Slate 900 | #0F172A |
  | Secondary text | Slate 600 | #475569 |
  | Surface | — | #F8FAFC |
  | Card | — | #FFFFFF |
  | Outline | — | #CBD5E1 |
  | Primary | Teal 700 | #0F766E |
  | On-primary | — | #FFFFFF |
  | Primary container | — | #CCFBF1 |
  | Spotlight and attention | Amber 500 | #F59E0B |
  | Error | Red 700 | #B91C1C |
  | Success | Green 700 | #15803D |

- **Type:**
  - Body text is 18 sp; titles 24–28 sp.
  - Touch targets are at least 56 dp. Contrast is at least 4.5:1 for all text.
  - It uses the system font, which keeps Indic script rendering correct.
- **Forbidden:** gradients, purple, emoji in the UI, decorative illustrations generated by AI, shadows heavier than Material elevation level 2.
- **Wording:** short, polite, second person, localised for the 3 tested languages. Other languages fall back to English UI chrome, but the guidance itself is still in the chosen language.

### 7.6 Quality bar and tests

**Backend:**
- `ruff`, `mypy --strict` on `src/`, and `pytest` with at least 85% line coverage on `domain/` and `services/`.
- API tests use httpx ASGI transport and FakeSarvam.
- Adapter tests use `respx` with recorded-shape fixtures.
- `pytest -m live` runs one call per Sarvam endpoint and only runs when the key is set.

**Android:**
- `core` has JUnit 5 tests for the element builder (fixture trees, including password, nested-clickable and empty-label cases), the done_when evaluator, the state machine and DTO JSON round-trips.
- `app` gets `./gradlew assembleDebug lint` plus a small set of Robolectric-free unit tests for mappers.
- An end-to-end run on an emulator (API 34 image) against the local backend in fake mode, then live mode, is checked by hand with a written checklist.

**Guards:**
- `scripts/no-automation-check.ps1` fails if `performAction(`, `dispatchGesture(` or `performGlobalAction(` appear under `android/`.
- `.gitignore` covers `.env`, `local.properties` and keystores.
- A secret grep runs before each commit in the check scripts.

**Process.** Test-first per unit (red → green → refactor), one commit per completed unit, and a check script run before every phase is closed.

### 7.7 Phases (each ends demoable, tested, committed)

0. **Foundations:** repo skeleton, contract doc, check scripts, `.gitignore`, `README`.
1. **Backend core:** domain models, state machine, guards, prompts, SarvamPort plus FakeSarvam, step and explain orchestration, FastAPI routes. Live smoke tests when the key arrives.
2. **Android core:** the pure Kotlin `core` module with tests.
3. **Android shell:** service, bubble, highlight, audio, API client, verification loop; an end-to-end run on the emulator.
4. **Any-phone onboarding and visual polish:** the screens in 7.4 and 7.5, plus Repeat, Stop and Explain.
5. **Demo hardening:** task rehearsals T1–T3 in kn and hi, prompt few-shots, the optional screenshot fallback, the demo script and a backup-video checklist.

### 7.8 Demo devices

The user asked for the app to work on any Android phone, so the design assumes the demo may run on a judge's phone. That means:
- live onboarding must be quick and reliable, which is why Phase 4 carries the brand-aware steps;
- the APK is shared as a file and with a QR download link from the backend's `/connect` page.

The G5 "3 times in a row" rehearsals run on whatever real phones the team has, with at least one Samsung and one Xiaomi/Redmi or Vivo/Oppo where possible. T3 (WhatsApp) needs a phone with a real WhatsApp account and a test contact.

## 8. Left to the builder

- Exact Sarvam field names and response shapes, confirmed with one live call each in Phase 1. The contract above is the target shape for our own API, not Sarvam's.
- Prompt wording and few-shot examples, and the Bulbul voice choice per language, picked by ear.
- Library versions (pin current stable at scaffold time), the Compose navigation approach and DI style. Manual DI is fine at this size.
- The specific OEM settings intents, verified where possible and always with an App-info fallback.
- The banking and UPI deny-list contents. Start from well-known Indian bank and UPI package names.
