# Phase 3: Android shell implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Connect the tested `:core` rules to a real phone: an accessibility service that reads the screen only during a session, a floating bubble, the spotlight highlight, push-to-talk recording, playback, the backend client and the verification loop. A spoken goal takes two stages: the backend only transcribes it, the user confirms what was heard, and only a confirmed goal is ever planned. The backend enforces this (P3-L, P3-M). Finish with a hand-checked end-to-end run on an emulator.

**Architecture:**
- **Two-stage voice turn (P3-L, P3-M option A).**
  - `POST /v1/transcribe` only transcribes. Its service can reach nothing but a narrow `Transcriber` interface. It keeps a short-lived pending record in the session.
  - `POST /v1/step` carries no audio. It plans only from a goal the user confirmed against that record, claimed once under the session lock, or from a goal the session already holds from such a claim.
  - The old combined transcribe-and-plan method is removed, and typed goals at session creation are removed with it (P3-N).
  - The phone's confirmation card is a second layer, not the boundary. This is contract v0.2 (Task 3.0).
- **`:app` stays thin.** Android-only code lives in small adapters: the node adapter, the overlays, the recorder, the player and the service.
- **`GuideController` is plain Kotlin** with no Android imports. It runs the `SessionMachine` effects through interfaces ("ports"), so the whole loop is unit-tested on the JVM with fakes, including every Phase 2 carry item.
- **Threads.** The controller and the screen reads run on the service's main thread. Network calls run on one background thread and post their results back. Each recording's reader thread owns its `AudioRecord` from the moment it starts, and the main thread never waits for it (Task 3.5).

**Tech stack:** Kotlin 2.2.21, AGP 8.13.2, Gradle 8.14.1 (no toolchain change), Compose BOM 2025.07.00, OkHttp 4.12.0, kotlinx-serialization 1.9.0, JUnit 5.14.5. Test-only: OkHttp MockWebServer 4.12.0. Backend: no new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-27-nativeguide-hackathon-mvp-design.md` (sections 4, 7.4, 7.5, 7.6, 7.7), contract `shared/contract/step-api.md`, and the Phase 2 report `docs/reports/2026-12-27-phase2-android-core-report.md`, section 6 (items carried to Phase 3). This plan changes the contract to v0.2 (Task 3.0: P3-L, P3-M, P3-N).

## Global Constraints

- **Toolchain.**
  - `minSdk 26`, `compileSdk`/`targetSdk 35`, JVM target 17.
  - Gradle 8.14.1 and AGP 8.13.2 stay as committed: no wrapper, AGP or Kotlin change.
- **Dependencies.** The only new ones are `com.squareup.okhttp3:okhttp:4.12.0` (implementation, `:app`) and `com.squareup.okhttp3:mockwebserver:4.12.0` (testImplementation, `:app`). No coroutines, DI, security or camera libraries. The backend adds none.
- **Backend state.** Sessions and pending transcriptions stay in the memory of the single backend process. No database, cache server (Redis, Valkey) or queue, and no production deployment work.
- **No automation.** `performAction(`, `dispatchGesture(` and `performGlobalAction(` appear nowhere under `android/`, and the service config sets `canPerformGestures="false"`.
- **Screen privacy.**
  - The tree is read only while a session is active. When idle, the service subscribes to no events (`eventTypes = 0`).
  - **No screen is read before the user confirms the session's first goal.** `/v1/transcribe` carries no screen. The first screen read of a session is for the confirmed step request, and accessibility events are subscribed only from that first confirmation until the session ends (P3-L).
  - The privacy rules of `SnapshotBuilder` are never bypassed: `:app` never calls `UiNode.text` itself and never reads an editable or password node's text.
  - A deny-listed (banking/UPI) app is never read: only its package name is sent.
  - No password, OTP, PIN, or banking/UPI content is collected.
- **Logging.** Nothing may log screen text, labels, transcripts, confirmed goals, transcription ids, instructions, audio, the demo token or the backend URL, on the phone or the backend.
  - Allowed in `Log` calls: phase names, HTTP status codes, attempt numbers, durations, and the capture diagnostics of Task 3.5 (capture path `A`/`B`, the silenced flag, the non-zero flag, whether a configuration callback arrived). Every `Log` tag is `"NativeGuide"`.
  - Backend log records stay event keys, names and numbers only, as today.
- **Recording.**
  - Recording starts only on an explicit user tap and stops on the next tap or at the 30 s cap, always inside a session. Nothing ever starts recording automatically.
  - The WAV stays in memory and is never written to disk or logs. It is sent only to `/v1/transcribe`, never to `/v1/step`. It is kept only while that call and its automatic retries run (same `transcription_id`, same bytes), then dropped. It never outlives the session (P3-J).
  - Stopping or discarding a recording never blocks the main thread (Task 3.5).
  - No foreground service is used for recording (P3-K). The manifest declares neither `FOREGROUND_SERVICE` nor `FOREGROUND_SERVICE_MICROPHONE`.
  - `RECORD_AUDIO` is checked at every tap, not only at setup.
  - Voice is offered on API 29+ only in Phase 3 (P3-K).
  - A transcript is never planned until the user confirms it, and the backend enforces this (P3-L).
  - Downloaded speech is written only to `cacheDir/tts/` and deleted when playback ends or the session ends.
- **Network.**
  - Cleartext HTTP only in the debug build.
  - The demo token is kept only in app-private storage, entered in a masked field, never shown again after saving, never logged, and sent only as the `X-Demo-Token` header.
- **Contract and core.**
  - `shared/contract/` changes once, in Task 3.0, to v0.2. It adds `POST /v1/transcribe` and `POST /v1/transcribe/cancel`, adds `confirmed_goal` to StepRequest and bounds `step_id`, removes `audio` from `/v1/step`, and removes `goal_text` from `POST /v1/sessions` (P3-N). A `refused` response closes the backend session; after that, only a repeat of an already-stored `step_id` is answered, by replay. A session refuses any transcription id it has used before, and accepts at most 256 ids. `StepResponse.transcript` is always `null`. Nothing else in the contract changes.
  - `:core` stays free of Android APIs. Its changes are `implementation` → `api` for kotlinx-serialization (Task 3.1) and the v0.2 contract models (Task 3.2). `SessionMachine` is unchanged.
- **Visual design** (spec 7.5).
  - Colours: teal `#0F766E` primary, amber `#F59E0B` spotlight, slate `#0F172A` dim at 55%.
  - Type and touch: body text 18 sp, touch targets at least 56 dp, system font.
  - None of: gradients, purple, emoji.
- **UI chrome** is English in this phase. The exception is the goal confirmation and its outcome messages, which follow the session language for Kannada, Hindi and English (P3-L). Other localisation is Phase 4.

## Review Focus

1. **Overlay origin offset.** An overlay window can start below the status bar or beside a display cutout, or be rotated. The spotlight must still surround the target exactly, because screen-coordinate bounds are converted by the overlay's own on-screen origin. Pinned in Task 3.4.
2. **Cleartext in release on older Android versions.** The plan doesn't depend on any platform default for cleartext. The release build refuses `http://` explicitly (its network security config sets `cleartextTrafficPermitted="false"`, and URL validation rejects `http`), so the demo token never travels unencrypted. Pinned in Task 3.1. On a device, this is **Unverified** below API 33.
3. **Service killed or turned off mid-session** (OEM battery killers, the user disabling it). Microphone, overlays, timers and temp audio must all stop without blocking the main thread. A reader thread still inside a read releases its recorder itself, and nothing else keeps running. Pinned in Tasks 3.5, 3.6 and 3.7.
4. **Network drop or timeout mid-request** (the Wi-Fi switch in T2). The same `step_id` or `transcription_id` is sent again. The backend replays the stored result, so no step is lost or doubled and no confirmation is planned twice, even if the first attempt is still running or timed out. Pinned in Tasks 3.0 and 3.2.
5. **Microphone unavailable, silenced, or delivering silent audio.** Covers: permission denied or revoked after setup; the recorder failing to start; concurrent-capture silencing reported on API 29+; and the device-wide microphone toggle, which no public API reports.
   - The user must not be stuck in "Listening": they get the listening sheet (path B) or a "Microphone unavailable" message.
   - A possibly misheard goal is never planned before the user confirms it, and the backend enforces this (P3-L).
   - Quiet audio, delayed speech and leading zeros are **not** treated as a failure; they are transcribed normally.
   - Pinned in Tasks 3.0, 3.5 and 3.6; device tests DT1–DT10.

## Decisions in this plan

Status (2026-12-27):
- **Approved, unchanged:** P3-B to P3-I.
- **Decided by you on 2026-12-27:** P3-M, option A. The combined transcribe-and-plan path is removed.
- **Revised after review, need approval:**
  - P3-A: safe target. Its step is planned only after the demo goal is confirmed, through exactly the same boundary as live mode.
  - P3-J: what is retained. The recording is held only for automatic retries of the transcription. The confirmed goal is held for `user_input` and `cannot_see` retries only. `refused` ends the session.
  - P3-K: recording without a foreground service. Stop and discard no longer block the main thread. The recorder now has an explicit thread-safety contract: two `AtomicBoolean` flags, `stopRequested` and `configurationChanged`, with one writer each; clean-up runs once; delivery is decided only on the main thread.
  - P3-L: the two-stage voice turn. It gains:
    - an atomic claim;
    - stored and replayed results;
    - defined cancellation races;
    - no screen on `/v1/transcribe`;
    - replay of a refused session's own `step_id`;
    - bounded tombstone retention with a per-session id budget of 256.
- **New, needs approval:** P3-N, the removal of typed `goal_text`. It follows from your instruction that every route into planning must need a validated confirmed goal.
- P3-F is token storage and is unchanged. The microphone finding is P3-K.

- **P3-A. Fake mode shows one real step (backend change, demo mode only, Task 3.8).**
  - **The problem:** today, without a Sarvam key, the backend hears an empty transcript and always answers "All done.", so highlight and verification can never be shown on a phone.
  - **The change:** in fake mode only, the first plan of each session returns one `next_step` on element `e1` ("Tap the highlighted item.", `done_when: screen_changed`), **but only when `e1` is an eligible target in the submitted snapshot**:
    - it exists;
    - `clickable` is `true`;
    - its label is not blank.

    Otherwise fake mode returns `need_user` with no `element_id` and no `bounds`, so it never invents a highlight. Later plans in the session return `task_done`.
  - **Same boundary as live mode.**
    - Fake transcription returns a fixed demo goal through the same `TranscriptionService` and the same pending record.
    - Fake mode uses the same routes, the same session ownership and expiry checks, the same replay and the same atomic claim as live mode.
    - Only two things differ: the port (`DemoSarvam`), and the planning hook, which runs only inside the claimed planning step. There is no fake-mode shortcut from speech to a step.
  - **Why a hook is needed:** the planner prompt doesn't include `clickable` (`prompt.py`, `_render_element`). The fake planner therefore can't judge eligibility from the chat messages it receives. Task 3.8 adds an optional, fake-mode-only planning hook to `StepService` that sees the real snapshot. It defaults to `None`, and live mode never sets it.
  - **Unchanged:** live mode, the guards, and the contract beyond Task 3.0.
  - **If not approved:**
    - Task 3.8 is skipped.
    - Fake transcription keeps returning an empty transcript (`not_heard`), so a fake-mode voice turn ends at "Tap the bubble and say it again."
    - The on-device loop waits for a live key.
- **P3-B. Phone-side deny-list.** The phone carries a copy of `backend/src/nativeguide/domain/denylist.txt`, kept identical by a unit test. On a listed app it reads nothing and sends only the package name; the backend then refuses as today.
  - **Why:** Android has no public API that tells an accessibility service a window is secure (`FLAG_SECURE`). Not reading banking apps at all is the strongest protection available.
- **P3-C. Editable fields never use their content description.** On an editable node the adapter sets `contentDescriptionIsTypedText = true`, so the label comes only from the hint. The adapter never reads typed text, not even to compare.
  - **Cost:** a field labelled only by its description shows as unlabelled.
- **P3-D. OTP look-alike filter.** Some apps show OTP digits in ordinary text views. After the snapshot is built, the phone removes:
  - (a) any non-clickable text element whose label, with spaces removed, is 4–8 digits in any script;
  - (b) any run of 4 or more consecutive text elements, each a single digit.

  **Cost:** a standalone year such as "2024" is dropped.
- **P3-E. No screenshot capability yet.** The service config omits `canTakeScreenshot`, which spec 7.4 lists, until the optional screenshot fallback (Phase 5) is built. Least privilege.
- **P3-F. Token storage.** The backend URL, demo token and language go in app-private `SharedPreferences` (`MODE_PRIVATE`, `allowBackup="false"` is already set). No encryption library: the token is a revocable demo credential, not the Sarvam key, which never leaves the backend.
- **P3-G. Networking stack.** OkHttp 4.12.0 with blocking calls on one background thread. No coroutines.
- **P3-H. Phase 3 controls.**
  - Tap the bubble to start or stop listening. **Long-press the bubble to Stop.** The accessibility button acts like a bubble tap.
  - The Phase 4 menu (Repeat, Explain, Stop, typed goal) replaces the long-press.
  - The setup screen is minimal: URL, token, language, microphone permission and "Open accessibility settings". Full onboarding and QR setup are Phase 4.
- **P3-I. Screen reads on the main thread.** Reads happen on the same thread as the state machine, so a read can never be judged against a newer step. This satisfies the Phase 2 carry item without changing `:core`.
- **P3-J (revised). What is retained, and for how long.**
  - **The recording.**
    - It goes only to `/v1/transcribe`. It is kept only while that call runs, including its automatic retries (same `transcription_id`, same bytes) and, at most once, a re-send after the session had to be recreated.
    - It is dropped as soon as the result is final: `heard`, `not_heard`, `withheld`, `failed`, `409`, or the last network failure.
    - It is never attached to `/v1/step`, and never written to disk or to a log.
  - **The confirmed goal** (`transcription_id` plus text) is held by the phone from "Yes" and attached to every step request until one of these happens:
    - (a) a response that closes it arrives: `next_step`, `task_done`, `need_user` or `refused`;
    - (b) the session ends: Stop, "No", the confirmation timeout, `task_done`, `refused`, or the service stopping;
    - (c) the request carrying it fails for good: the last network failure, `409`, or `SessionGone`. The phone then ends the session and sends a best-effort cancel;
    - (d) a new confirmed goal replaces it.
  - **Retained for a retry only after `user_input` and `cannot_see`.**
    - These are decided from the screen alone. The backend keeps the record usable (`HELD`, its expiry renewed), and the phone sends the same confirmation again with the retry.
    - This follows the contract rule (commit d6b823a) that such a response doesn't consume what the request carried. v0.2 states the rule for `confirmed_goal` instead of `audio`.
  - **`refused` ends the session.** This is decided, so the earlier contradiction is gone.
    - **Backend:** when it answers `refused`, it closes the session. The record, the goal and the history are erased. Every later request on that session gets `404`, except a repeat of a `step_id` whose response was already stored (the refusing one included), which replays that response.
    - **Phone:** the machine emits `EndSession` for `REFUSED` (Phase 2, unchanged), and the controller drops the goal.
    - Nothing is retained for a retry. The user starts again with a new tap, in a new session.
  - **Clean-up.**
    - **Backend:** a record's transcript is erased when the record is cancelled, replaced, expires, or is claimed. A claimed goal turn's text lives on only as the session goal. The session, with any goal it holds, is erased when it expires (30 min idle). `refused` closes it at once: its goal, history, transcriptions and retired ids are erased, and only its stored responses stay, for replay of the same `step_id`, until its idle timer runs out ("Closed sessions and replay" below).
    - **Phone:** the gate, the card and the held goal are cleared at every session end.
  - **Phase 2 carry items.** Both are covered with no change to `SessionMachine`.
    - The first: a failed attempt must not lose what the user said before its retry. Retries happen inside `GuideApi` with the same request object, so nothing is lost while retrying. After the last attempt the turn ends openly, rather than keeping the goal for a later request under a new `step_id`, which the backend would refuse.
    - The second: a short-circuit doesn't consume it (above).
    - `withRecording` now means "this request follows a fresh recording", which the controller turns into stage 1.
- **P3-K. Recording without a foreground service (new; replaces the microphone foreground service in spec 7.4, which needs approval).** The evidence is in "Platform findings" below. In short:
  - **Documented: two separate rules [R1].**
    - **(A) The general background-start rule.**
      - An app targeting API 31+ (this app targets 35) can't start a foreground service from the background unless an exemption applies.
      - One exemption: "The user performs an action on a UI element related to your app. For example, they might interact with a bubble, notification, widget, or activity."
      - A tap on NativeGuide's bubble *may* meet (A). The page doesn't say whether an accessibility overlay counts as such a "bubble".
    - **(B) The microphone while-in-use rule.**
      - Separately, a foreground service that needs microphone access can't be created while the app is in the background, "even if the app falls into one of the exemptions from background start restrictions".
      - Rule (B) has its own exemption list, and it has no UI-element or bubble entry. Otherwise a `SecurityException` is thrown.
    - **So** a bubble tap may satisfy (A) and still fail (B). The plan therefore uses no foreground service.
  - **Planned: two capture paths.** Both run on API 29+ only, and both start only from the user's own tap.
    - **Path A, direct capture.** On the bubble tap, the accessibility service records directly while its bubble overlay is visible. The recorder [R5], [R7], [R13]:
      - registers an `AudioRecordingCallback` before `startRecording()`;
      - inspects `getActiveRecordingConfiguration()` right after it;
      - polls every 0.5 s as a backstop (the findings explain why it does all three).
    - **Path B, listening sheet.**
      - Used only when the recorder can't start, or when the system reports concurrent-capture silencing (`isClientSilenced() == true`).
      - A small NativeGuide sheet opens showing "Tap to speak". The user taps to start and taps "Done" to stop.
      - Recording never starts without that tap.
  - **What the recorder can't detect (documented limitation).**
    - The device-wide microphone toggle (Android 12+) makes apps receive silent audio [R11].
    - No public API lets an app read that toggle or be told when it changes [R12].
    - `isClientSilenced()` is documented only for concurrent-capture policy [R6], so the plan doesn't treat it as a toggle detector.
    - Audio content isn't used as a detector either.
    - The safeguard is P3-L: nothing heard from silent audio is planned unless the user sees it and confirms it.
  - **UX trade-off of path B:**
    - one extra tap;
    - the sheet covers the lower part of the screen while the user speaks;
    - NativeGuide reads the screen only after the sheet closes and the user's app is back.
  - **If the sheet can't open:** whether an accessibility service may open it from the background is **Unverified** ([R8] doesn't say). If it doesn't open, the user sees "Microphone unavailable" and the session stops. The Phase 4 typed goal, which needs its own confirmation design (P3-N), is the remaining fallback.
  - **API 26–28: voice is not offered in Phase 3.**
    - Why:
      - no documented rule lets an accessibility service capture audio there (D2, D3);
      - there is no silencing signal;
      - no API 26–28 emulator image is installed to check.
    - A tap on those versions records nothing and shows "Voice guidance needs Android 10 or newer."
    - `minSdk 26` stays, because the rest of the app targets API 26+: the accessibility service, `TYPE_ACCESSIBILITY_OVERLAY`, `AccessibilityNodeInfo.getHintText()`, screen reading and the overlays. The Phase 4 typed goal will use them there.
    - API 29–32 voice is planned but **Unverified**: no images for those versions are installed.
- **P3-L. Two-stage voice turn: nothing is planned before the user confirms what was heard** (revised, needs approval). It changes the contract (v0.2), the backend and the phone. The full design is in "Two-stage voice turn (P3-L, P3-M)" below.
  - **Invariant, enforced by the backend.** Before the user has confirmed a transcript, none of these is produced from it: a planner call, a step, an instruction, a target, a `done_when`, or the speech of an instruction.
  - **Why the earlier phone-only gate wasn't enough.** It hid the result on the phone, but the backend had already planned on the unconfirmed transcript.
  - **Stage 1, `/v1/transcribe`.** It takes audio only, with no screen. It runs speech recognition, the language check and the existing secret filter, then creates a pending record in the session (`OPEN`, 90 s). It returns a transcript only when one was heard and passed the filter.
    - `TranscriptionService` is given only a `Transcriber`, which has one `transcribe` method. Architecture tests pin that it can reach no planner, prompt, guard or chat call (Task 3.0).
  - **Stage 2, `/v1/step` with `confirmed_goal`.** Sent after the user taps "Yes".
    - The backend validates it: the id exists in this session; the record is still open; it isn't expired, cancelled or replaced; the text is the stored transcript; it isn't already claimed; and the `step_id` is valid.
    - It then claims the record (`OPEN` or `HELD` → `CONFIRMING`) under the session lock, plans once, and stores the result, or a fixed fallback, for replay.
  - **"No", Stop, or no answer within 60 s.** The phone ends the session and asks the backend to cancel the record (best effort). A cancel can't undo a record already claimed, and its answer says so. An unanswered record expires 90 s after it was returned.
  - **Confirmation UI.** Kannada, Hindi and English labels. They are drafts that need a native speaker's check (U9).
  - **Cost.**
    - One extra round trip and one tap per spoken turn.
    - Recognition is no longer biased toward on-screen labels, because no screen is sent before confirmation. A misheard label is shown to the user before anything is planned.
- **P3-M. The old combined path is removed (decided by you: option A, 2026-12-27).**
  - **Production code.**
    - `StepService.handle(request, audio)` becomes `StepService.handle(request)`, with no audio parameter.
    - `_hear` leaves `StepService`: speech recognition exists only in `TranscriptionService`. No dormant method remains that could plan speech.
  - **The only two ways a step is planned:**
    - (1) the request carries a confirmed goal that passes validation and is claimed in that request;
    - (2) the session holds a goal that an earlier claim set.

    No other production code sets the session goal; P3-N removes typed `goal_text`. Architecture tests pin both (Task 3.0).
  - **The nine protected tests are rewritten for the confirmed goal.** They keep their count and their intent; the new requirement takes precedence over their old assertions.
    - `test_policy_short_circuit_leaves_state_unchanged`: the same name and assertion, on the new signature.
    - `test_a_short_circuit_response_does_not_transcribe_the_recording` [3 cases] becomes `test_a_short_circuit_response_does_not_plan_the_confirmation` [3 cases].
    - `test_the_same_recording_sent_again_after_a_short_circuit_becomes_the_goal` [2 cases] becomes `test_the_same_confirmation_sent_again_after_a_short_circuit_is_planned` [2 cases].
    - `test_a_short_circuit_response_does_not_apply_last_step` [3 cases]: the same name. For the `refused` case it asserts that the session is closed.
  - **The other existing tests.**
    - `test_steps.py` has 30 lines that pass a recording (`WAV)`), the nine included. Their hearing assertions (labels as hints, secret goals, a blank transcript) move to `test_transcriptions.py`. Their planning assertions use a confirmed goal.
    - Every other `handle(request, None)` call loses its second argument.
    - The test helper `make(port, goal=…)` sets `session.goal` directly, as `SessionStore.create(language, goal)` did. This is test-only setup: production has no such path, and an architecture test pins that.
- **P3-N. Typed `goal_text` is removed in v0.2** (new, needs approval). It follows from P3-M.
  - **Today:** `POST /v1/sessions` accepts `goal_text`. It becomes the session goal and is planned with no confirmation (`schemas.py` `SessionCreate`, `app.py`, `sessions.py` `create`). That is a second route into planning, which your P3-M instruction rules out.
  - **v0.2:**
    - `SessionCreate` has only `language` and forbids unknown fields, so a body with `goal_text` gets `422`.
    - `SessionStore.create(language)` takes no goal.
    - In `:core`, `CreateSessionRequest` loses `goalText`, and `GuideApi.createSession(language)` has no goal parameter.
  - **Effect:**
    - The Phase 3 phone never sent `goal_text`.
    - The Phase 4 typed goal (P3-H menu) needs its own design, for example a typed goal confirmed through the same record. Nothing for it is built now.
    - Ten `test_app.py` tests that rely on `new_session`'s default typed goal, and the `test_sessions.py` calls to `create`, change their setup, not their assertions.
    - `ModelsTest`'s round trip of `CreateSessionRequest(Language.EN, "bigger text")` loses its goal argument.
  - **If not approved:** `goal_text` stays, documented as the one route that plans text the user typed without a confirmation step.

## Two-stage voice turn (P3-L, P3-M)

Everything in this section is **Planned**; none of it is implemented or tested yet.

### Flow

```text
Tap the bubble -> record (path A or B) -> tap
  -> POST /v1/transcribe  (audio + transcription_id; no screen)            Stage 1: no planner
       backend, under the session lock: replace any live record -> speech recognition
                -> secret filter -> pending record OPEN (expires in 90 s)
  <- heard + transcript | not_heard | withheld | failed
Phone shows "I heard: ..."   [Yes, that's right]   [No, try again]
  No / Stop / 60 s -> the session ends; POST /v1/transcribe/cancel (best effort)
  Yes -> first screen read of the session -> POST /v1/step with confirmed_goal    Stage 2
       backend, under the session lock: stored result for this step_id? replay it
                -> validate -> claim (OPEN or HELD -> CONFIRMING) -> planner -> guards
                -> store the result -> COMPLETED (or FAILED, with a fixed fallback stored)
  <- one instruction -> the user acts -> screen re-read -> verified (as today)
```

### Endpoints (contract v0.2)

| Endpoint | Change | Purpose | May call the planner |
| --- | --- | --- | --- |
| `GET /healthz` | unchanged | health | no |
| `POST /v1/sessions` | **changed**: `goal_text` removed; any field other than `language` gets `422` (P3-N) | create a session | no |
| `POST /v1/transcribe` | **new**; multipart `request` + `audio` | Speech recognition only. Creates the pending record | **never** |
| `POST /v1/transcribe/cancel` | **new**; JSON | Closes a pending record, or reports why it can't | **never** |
| `POST /v1/step` | **changed**: multipart `request` only (an `audio` part gets `422`); new `confirmed_goal`; bounded `step_id` | Plans one step | only for a validated, claimed confirmation, or from a goal an earlier claim set |
| `POST /v1/explain` | unchanged | Describes the screen. The Phase 3 phone never calls it | no (it calls chat for a description, never the planner) |

### Contract shapes (v0.2)

**TranscribeRequest.**
- It is sent in the multipart field `request`, with a required `audio` part.
- Audio limits are as today: WAV, 16 kHz, mono, 16-bit PCM, at most 960,044 bytes, otherwise `413`.
- Unknown fields get `422`, so a `screen` field is refused.

```json
{
  "session_id": "<string>",
  "transcription_id": "<string, 1-64 characters; the phone sends a UUID>",
  "language": "<language>"
}
```

- `transcription_id`: generated by the phone once per recording and re-sent unchanged on network retries.
- No screen is sent, and recognition runs without on-screen hints (`keyterms = []`).
  - That is one attempt, as `StepService._hear` makes today when a screen has no labels.
  - A timeout or a recognition error gives `failed`.

**TranscribeResponse `200`:**

```json
{
  "status": "heard" | "not_heard" | "withheld" | "failed",
  "transcription_id": "<same as request>",
  "transcript": "<string or null>"
}
```

| `status` | Meaning | Pending record | Phone |
| --- | --- | --- | --- |
| `heard` | A non-blank transcript that passed the secret filter | `OPEN`, for 90 s | Shows the confirmation |
| `not_heard` | Blank transcript | `UNUSABLE`, no text kept | "Tap the bubble and say it again." |
| `withheld` | The words appear to give a secret: the goal filter (`goal_reveals_secret`) on a goal turn, the answer filter (`may_reveal_secret`) on an answer turn, as today. `transcript` is `null` | `UNUSABLE`, no text kept | "Please say only what you want to do. Never say a code or password." |
| `failed` | Recognition failed or ran out of time | `UNUSABLE` | "Tap the bubble and say it again." |

- `transcript` is set only for `heard`. It is the recognised text, whitespace-normalised as today.
- **Replay.** Re-sending the same `transcription_id` returns the identical response without transcribing again, while the record is `OPEN`, `HELD` or `UNUSABLE`. For any other state, and for an id whose record was evicted (a retired id), it gets `409`.
- A new transcription in a session replaces any live record in it, before recognition starts.
- An unsupported language gets `422`; an unknown, expired or closed session gets `404`.

**CancelTranscriptionRequest** (JSON): `{ "session_id": "<string>", "transcription_id": "<string>" }`. Unknown fields get `422`.

**CancelTranscriptionResponse `200`:** `{ "status": "cancelled" | "already_confirmed" | "already_closed" }`.

| Record state when the cancel takes the lock | `status` | Effect |
| --- | --- | --- |
| `OPEN` or `HELD` | `cancelled` | The record becomes `CANCELLED` and its transcript is erased |
| `CANCELLED` | `cancelled` | None (a repeat is harmless) |
| not seen yet | `cancelled` | A tombstone: a `CANCELLED` record with no text. That id is refused if it arrives later, for the session's whole life, even after the tombstone is evicted ("Storage" below) |
| not seen yet, and the session has already used `MAX_TRANSCRIPTION_IDS` (256) ids | `cancelled` | Nothing is stored. The session refuses every new id from then on, so this one can never be used either |
| `CONFIRMING`, `COMPLETED` or `FAILED` | `already_confirmed` | None. Planning has started or finished, and a cancel never reports it as undone |
| `REPLACED`, `EXPIRED` or `UNUSABLE` | `already_closed` | None |
| a retired id (its record was evicted) | `already_closed` | None. The record's last state is no longer known; `already_closed` says only that nothing changed and the id stays unusable |

An unknown, expired or closed session gets `404`.

**StepRequest v0.2:**
- **`confirmed_goal`** (new):

  ```json
  "confirmed_goal": { "transcription_id": "<1-64 characters>", "text": "<the transcript exactly as returned, 1-2000 characters>" } | null
  ```

  - It is present on the confirming request, and on the `user_input` and `cannot_see` retries that follow it (P3-J).
  - `text` must equal the stored transcript after whitespace and NFC normalisation.
  - A missing or empty `transcription_id`, or a `text` that is empty or longer than 2,000 characters, gets `422`.
- **`step_id`** is now 1–64 characters, otherwise `422`. Phase 1 accepted any string, and the phone sends a UUID.
- The request has no `audio` part.

**StepResponse** keeps its shape. In v0.2 `transcript` is always `null` from `/v1/step`, because the transcript is returned by `/v1/transcribe`.

**CreateSessionRequest v0.2:** `{ "language": "<language>" }`. Any other field gets `422` (P3-N).

**New error.** `409 { "error": "transcription_invalid" }`, with the same body for every reason:
- a `transcription_id` this session doesn't know, including one from another session;
- a record that was cancelled, replaced or has expired, or whose recognition wasn't usable;
- a record already claimed (`CONFIRMING`, `COMPLETED`, `FAILED`) under a different `step_id`;
- text that differs from the stored transcript;
- a goal turn confirmed after the session already has a goal;
- `/v1/transcribe` with an id whose record is closed;
- a retired id (its record was evicted), on `/v1/transcribe` or as a confirmation;
- a new id on `/v1/transcribe` after the session has used `MAX_TRANSCRIPTION_IDS` (256) ids. The phone ends the session on this `409` as on any other, and the user's next tap starts a new session.

The error never echoes the id or the text.

**Rules rewritten in the contract.**
- "`user_input` and `cannot_see` are decided from the screen alone. Such a response does not apply the request's `last_step` and does not consume its `confirmed_goal`: the same confirmation stays usable for the retry, and its expiry is renewed."
- "`refused` is decided from the screen alone and ends the session. The backend closes the session: its goal, history and transcriptions are erased. A request that repeats a `step_id` whose response was already stored, the refusing one included, gets that stored response unchanged. Every other request on the session gets `404`: a new `step_id`, `/v1/transcribe`, `/v1/transcribe/cancel` and `/v1/explain`. The stored responses are kept until the session's idle expiry, 30 minutes after the refusing request, and after that every request gets `404`."
- The old sentence about `audio` goes, because `/v1/step` no longer carries audio.

**Examples** (Task 3.0 creates them; each must parse against the models above):
- `transcribe-request.json`: `{"session_id": "s-2f6c1a", "transcription_id": "6b1f0e2a-9c4d-4b7e-8f3a-2d5c7e9a1b04", "language": "en-IN"}`
- `transcribe-response.json`: `{"status": "heard", "transcription_id": "6b1f0e2a-9c4d-4b7e-8f3a-2d5c7e9a1b04", "transcript": "Make the text bigger"}`
- `transcribe-cancel-request.json`: `{"session_id": "s-2f6c1a", "transcription_id": "6b1f0e2a-9c4d-4b7e-8f3a-2d5c7e9a1b04"}`
- `transcribe-cancel-response.json`: `{"status": "cancelled"}`
- `step-request-confirmed.json`: the existing `step-request.json` (same `session_id`, `"s-2f6c1a"`, and the same `screen`), with a new UUID `step_id`, no `last_step`, and `"confirmed_goal": {"transcription_id": "6b1f0e2a-9c4d-4b7e-8f3a-2d5c7e9a1b04", "text": "Make the text bigger"}`.
- The existing `step-request.json` and `step-response.json` stay valid v0.2 bodies: a verification step, with no `confirmed_goal`.

### Backend: pending-transcription lifecycle

**Storage.**
- `Session.transcriptions` is an ordered map (insertion order) from id to `PendingTranscription`, at most `MAX_TRANSCRIPTIONS = 64` entries.
- There is at most one **live** record (`OPEN`, `HELD` or `CONFIRMING`) per session.
- All reads and changes happen under `session.lock`. `/v1/transcribe`, `/v1/transcribe/cancel` and `/v1/step` each hold it for their whole request, as `/v1/step` already does today (`steps.py`, `handle`).

**Retention, eviction and tombstones.**
- **Tombstones.** A cancel for an id the session hasn't seen creates a tombstone: a `CANCELLED` record with no text. It is kept like any other terminal record.
- **Retention.** A record, tombstones included, has no timer of its own. It stays until one of these happens:
  - it is evicted (next bullet);
  - the session expires (30 min idle);
  - the session is closed by `refused`.

  The 90 s expiry limits only how long an `OPEN` or `HELD` record can be confirmed. It doesn't remove the record.
- **Eviction.** Inserting a record (a new transcription, or a tombstone) into a map that already holds 64 first evicts the oldest terminal record, by insertion order. Tombstones are evicted exactly like any other terminal record. The live record is never evicted, and one always can be: at most one record is live, so at least 63 of 64 are terminal.
- **Retired ids.** An evicted record's id moves to `Session.retired_ids`, a set of ids only, with no state and no text. A retired id is never usable again in that session:
  - `/v1/transcribe` and a confirmation get `409 transcription_invalid`;
  - a cancel gets `already_closed`.
- **The id budget.** A session accepts at most `MAX_TRANSCRIPTION_IDS = 256` distinct ids over its life: records plus retired ids.
  - After that, `/v1/transcribe` with a new id gets `409` before recognition starts, so nothing is transcribed.
  - A cancel with a new id gets `cancelled` and stores nothing, because no new id can be used in that session any more.
  - The phone ends the session on that `409`, and the user's next tap creates a new session with a fresh budget.
- **Why it is bounded this way.** Ids are refused for the session's whole life, so a cancel that arrived before its transcription can never be undone by eviction, and no id is ever reused within a session. Memory per session is bounded:
  - at most 64 records, of which at most one holds a transcript (at most 2,000 characters);
  - at most 192 retired ids of at most 64 characters each, about 12 KiB.
- **Security implications.**
  - Ids are scoped to their session. An id from another session is unknown here and gets `409`, and it can't touch the other session's record.
  - Pre-cancelling or using up a session's ids needs both the demo token and that session's id, which is `secrets.token_urlsafe(16)` and is never logged. The damage is confined to that one session: its voice turns get `409`, and a new session recovers.
  - The phone's ids are random UUIDs, so a real phone never collides with a tombstone.
  - The number of sessions is bounded only by the 30-minute idle expiry and the demo token, as today. This plan adds per-session bounds, not a global session cap; that limit is the one in the risk register.

**Closed sessions and replay.**
- **Closing.** `SessionStore.close(session_id)` runs inside the refusing request, under the lock. It:
  - sets `closed = True`;
  - erases `goal`, history, `transcriptions` and `retired_ids`;
  - keeps `id`, `language`, `last_seen`, `lock` and `responses`, so the same `step_id` can be replayed.
- **Two lookups.**
  - `SessionStore.get(session_id)` returns `None` for an unknown, expired **or closed** session, and never renews a closed session's `last_seen`. `/v1/transcribe`, `/v1/transcribe/cancel` and `/v1/explain` use it, so a closed session gets `404` from them before any other work.
  - `SessionStore.get_for_replay(session_id)` returns a closed session too. It returns `None` only for an unknown or expired session, and renews `last_seen` only when the session is open. Only `StepService.handle` calls it, and an architecture test pins that.
- **No early rejection.** The `/v1/step` route does no session lookup of its own. After request validation (`422`, including an `audio` part), it calls `handle(req)`. `handle` looks the session up with `get_for_replay`, takes the lock, and only then checks for a replay, before anything can reject a closed session ("Order inside `/v1/step`", steps 0–2).
- **Re-checked under the lock.** `/v1/transcribe`, `/v1/transcribe/cancel` and `/v1/step` all check `session.closed` again after they take the lock, and answer `404` if it is set. A request queued behind the refusing request found the session open at lookup.
- **How long replay lasts.** A closed session's idle timer is not renewed after the refusing request. The session and its stored responses are removed 30 minutes later, by `purge_expired` or the next lookup, and from then on the replay also gets `404`. The phone's retries of one step end within about two minutes (3 attempts of at most 35 s each).
- **What closed sessions can't do.** No new planning, no transcription, no cancellation and no description. The only request that still succeeds is a repeat of a `step_id` whose response was stored before or at the refusal.

**States.**
- **Live:** `OPEN` (heard, waiting for the user), `HELD` (confirmed, the screen short-circuited, waiting for the retry), `CONFIRMING` (claimed by one `step_id`; planning in progress).
- **Terminal:** `COMPLETED`, `FAILED`, `CANCELLED`, `REPLACED`, `EXPIRED`, `UNUSABLE`.

| From | Event | To | Planner call |
| --- | --- | --- | --- |
| none | `/v1/transcribe`, new id → `heard` | `OPEN`, expires 90 s later | no |
| none | `/v1/transcribe`, new id → `not_heard`, `withheld` or `failed` | `UNUSABLE` (no text kept) | no |
| none | cancel for an id not seen yet | `CANCELLED` (a tombstone, no text) | no |
| any terminal state | the oldest terminal record when a 65th record is inserted | evicted; its id joins `retired_ids` and is refused for the session's life | no |
| `OPEN`, `HELD` | `/v1/transcribe` with a different id | `REPLACED`, before recognition starts | no |
| `OPEN`, `HELD` | cancel | `CANCELLED` | no |
| `OPEN`, `HELD` | 90 s since it was returned or last renewed (checked at every request, under the lock) | `EXPIRED` | no |
| `OPEN`, `HELD` | valid confirmation; the secret re-check fails | `CANCELLED`; reply `need_user` with the withheld phrase | no |
| `OPEN`, `HELD` | valid confirmation; the screen gives `user_input` or `cannot_see` | `HELD`; expiry renewed to now + 90 s | no |
| `OPEN`, `HELD` | valid confirmation; the screen gives `refused` | `CANCELLED`, and the session is closed | no |
| `OPEN`, `HELD` | valid confirmation that reaches planning | `CONFIRMING`, bound to that `step_id` | starts |
| `CONFIRMING` | a guarded decision; the response is stored | `COMPLETED` | **yes, once** |
| `CONFIRMING` | no guarded decision: a planner timeout, a `SarvamError`, two rejected replies, an unexpected exception, or the request task being cancelled | `FAILED`; the fixed `need_user` fallback is stored for that `step_id` | **yes, once** (at most `PLANNER_ATTEMPTS = 2` chat calls, as today) |
| any | the session expires (30 min idle) or is closed | gone with the session (`404`) | no |

**Invariants:**
- at most one live record per session;
- a record's transcript is erased on every terminal transition. For a goal turn that reached `COMPLETED` or `FAILED`, the text lives on only as the session goal;
- a record reaches `CONFIRMING` at most once;
- no record is still `CONFIRMING` when the lock is released: a `finally` block moves it to `FAILED` and stores the fallback.

**Invalid requests** get `409 transcription_invalid` and leave the state unchanged. The one exception: an `OPEN` or `HELD` record past its expiry becomes `EXPIRED` first. The invalid requests are:
- a confirmation of a `CONFIRMING`, `COMPLETED` or `FAILED` record under a different `step_id`;
- a confirmation of a `CANCELLED`, `REPLACED`, `EXPIRED` or `UNUSABLE` record;
- a confirmation whose id is unknown to the session, or whose text doesn't match;
- a goal-turn confirmation when the session already has a goal;
- a confirmation, or `/v1/transcribe`, with a retired id;
- `/v1/transcribe` with an id whose record is in any state other than `OPEN`, `HELD` or `UNUSABLE`;
- `/v1/transcribe` with a new id once the session has used `MAX_TRANSCRIPTION_IDS` ids.

**Order inside `/v1/step`.** This is `StepService.handle(request)`. Step 0 runs before the lock; steps 1–9 run under the session lock.
0. **Lookup** with `SessionStore.get_for_replay`. `None` (unknown or expired) → `404`. A closed session is returned, so that step 1 can run.
1. **Replay.** If `session.responses` holds this `step_id`, return it, with no validation and no planner. This covers retries after `COMPLETED`, `FAILED`, short-circuits and refusals, including a refusal that closed the session.
2. **Closed session** → `404`. This is the first check that can reject a closed session, and nothing in it plans, transcribes or cancels.
3. **Validate `confirmed_goal`**, if present → `409` when invalid.
4. **Secret re-check** of the confirmed text, using the goal or answer filter by purpose. On failure: the record becomes `CANCELLED`, and `need_user` with the withheld phrase is stored and returned.
5. **Screen policy** (`classify_screen`). `last_step` is not applied.
   - `refused`: the record, if any, becomes `CANCELLED`; the session is closed; the fixed reply is stored.
   - `user_input` or `cannot_see`: the record becomes `HELD` and is renewed; the fixed reply is stored.
6. **Apply `last_step`** events, as today.
7. **Claim** (only when `confirmed_goal` is present): the record becomes `CONFIRMING`, with `consumed_by` set to this `step_id`. There is no `await` between the check in step 3 and this assignment.
   - **Goal turn:** `session.goal` is set to the text, and the backend state machine gets its existing `goal_text` event.
   - **Answer turn:** the text is appended to the goal (`" | User's answer: …"`) if the planner's question was open when the user was recorded; otherwise it is ignored.
8. **No session goal** → `need_user` with the `NEED_USER` phrase, stored, with no planner call. This is how an unconfirmed transcript is refused.
9. **Plan** (`PLANNER_ATTEMPTS = 2`, guards), respond, speak, store. The record becomes `COMPLETED`, or `FAILED` with the stored fallback.

**Goal turn or answer turn.** This is decided at `/v1/transcribe`:
- **Goal turn** when the session has no goal yet.
- **Answer turn** otherwise. The record also captures `question_open = session.awaiting_answer`.
- `/v1/transcribe` itself changes no other session state.

**Atomic confirmation and idempotency** (single process, in memory):

| Requirement | How it is met |
| --- | --- |
| 1. Two concurrent confirmations never plan twice | `session.lock` serialises them; only the request holding the lock can claim |
| 2. Only one request moves an eligible record to `CONFIRMING` | The check (step 3) and the claim (step 7) happen under the lock, with no `await` between them |
| 3. A duplicate with the same `step_id` gets the original result | It waits for the lock, then step 1 replays the stored response |
| 4. A different `step_id` can't reuse a claimed record | `CONFIRMING`, `COMPLETED` and `FAILED` are invalid for a different `step_id` → `409` |
| 5. A lost response, then a retry, doesn't plan again | Step 1 replays |
| 6. Planning fails after the claim | The record becomes `FAILED`, and the fixed `need_user` fallback is stored for that `step_id`. A goal turn's goal stays in the session, as today, so a later step in the session plans again from it; the record itself can't be used again |
| 7. How the result or failure is stored and replayed | In `session.responses`, keyed by `step_id`, for the session's lifetime (as today); the fallback is stored the same way, text only if speech fails |
| 8. A timeout never re-runs the planner | The server's own deadline (`RESPONSE_DEADLINE_S = 32`) ends planning inside the lock and stores the fallback. A client-side timeout (35 s) doesn't stop the server: the retry waits for the lock and replays. If the request task is cancelled, the `finally` block stores the fallback before the lock is released |

**Cancellation races** (the session lock decides the order):
- **Cancel takes the lock first:** the record becomes `CANCELLED`; the confirmation then gets `409`, and the planner is never called.
- **Confirmation takes the lock first:** the cancel waits, then finds `COMPLETED` or `FAILED` and answers `already_confirmed`. Nothing is undone, and the phone, which has already ended its session, drops the late step result. If that confirmation was answered `refused`, the session is closed and the cancel gets `404`, which the phone ignores like any cancel result.
- **Repeated cancels** give the same answer and change nothing.
- **A new transcription** moves an `OPEN` or `HELD` record to `REPLACED`; a later confirmation of it gets `409`.

### Phone: voice-turn lifecycle (Task 3.6)

The phone's states combine the `SessionMachine` phase and the controller's `GoalGate`.

| Machine phase | Gate | Event | Next | What happens |
| --- | --- | --- | --- | --- |
| `LISTENING` | `IDLE` | second tap, "Done" or the cap | `THINKING` / `TRANSCRIBING` | `recorder.stop(onStopped)` returns at once; the bubble shows "Thinking"; the machine's `SendStep` is held, not sent |
| `THINKING` | `TRANSCRIBING` | `onStopped(null)` | `IDLE` (session ends) | "Microphone unavailable" |
| `THINKING` | `TRANSCRIBING` | `onStopped(wav)` | unchanged | The WAV goes to `/v1/transcribe`, with no screen |
| `THINKING` | `TRANSCRIBING` | `heard` for the current id | `AWAITING_CONFIRMATION` | Card shown; 60 s timer; bubble shows "Waiting" |
| `THINKING` | `TRANSCRIBING` | `not_heard`, `failed` or `409` | `IDLE` (session ends) | "Tap the bubble and say it again."; nothing planned |
| `THINKING` | `TRANSCRIBING` | `withheld` | `IDLE` (session ends) | "Please say only what you want to do…"; no transcript shown |
| `THINKING` | `TRANSCRIBING` | network failure after 3 attempts, or a second `SessionGone` | `IDLE` (session ends) | Connection problem; WAV dropped; best-effort cancel |
| `THINKING` | `AWAITING_CONFIRMATION` | first tap on "Yes" | `CONFIRMED` | The first screen read of the session; the held `SendStep` is sent with `confirmed_goal`; accessibility events subscribed |
| `THINKING` | `AWAITING_CONFIRMATION` | "No", 60 s, or Stop | `IDLE` (session ends) | Best-effort cancel; "Tap the bubble and say it again." (not after Stop) |
| `THINKING` | `CONFIRMED` | step response | `SPEAKING`, `WAITING`, `DONE` or `NEED_USER` | As the Phase 2 machine; gate back to `IDLE` |
| `THINKING` | `CONFIRMED` | `409` or `SessionGone` | `IDLE` (session ends) | "Tap the bubble and say it again."; best-effort cancel |
| `THINKING` | `CONFIRMED` | network failure after 3 attempts | `IDLE` (session ends) | Connection problem; best-effort cancel; never re-sent under a new `step_id` |
| any | `IDLE`, goal held after `user_input` or `cannot_see` | the retry request fails for good | `IDLE` (session ends) | As the two rows above |
| any | any | `refused` | `DONE`, then `IDLE` through `EndSession` | Goal dropped; no cancel (the backend closed the session); the final `refused` clip plays |
| any | any | Stop or the service stopping | `IDLE` | Everything cleared without blocking; late results dropped |

**Ignored, with the state unchanged:**
- bubble taps while `TRANSCRIBING` or `AWAITING_CONFIRMATION`;
- a second "Yes";
- a second Stop;
- `onStopped` or a `heard` result for an old id;
- any result after the session ended.

**The requested state names, mapped:**
- `RECORDING` is `LISTENING`.
- `PLANNING` is `CONFIRMED` with the step request in flight.
- `GUIDING` is `SPEAKING` or `WAITING`.
- `REFUSED` is `DONE` after a `refused` response, followed by `IDLE`.
- `CANCELLED` and `EXPIRED` are `IDLE` after a reject, the timeout or a `409`.

### Retry and idempotency rules

- **Transcribe.**
  - Up to 3 attempts with the same `transcription_id` and the same bytes (`RetryPolicy`), and the backend replays.
  - After the last failure: the WAV is dropped, the session ends with the connection problem, and a cancel is sent.
  - The user's next tap starts a new session.
- **Confirm.**
  - Up to 3 attempts with the same `step_id`. The first attempt that reaches the backend claims the record and plans; any later one waits and replays.
  - After the phone gives up: the session ends with the connection problem, and a cancel is sent (it answers `already_confirmed` if planning ran). The confirmation is never re-sent under a new `step_id`.
- **Retries after `user_input` or `cannot_see`.** Each is a new `step_id` carrying the same `confirmed_goal`. That is allowed because the record is `HELD`, not claimed.
- **Cancel.** One attempt, and the phone ignores the result. The 90 s expiry is the backstop.
- **`SessionGone` (404).**
  - During transcription: recreate the session once and transcribe the same WAV again under the same `transcription_id`.
  - On a request carrying a confirmed goal: the record died with the session, so the session ends with "Tap the bubble and say it again."
  - On a verification request without one: Phase 2 behaviour. Recreate once and re-send the same `stepId`; the new session has no goal, so the backend answers `need_user` without planning.
- **Verification requests without a held goal** (`last_step` results, ticks) keep the Phase 2 rule: after 3 failed attempts, `RequestFailed` → `NEED_USER` with the connection problem.
- **Timing.**
  - The phone's confirmation timeout (60 s) is shorter than the backend's expiry (90 s).
  - The phone's call timeout (35 s) is longer than the backend's response deadline (32 s), so a retry normally finds the stored result.

### Who enforces what

| Guarantee | Enforced by | Pinned by |
| --- | --- | --- |
| No planner call before confirmation | Backend: planning only at step 9 of `handle`, after a claim or from a goal an earlier claim set | Spy port with zero chat calls across every unconfirmed request (Task 3.0, `test_planning_boundary.py`) |
| The transcription stage can't reach the planner | Backend: `TranscriptionService` receives only a `Transcriber`; its module imports nothing that plans | AST and signature tests, plus mypy strict |
| No other route sets a goal | Backend: no audio path in `StepService`; no typed `goal_text` (P3-N); `session.goal` is assigned only in the claim | AST test over `src/nativeguide` |
| Same session, same record, matching text, expiry, no reuse | Backend: the record lives inside the session and is checked under the session lock | Task 3.0 tests |
| No id is reused within a session, even after its record is evicted; memory per session is bounded | Backend: `retired_ids` and `MAX_TRANSCRIPTION_IDS` | `test_an_evicted_tombstone_still_refuses_its_id`, `test_a_session_accepts_at_most_256_transcription_ids` |
| A refusal is replayed by its own `step_id`; nothing else works on a closed session | Backend: `get_for_replay` used only by `handle`; replay before the closed check; `closed` re-checked under the lock | `test_a_refused_session_replays_the_same_step_and_refuses_everything_else` (HTTP), `test_requests_queued_behind_a_refusal_get_session_not_found`, `test_only_the_step_service_can_see_a_closed_session` |
| At most one planning run per confirmation, with deterministic replay | Backend: the session lock, the claim with no `await` in between, `session.responses`, and the `finally` guard | Concurrency, timeout, failure and cancellation tests (Task 3.0) |
| Audio never reaches the planning endpoint | Backend (`422` for an `audio` part) and phone (`GuideApi.step` has no audio parameter) | API test; the compiler |
| No screen before confirmation | Phone (no read before "Yes"); backend (`TranscribeRequest` refuses a `screen` field) | `GuideControllerTest`; API test |
| Nothing shown before "Yes"; one request per "Yes"; stale results dropped | Phone | `GuideControllerTest`, `GoalGateTest` |
| A secret is never stored, returned or shown | Backend (filter before storing or returning, and again before planning); phone (no transcript exists to show for `withheld`) | Task 3.0 tests; `withheldResultNeverShowsATranscript` |

### Limits (stated openly)

- **In memory, one process.** Pending records live in process memory, like sessions today, in the single backend process (`scripts/run-backend.ps1` starts one uvicorn process). They are lost on restart, and the user then gets `404` or `409` and says it again. There is no persistence, and no multi-worker or distributed guarantee: the session lock is an `asyncio.Lock`.
- **The lock is held for the whole request,** including recognition (up to 28 s) and planning (up to 32 s). A cancel or a retry for the same session waits that long. That is accepted for one phone per session.
- **Cancel is best effort.** The bound is the 90 s expiry, renewed only by a valid confirmation that short-circuits.
- **Per-session bounds, not a global one.** A session keeps at most 64 records and accepts at most 256 transcription ids over its life. A session that reaches 256 must be replaced: the user repeats one utterance. The number of sessions is bounded only by the idle expiry and the demo token, as in Phase 1.
- **A closed session lingers for replay.** After `refused`, only its stored responses remain, for up to 30 minutes. They hold what the phone was already sent, and nothing else.
- **Recognition has no screen hints.** On-screen words may be misheard more often. The user sees the transcript before anything is planned.
- **A planner failure keeps a goal turn's goal**, as Phase 1 does. A later spoken turn in the same session is an answer turn, which is ignored if no question is open; the planner then re-plans from the stored goal.
- **No other route into planning remains**: there is no audio path in `StepService` (P3-M) and no typed goal (P3-N). `/v1/explain` describes a screen without planning, and the Phase 3 phone doesn't call it.

## Platform findings and validation status (microphone)

Labels used: **Documented** (an authoritative source establishes it), **Planned** (in this plan), **Tested** (executed, with evidence), **Unverified** (not yet demonstrated), **Assumption** (plausible, not guaranteed), **Not established** (no authoritative source either way). Official pages were read on 2026-12-27. For this revision, R7 was read again in full for D16. Nothing in this section is **Tested** yet.

### Documented platform behaviour

| # | Topic | What the official documentation establishes | Source |
| --- | --- | --- | --- |
| D1 | Audio input sharing before Android 10 | "Before Android 10 the input audio stream could only be captured by one app at a time"; otherwise "an error would be returned when you called AudioRecord.startRecording() and the recording would not start." | [R5] |
| D2 | Android 9 background capture | "only apps running in the foreground (or a foreground service) could capture the audio input. When an app without a foreground service or foreground UI component started to capture, the app continued running but received silence". The Android 9 changes page: if an app is running in the background, "Your app cannot access the microphone or camera." | [R5], [R9] |
| D3 | Accessibility services before Android 10 | The only accessibility-related rule is an exception for a privileged app with `android.permission.CAPTURE_AUDIO_HOTWORD` using the `HOTWORD` source, a permission this app cannot hold. Nothing documents ordinary accessibility capture on API 26–28. | [R5] |
| D4 | Accessibility services on Android 10+ | Under "Android 10 behavior": "'Privileged' apps ... include the Google Assistant, and all accessibility services." "If the service's UI is on top, both the service and the app receive audio input." "If the service is not on top, this case is treated like the ordinary two-app case." The page **does not define** what counts as "on top". Android 11 keeps this scheme and adds `setPrivacySensitive()`. No changes for Android 12–15 are stated on that page. | [R5] |
| D5 | (A) General foreground-service start from the background (target 31+) | "Apps that target Android 12 (API level 31) or higher can't start foreground services while the app is running in the background, except for a few special cases." Without an exemption: `ForegroundServiceStartNotAllowedException`. The exemptions **include** "The user performs an action on a UI element related to your app. For example, they might interact with a bubble, notification, widget, or activity." The page doesn't say whether an accessibility overlay counts as a "bubble", and no exemption names accessibility services. | [R1] |
| D6 | (B) While-in-use rule (microphone foreground services) | "if an app wants to launch a foreground service that needs while-in-use permissions (for example, body sensor, camera, microphone, or location permissions), it cannot create the service while the app is in the background, even if the app falls into one of the exemptions from background start restrictions."<br>Exemptions:<br>• "A system component starts the service."<br>• "The service starts by interacting with app widgets."<br>• "The service starts by interacting with a notification."<br>• "The service starts as a PendingIntent that is sent from a different, visible app."<br>• a device-owner DPC; the VoiceInteractionService app; `START_ACTIVITIES_FROM_BACKGROUND`.<br>**No UI-element or bubble entry.**<br>Otherwise "it throws a `SecurityException`"; "On Android 14 or higher, your app gets the exception as soon as it tries to create the foreground service."<br>Android 11: "If your app starts a foreground service while running in the background, the foreground service cannot access the microphone or camera." | [R1], [R10] |
| D7 | Microphone foreground-service declaration (Android 14) | `foregroundServiceType="microphone"`, `FOREGROUND_SERVICE` plus `FOREGROUND_SERVICE_MICROPHONE`, `RECORD_AUDIO` granted, and `startForeground(..., FOREGROUND_SERVICE_TYPE_MICROPHONE)`. "Permissions must be requested and granted before the app attempts to call startForeground()." Also: "you cannot create a microphone foreground service while your app is in the background ... with a few exceptions." | [R2], [R3] |
| D8 | Android 15 | The `SYSTEM_ALERT_WINDOW` foreground-service exemption needs a visible `TYPE_APPLICATION_OVERLAY` window. No other while-in-use change is stated. | [R4] |
| D9 | Concurrent-capture silencing signal (API 29+) | `AudioRecordingConfiguration.isClientSilenced()`: "Returns true if the audio returned to the client is currently being silenced by the audio framework due to concurrent capture policy (e.g the capturing application does not have an active foreground process or service anymore)." `AudioRecord.getActiveRecordingConfiguration()`: "a valid AudioRecordingConfiguration if this recorder is active or null otherwise." | [R6], [R7] |
| D10 | What a silenced client's `read()` returns | **Not stated.** `read()` documents only "zero or the positive number ... read, or one of the following error codes". | [R7] |
| D11 | Background activity starts (path B) | The exemptions include "The app has a visible window, such as an activity in the foreground" and "The app is bound by a service that has been granted permission to start background activities." **Not stated** whether an accessibility service or a `TYPE_ACCESSIBILITY_OVERLAY` window qualifies. | [R8] |
| D12 | Device-wide microphone toggle (Android 12+, on supported devices) | "When the user turns off microphone access, your app receives silent audio." When an app that needs the microphone is launched with the toggle off, "the system reminds the user that the device-wide toggle is turned off." What happens to a recording **already in progress** when the toggle is turned off is **not stated**. "The toggles mentioned in this section shouldn't require changes to your app's logic, as long as you follow privacy best practices." | [R11] |
| D13 | Reading the toggle | The public `SensorPrivacyManager` API has only `supportsSensorToggle(int sensor)` (API 31) and `supportsSensorToggle(int toggleType, int sensor)` (API 33): "Checks if the given toggle is supported on this device". **There is no public method to read whether the toggle is on, and no public listener.** No page says `isClientSilenced()` reflects the toggle. | [R12], [R6] |
| D14 | Recording-configuration callbacks (API 29+) | "You must call `AudioRecord.registerAudioRecordingCallback()` before the capture is started. The callback is executed only when the app is receiving audio and a change occurs." The possible changes include "Capture silenced or unsilenced".<br>`registerAudioRecordingCallback(Executor, AudioRecordingCallback)`: "A callback is received when the capture path configuration changes (pre-processing, format, sampling rate...) or capture is silenced/unsilenced by the system." Events "are dispatched through this `Executor`". `unregisterAudioRecordingCallback` removes it.<br>`onRecordingConfigChanged(List)`: "Called whenever the device recording configuration has changed", with a "list containing the results of `AudioManager.getActiveRecordingConfigurations()`".<br>**Not stated:** what that list holds for a callback registered on an `AudioRecord`; whether `stop()` or `release()` affects callbacks. | [R5], [R7], [R13], [R14] |
| D15 | `read()` errors | `ERROR_DEAD_OBJECT`: "if the object is not valid anymore and needs to be recreated." `ERROR_INVALID_OPERATION`: "if the object isn't properly initialized". | [R7] |
| D16 | Reading, stopping and releasing `AudioRecord` | **Read modes.** `read(byte[], int, int, int readMode)` (API 23): "With `READ_BLOCKING`, the read will block until all the requested data is read. With `READ_NON_BLOCKING`, the read will return immediately after reading as much audio data as possible without blocking." The 3-argument `read(byte[], int, int)` **does not state** whether it blocks.<br>**`stop()`:** "Stops recording." Whether it ends a `read()` in progress is **not stated**.<br>**`release()`:** "Releases the native AudioRecord resources. The object can no longer be used and the reference should be set to null after a call to release()". Whether it is safe while another thread is in `read()` is **not stated**.<br>**Threads:** the class makes **no thread-safety statement**.<br>**Dead object:** `ERROR_DEAD_OBJECT` "is not returned if some data was successfully transferred. In this case, the error is returned at the next read()". | [R7] |

### Plan decisions that follow (Planned)

- **No foreground service** (P3-K). A bubble tap may meet D5's UI-element exemption. D6 applies separately to microphone services and has no such exemption, so creating one from the background is expected to throw.
- **API 29+: concurrent-capture silencing is read from the system signal, through a callback plus a poll.**
  - **Before `startRecording()`:** register an `AudioRecordingCallback` on the `AudioRecord`; D14 requires registering before capture starts.
    - Its executor runs the callback in place, on whatever thread the framework delivers it from. The callback only sets `configurationChanged`, an `AtomicBoolean` that the reader reads and clears in one step. The reader thread acts on that flag.
    - So every decision about one recording is made on one thread, and the callback can never race the buffer. Task 3.5 states which thread writes and reads each shared flag.
  - **Right after `startRecording()`:** read `getActiveRecordingConfiguration()?.isClientSilenced`; `true` → path B.
    - This catches silencing already in place before the first chunk, which a callback "executed only when … a change occurs" may never report.
  - **When the flag is set:** re-read `getActiveRecordingConfiguration()` for this recorder rather than trusting the callback's list, whose contents for an `AudioRecord` registration aren't stated (D14).
  - **Poll every 0.5 s of audio as a backstop.** Callback delivery to an accessibility-service client is **Unverified** (U4); a missed callback costs at most 0.5 s.
  - **A `null` configuration, or `false`,** means only "not reported as silenced". It is never treated as proof that speech was captured.
  - **Silencing ends the recording.** The partial audio is discarded and path B opens. A later "unsilenced" change for that recording has no effect, because the recording is already over.
  - **Clean-up.** Every way a recording ends leads to one clean-up: `stop()`, then unregister the callback, then `release()`, exactly once.
    - Before the reader thread starts, only the main thread has touched the recorder, so a failed start is cleaned up there.
    - After the reader thread starts, only the reader thread runs the clean-up (next bullet).
    - A callback that still arrives afterwards is dropped by the session's ended state and generation check (Task 3.5), and by the controller's phase check (Task 3.6).
- **Stopping a recording (D16).** A stop flag alone cannot interrupt a blocking read, and the docs say nothing about `stop()` or `release()` during a read. So:
  - **Non-blocking reads only.** The reader only ever calls `read(buffer, 0, size, READ_NON_BLOCKING)`, which exists since API 23 (voice needs API 29+) and returns at once. When it returns 0, the reader sleeps 10 ms. Every turn of the loop therefore re-checks the stop flag.
  - **One owner at a time.**
    - The main thread creates the recorder, registers the callback, starts it and checks it before any reader exists.
    - `Thread.start` then hands the recorder to the reader thread, which gives the hand-over a happens-before edge.
    - From then on only the reader touches the `AudioRecord`: it reads, and in its `finally` it runs the clean-up. The main thread never stops, unregisters or releases a recorder a reader owns.
  - **Stop and discard never block the main thread.** They set `stopRequested`, an `AtomicBoolean` that only the main thread writes and the reader reads at the top of every loop turn. They also advance the generation, so nothing the reader posts reaches the controller, and return at once. The UI updates immediately.
  - **Delivery.** After its clean-up, the reader builds the WAV on its own thread and posts it to the main thread in exactly one exit message. The post gives the happens-before edge, so the main thread never joins the reader. Who receives the WAV is decided only on the main thread, so it is delivered at most once.
  - **The 500 ms limit.**
    - `stop` posts a main-thread timer. If the reader hasn't delivered within 500 ms, the stop callback gets `null`: no audio.
    - `start` then answers `BUSY` until the reader's exit post arrives. The reader still releases the recorder itself when its read returns.
  - **Repeats and late events.** A second stop or discard does nothing. Late callbacks and late reader posts are ignored.
  - **Service shutdown.**
    - It calls `discard`, which doesn't block.
    - Reader threads are daemon threads, so they never hold the process open.
    - A reader inside a read releases the recorder when the read returns. If the process dies first, the system reclaims the recorder.
- **Device-wide microphone toggle: not detectable** (D12, D13).
  - The recorder records normally and sends what it gets to `/v1/transcribe`.
  - P3-L ensures that nothing heard from that audio is planned until the user confirms it.
  - DT7 records what the emulator and a phone actually report.
- **API 26–28: voice is not offered in Phase 3** (P3-K). The earlier "empty transcript → `need_user`" recovery is withdrawn.
  - Android documents that blocked capture can deliver silence (D2).
  - Nothing documents what Saaras returns for silence (U7), so an empty transcript can't be relied on.
- **Diagnostics only.** Each recording logs `capture path=A|B silenced=<true|false|na> nonZero=<true|false> callback=<true|false>`. `callback` records whether any configuration callback arrived. `nonZero` and `callback` exist for device testing and never drive behaviour.

### Unverified items, assumptions and limitations

- **U1 (Unverified).** API 33, 34 and 35: with the bubble visible, path A delivers real audio while another app is in the foreground. D4 applies, but "on top" is undefined. → DT1–DT3.
- **U2 (Unverified).** API 26–28: voice is not offered in Phase 3 (P3-K), so nothing there is claimed. Screen reading and the overlays on API 26–28 are also unverified on a device, because no image is installed.
- **U2b (Unverified).** API 29–32: voice is planned but untested, because no images are installed.
- **U3 (Unverified).** An accessibility service can start the path-B `ListenActivity` from a bubble tap (D11 is silent). → DT4.
- **U4 (Assumption).** For an accessibility-service client, `isClientSilenced()` and the configuration callback actually report concurrent-capture silencing. → DT8 records both.
- **U5 (Assumption).** System-wide microphone switches and OEM audio stacks behave like the documented policy. → physical devices.
- **U6 (Documented limitation).** The device-wide toggle can't be detected (D13). What the recorder sees while the toggle is off, and when it is switched off mid-recording, stays unknown until DT7 runs.
- **U7 (Not established).** What Saaras returns for silent or near-silent audio. P3-L doesn't depend on the answer.
- **U8 (Unverified).** On the target devices, `READ_NON_BLOCKING` returns promptly, and the 10 ms idle sleep loses no audio. The record buffer of at least 3,200 bytes holds 100 ms. → DT1 (`nonZero=true`; in a live run the whole utterance is transcribed) and DT10.
- **U9 (Assumption).** The Kannada and Hindi confirmation labels (Task 3.4) are drafts. They need a native speaker's check before the demo. Their rendering on the emulator is checked in Task 3.9.

### Device tests still required (results in `docs/checklists/phase3-e2e.md`; all **Unverified** until run)

Primary acceptance targets are the API 33, 34 and 35 emulators. API 26–28 is out of Phase 3 device acceptance (U2).

For every test, record:
- API level, capture path, `silenced`, `callback`, `nonZero`, any exception, and what the app showed;
- the order of the backend's `sarvam_call name=…` log lines. These carry the call name and duration only, never content. A planner run shows as `sarvam_call name=chat`.

**On emulators (API 33, 34, 35):**
- **DT1 (API 34): delayed speech.** Settings in the foreground, NativeGuide in the background. Tap the bubble, wait 2 s before speaking, speak, tap.
  - Pass:
    - the capture line shows `nonZero=true`, and the transcription request returns HTTP 200;
    - the 2 s of initial quiet doesn't open path B;
    - the confirmation shows the heard goal (in fake mode with P3-A, the fixed demo goal);
    - the backend log shows `sarvam_call name=transcribe` and **no** `sarvam_call name=chat` before "Yes", and nothing is presented before "Yes";
    - after "Yes", the step is presented;
    - no `SecurityException` or `ForegroundServiceStartNotAllowedException` occurs.
  - Whether the speech itself was heard is checked only with a live key, and is optional in Phase 3.
- **DT2 (API 33)** and **DT3 (API 35):** the same steps.
- **DT5: permission revoked after setup.** Revoke the microphone permission in App info, then tap.
  - Pass: "Microphone unavailable", no capture line, and no transcription request.
- **DT6: quiet input.** In a quiet room, tap, say nothing for 5 s, tap.
  - Pass: no path B, no "Microphone unavailable", and logcat shows the capture line with `path=A` followed by the transcription request's HTTP 200.
  - In fake mode the confirmation shows the fixed demo goal, so the reply text isn't the check.
  - In a live run, record what came back (`not_heard`, or a heard text). If a text is shown, "No, try again" ends the session with nothing presented and no `sarvam_call name=chat` after the transcription.
- **DT7: device-wide microphone toggle.** Run on an API 33+ emulator if `SensorPrivacyManager.supportsSensorToggle(MICROPHONE)` is true there (record the value); otherwise on a physical phone.
  1. Grant NativeGuide the microphone permission.
  2. Turn microphone access off with the device-wide privacy control (Privacy settings or the quick-settings tile).
  3. Tap the bubble, speak, tap.
  4. Record the fields above, plus any system reminder.
  5. **Variant 7b:** with access on, start a recording, turn access off mid-recording from quick settings, then tap to stop. Record the same fields.
  6. Turn access back on and tap again (recovery).
  - **Expected, from documentation only:** the audio is silent (D12). Whether `silenced` or `callback` changes isn't documented, so those values are recorded, not asserted.
  - **Pass:**
    - no `sarvam_call name=chat` appears, and no step, highlight or instruction audio is presented, unless the user confirms a heard goal;
    - "No, try again" ends the session;
    - after access is turned back on, a fresh tap records normally (`nonZero=true`).
  - In fake mode the confirmation shows the fixed demo goal even for silent audio. That is the gate working: the check is that nothing is planned or presented before "Yes".
  - A live-key run, if done, records what Saaras returned for the silent audio (U7).
- **DT9: recovery after a failed capture.** After DT5 or DT7, restore access and tap.
  - Pass: a fresh recording starts (`nonZero=true`), and no earlier recording or confirmed goal is attached.
- **DT10: stop and restart.** Five times: tap to start, long-press to Stop within 1 s, then tap again.
  - Pass: each new tap starts a fresh recording (no "Microphone unavailable" from `BUSY`); Stop clears the bubble within 1 s; no exception in logcat.

**On a physical device** (in Phase 3 if one is available, otherwise Phase 5):
- **DT1 and DT7 again on an Android 12+ phone** (U1, U5; OEM toggles may differ).
- **DT8: concurrent-capture silencing.** Start a voice-recorder app recording in the foreground, then tap the bubble. It can be tried on an emulator if a recording app is available there.
  - Expected (D4): if NativeGuide's UI doesn't count as "on top", it is treated like an ordinary second app and may be silenced. Record `silenced`, `callback` and the path.
  - Pass:
    - if silencing is reported, path B opens and nothing records until "Tap to speak";
    - if it isn't reported and the audio is silent, nothing is planned unless the user confirms a heard goal (P3-L).
- **DT4: path B.** The sheet opens from a bubble tap, and recording begins only after "Tap to speak". This needs a target that blocks path A (for example DT8). Otherwise it stays **Unverified on a device**; unit tests cover the controller logic.

### Risk register (Phase 3)

| Risk | Effect | Mitigation in this plan | Status |
| --- | --- | --- | --- |
| Pending records and sessions are in memory only | A backend restart loses them; the user must speak again | Clear `404`/`409` handling on the phone | Accepted for the MVP |
| The session lock is held through recognition and planning | A cancel or a retry for that session waits up to about 32 s | One phone per session; the phone ignores the cancel's result and the retry replays | Accepted |
| Cancel is best effort | A record stays open up to 90 s after "No" | Expiry; a confirmation still needs the same session, id and text | Accepted |
| Recognition without screen hints | On-screen words are misheard more often | The user sees and confirms the transcript before anything is planned | Open; measured in a live run |
| `refused` closes the session | The user must tap again after leaving a banking app | The phone already ends the session on `refused` (Phase 2) | Accepted |
| A closed session's stored responses stay for up to 30 min | Responses the phone was already sent stay in memory a little longer | Replay only by the same `step_id`; erased at idle expiry; never renewed after closing | Accepted |
| Per-session id budget (256) | A session that reaches it must be replaced; the user repeats one utterance | Phone ends the session on `409`; the next tap gets a fresh session | Accepted |
| No global session cap | A token holder could create many sessions, each up to its per-session bound | Demo token; 30 min idle expiry; one process for the demo (unchanged from Phase 1) | Accepted for the MVP |
| Typed goals removed (P3-N) | No typed goal until Phase 4 designs one | The Phase 3 phone never used it | Needs approval |
| The confirmation card is text only | Users who struggle to read may not follow it | Large type and two 56 dp buttons; a spoken read-back would need text-to-speech on `/v1/transcribe` and is not in scope | Open, for Phase 4 |
| Draft Kannada and Hindi labels | A wrong or unclear label on the card | Native speaker's check before the demo (U9) | Open |
| Non-blocking read polling | CPU wake-ups every 10 ms, or lost audio | Buffer ≥ 100 ms; DT1, DT10 (U8) | Unverified |
| A reader stuck in a native read | The stop gets no audio, and the next recording is `BUSY` until the read returns | 500 ms limit, no main-thread wait, reader-owned release | Unverified on a device; JVM tests only simulate it |
| Microphone behaviour on real devices | See U1–U8 | DT1–DT10 | Unverified |

### References

- [R1] https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- [R2] https://developer.android.com/develop/background-work/services/fgs/service-types
- [R3] https://developer.android.com/about/versions/14/changes/fgs-types-required
- [R4] https://developer.android.com/about/versions/15/behavior-changes-15
- [R5] https://developer.android.com/media/platform/sharing-audio-input
- [R6] https://developer.android.com/reference/android/media/AudioRecordingConfiguration
- [R7] https://developer.android.com/reference/android/media/AudioRecord
- [R8] https://developer.android.com/guide/components/activities/background-starts
- [R9] https://developer.android.com/about/versions/pie/android-9.0-changes-all
- [R10] https://developer.android.com/about/versions/11/privacy/foreground-services
- [R11] https://developer.android.com/training/permissions/explaining-access (section "Toggles")
- [R12] https://developer.android.com/reference/android/hardware/SensorPrivacyManager
- [R13] https://developer.android.com/reference/android/media/AudioRecordingMonitor
- [R14] https://developer.android.com/reference/android/media/AudioManager.AudioRecordingCallback

### Confirmed facts (this repository)

- **Contract:** `step-api.md` (commit d6b823a) says `user_input`, `cannot_see` and `refused` don't consume `last_step` or `audio`.
  - Nine backend tests pin this, and a mutation run showed they can fail. They are rewritten under P3-M option A.
  - The nine are `test_policy_short_circuit_leaves_state_unchanged` plus eight parametrised cases; `pytest --collect-only -k short_circuit` lists exactly these nine.
  - All nine call `StepService.handle(request, audio)`. Two of them assert that one call transcribes and plans.
- **Locking and replay today:** `StepService.handle` holds `session.lock` for the whole request, including hearing, planning and speech, and stores every response in `session.responses` by `step_id` for the session's lifetime (`steps.py` `handle`; `sessions.py` `Session`). Task 3.0's atomic claim relies on both.
- **Hearing today:** `_hear` passes the first 50 distinct labels as hints, and retries once without them on a non-timeout error, but only when there were labels; with none it makes one attempt (`steps.py`).
- **Typed goal today:** `SessionCreate.goal_text` is passed to `SessionStore.create(language, goal)` and planned with no confirmation (`schemas.py`, `app.py`, `sessions.py`). P3-N removes it.
- **Answer turns today:** `awaiting_answer` is read and cleared at the start of every step, before the screen policy runs (`steps.py`, `_step`).
- **State machine:** `SessionMachine` emits `EndSession` on `TASK_DONE` and `REFUSED`, and ignores any response whose `stepId` isn't the pending one (Phase 2, `SessionMachine.kt`). A tap in `NEED_USER` records again without a new session, so answer turns reach `/v1/transcribe` too. The machine has no stop-recording effect: the second tap emits `SendStep(withRecording = true)`.
- **Prompt:** the planner prompt renders elements as `[id] role "label" (bounds) state` without `clickable` (`prompt.py`, `_render_element`).
- **Fake mode today:** it answers every plan with `task_done` and transcribes to an empty string (`api/app.py`, `DemoSarvam`).
- **Empty screen and empty transcript:** a snapshot with no elements gets `cannot_see` (`policy.py`, `classify_screen`). With no goal, the reply is `need_user` with the fixed `NEED_USER` phrase (`steps.py`).
- **Spoken input goes to the planner in two ways today:** as the first goal, and as an answer to the planner's own question (`awaiting_answer`). Both become transcribe, confirm, claim.
- **Secret filters:** `goal_reveals_secret` for a first goal and `may_reveal_secret` for an answer (`guards.py`). Both are reused unchanged. `guards.py` also holds the planner's `check_decision` and `parse_decision`, which the transcription module must not import.
- **Call logs:** every Sarvam call is logged at INFO as `sarvam_call name=<method> ms=<n>`, with no content (`timing.py`). The default log level is INFO (`config.py`).
- **Sessions:** in memory, with ids from `secrets.token_urlsafe(16)`, a 30-minute idle expiry and a per-session `asyncio.Lock` (`sessions.py`).
- **Installed emulator images:** API 33–36.1 only (spec section 5).

---

### Task 3.0: Contract v0.2 and the backend's two-stage turn (P3-L, P3-M option A, P3-N)

Runs first: Tasks 3.2, 3.6 and 3.8 depend on it.

**Files:**
- **Contract:**
  - Modify `shared/contract/step-api.md` to v0.2: "Endpoints (contract v0.2)", "Contract shapes" and the rewritten rules above, plus the `409` row in the error table.
  - Create these files in `shared/contract/examples/`: `transcribe-request.json`, `transcribe-response.json`, `transcribe-cancel-request.json`, `transcribe-cancel-response.json`, `step-request-confirmed.json`.
- **Source:**
  - Modify `backend/src/nativeguide/domain/models.py`, `backend/src/nativeguide/api/schemas.py`, `backend/src/nativeguide/services/sessions.py`, `backend/src/nativeguide/services/steps.py`, `backend/src/nativeguide/api/app.py`.
  - Create `backend/src/nativeguide/services/transcriptions.py`.
- **New tests:**
  - `backend/tests/services/test_transcriptions.py`, `backend/tests/services/test_confirmed_steps.py`, `backend/tests/services/test_planning_boundary.py`, `backend/tests/api/test_two_stage.py`.
  - `backend/tests/conftest.py`, with the shared fixtures `seed_goal` (test-only: sets `session.goal`) and `confirmed_turn` (transcribes a scripted text and returns its `ConfirmedGoal`).
- **Changed tests:**
  - `backend/tests/services/test_steps.py`:
    - the nine are rewritten as listed in P3-M;
    - every `handle(request, None)` loses its second argument;
    - tests whose subject is hearing move to `test_transcriptions.py`;
    - `make()` seeds its goal with `seed_goal`.
  - `backend/tests/services/test_sessions.py`: `create(language)`; goals are set with `seed_goal`. One new test, `test_a_closed_session_is_found_only_for_replay` (Step 1).
  - `backend/tests/api/test_app.py`:
    - These five tests post audio to `/v1/step` and move to `test_two_stage.py`, rewritten against `/v1/transcribe`: `test_a_step_with_audio_sets_the_transcript`, `test_a_spoken_goal_holding_a_secret_is_not_kept_or_echoed`, `test_a_spoken_goal_that_only_mentions_a_code_is_kept_and_echoed`, `test_audio_at_the_limit_is_accepted`, `test_oversized_audio_gets_413`.
    - `new_session` sends only the language. The ten tests that relied on its default typed goal get a confirmed goal through `/v1/transcribe` and a confirming `/v1/step`.
  - `backend/tests/domain/test_models.py`: the new shapes.

**Interfaces:**
- Consumes: `StepService`, `SessionStore`, `Session`, `goal_reveals_secret`, `may_reveal_secret`, `classify_screen`, `SarvamPort.transcribe`, `TimedPort`, `PLANNER_ATTEMPTS`, `RESPONSE_DEADLINE_S`.
- Produces, in `domain/models.py`:
  - `class ConfirmedGoal(_Model): transcription_id: str` (1–64 characters)`; text: str` (1–2,000 characters)
  - `StepRequest.confirmed_goal: ConfirmedGoal | None = None`, and `StepRequest.step_id` bounded to 1–64 characters
  - `class TranscribeStatus(StrEnum): heard; not_heard; withheld; failed`
  - `class TranscribeRequest(_Model): session_id: str; transcription_id: str` (1–64)`; language: Language`, with unknown fields forbidden
  - `class TranscribeResponse(_Model): status: TranscribeStatus; transcription_id: str; transcript: str | None = None`
- Produces, in `api/schemas.py`:
  - `SessionCreate(BaseModel)` with only `language: Language` and `model_config = ConfigDict(extra="forbid")` (P3-N)
  - `class CancelTranscription(BaseModel): session_id: str; transcription_id: str`, with unknown fields forbidden
  - `class CancelStatus(StrEnum): cancelled; already_confirmed; already_closed` and `class CancelResult(BaseModel): status: CancelStatus`
- Produces, in `services/transcriptions.py`:
  - `PENDING_TTL_S = 90.0`, `TRANSCRIBE_BUDGET_S = 28.0`, `MAX_TRANSCRIPTIONS = 64`, `MAX_TRANSCRIPTION_IDS = 256`
  - `class Transcriber(Protocol): async def transcribe(self, audio_wav: bytes, language: Language, keyterms: list[str]) -> str`
  - `class PendingState(StrEnum): OPEN; HELD; CONFIRMING; COMPLETED; FAILED; CANCELLED; REPLACED; EXPIRED; UNUSABLE`
  - `@dataclass class PendingTranscription: id: str; state: PendingState; status: TranscribeStatus | None; transcript: str | None; purpose: Literal["goal", "answer"]; question_open: bool; expires_at: float; consumed_by: str | None = None`
  - `class TranscriptionNotValid(Exception)`, mapped to `409 {"error": "transcription_invalid"}`
  - Record functions. All are called only under the session lock, never with an `await` between check and change:
    - `def check_confirmation(session: Session, goal: ConfirmedGoal, step_id: str, now: float) -> PendingTranscription`: raises `TranscriptionNotValid` for every invalid case in the lifecycle table, and expires a record past `expires_at`;
    - `def hold(record, now) -> None`;
    - `def claim(record, step_id) -> None`;
    - `def finish(record, completed: bool) -> None`;
    - `def close(record, state: PendingState) -> None`: also erases the transcript.
    - `def insert(session: Session, record: PendingTranscription) -> None`: the only way a record enters `session.transcriptions`. When the map holds `MAX_TRANSCRIPTIONS`, it first evicts the oldest terminal record and adds its id to `session.retired_ids`.
    - `def id_state(session: Session, transcription_id: str) -> PendingTranscription | Literal["retired", "over_budget", "new"]`: classifies an id before any other check. `"over_budget"` means a new id once `len(transcriptions) + len(retired_ids) >= MAX_TRANSCRIPTION_IDS`.
  - `class TranscriptionService(transcriber: Transcriber, sessions: SessionStore, clock: Callable[[], float] = time.monotonic, ttl_s: float = PENDING_TTL_S, budget_s: float = TRANSCRIBE_BUDGET_S)`, with:
    - `async def transcribe(req: TranscribeRequest, audio_wav: bytes) -> TranscribeResponse`
    - `async def cancel(session_id: str, transcription_id: str) -> CancelStatus`

    Both look the session up with `SessionStore.get`, and check `session.closed` again after taking the lock. They raise `SessionNotFound` for an unknown, expired or closed session.
- Produces, in `services/sessions.py`:
  - `Session` gains:
    - `transcriptions: dict[str, PendingTranscription]`, ordered, at most `MAX_TRANSCRIPTIONS`;
    - `retired_ids: set[str]`, at most `MAX_TRANSCRIPTION_IDS - MAX_TRANSCRIPTIONS`;
    - `closed: bool = False`.
  - `SessionStore.create(language: Language) -> Session`, with no goal (P3-N).
  - `SessionStore.get(session_id: str) -> Session | None`: as today, and also `None` for a closed session, which it doesn't renew.
  - `SessionStore.get_for_replay(session_id: str) -> Session | None`: returns a closed session too, and renews `last_seen` only for an open one. Its only caller is `StepService.handle`.
  - `SessionStore.close(session_id: str) -> None`: sets `closed`, and erases `goal`, history, `transcriptions` and `retired_ids`. It keeps `responses`, for replay only ("Closed sessions and replay").
- Produces, in `services/steps.py`:
  - `async def handle(self, req: StepRequest) -> StepResponse`, the only planning entry. It follows "Order inside `/v1/step`" above, steps 0–9 (lookup with `get_for_replay`, then replay before the closed check), and keeps the `finally` guard.
  - `_hear` and every `audio_wav` parameter are removed. `transcript` is always `None`.
  - Private `_claim(session, record, req)`: the only production code that assigns `session.goal` (apart from `SessionStore.close`).
  - `explain` is otherwise unchanged. Its existing lookup goes through `SessionStore.get`, so a closed session gets `404`.
- Produces, in `api/app.py`:
  - `POST /v1/transcribe`: multipart `request` plus required `audio`; `413` over `MAX_AUDIO_BYTES`.
  - `POST /v1/transcribe/cancel`.
  - `POST /v1/step`: the `request` part only. An `audio` part gets `422` (loc `["body", "audio"]`) before any other work. The route does no session lookup of its own: it passes the validated request to `handle`, so a closed session can still replay ("Closed sessions and replay").
  - The `409` handler.
  - `TranscriptionService` is built with `TimedPort(raw port)` typed as `Transcriber`, so every recognition call is still logged as `sarvam_call name=transcribe`.
- Logging (event keys only, no ids, no content): `transcribed status=<status>`, `goal_withheld`, `answer_withheld`, `transcription_invalid`, `transcription_cancel result=<status>`, `confirmation_failed reason=<timeout|sarvam|rejected|error|cancelled>`, `session_closed reason=refused`.

- [ ] **Step 1: Write the failing tests.**
  - **Setup.** The tests use a spy port in the style of `RecordingFake`, counting `chat` and `transcribe` calls, with a manual clock. Concurrency tests block the spy's `chat` on an `asyncio.Event`.
  - **Numbering.** [1]–[18] refer to this review's mandatory backend tests.
  - `test_planning_boundary.py` (architecture):
    - `test_the_transcription_module_imports_nothing_that_plans` [2]. It parses `services/transcriptions.py` with `ast`. Allowed imports:
      - the standard library;
      - `nativeguide.domain.models`;
      - from `nativeguide.domain.guards`, only `goal_reveals_secret` and `may_reveal_secret`;
      - `nativeguide.services.sessions`.

      No `nativeguide.services.steps`, `nativeguide.domain.prompt`, `nativeguide.services.language` or Sarvam adapter import, and the source contains no `chat`.
    - `test_the_transcription_service_needs_only_a_transcriber` [2]:
      - `Transcriber` declares exactly one method, `transcribe`;
      - the constructor's first parameter is annotated `Transcriber`;
      - built with an object that has only `transcribe`, the service transcribes.
    - `test_the_step_service_has_no_audio_entry`: `handle`'s parameters are exactly `(self, req)`, and `steps.py` contains no `.transcribe(`, no `_hear` and no `audio_wav`.
    - `test_only_a_claim_sets_the_session_goal`: across `src/nativeguide`, every assignment to an attribute named `goal` is inside `StepService._claim` or `SessionStore.close`.
    - `test_only_the_step_route_reaches_the_step_service`: `api/app.py` calls `.handle(` exactly once, inside the `/v1/step` endpoint; the transcribe and cancel endpoints use only the transcription service.
    - `test_only_the_step_service_can_see_a_closed_session`: across `src/nativeguide`, `get_for_replay(` is called exactly once, inside `StepService.handle`; `api/app.py` calls neither `get(` nor `get_for_replay(` on the session store in the `/v1/step` endpoint.
    - `test_no_request_without_a_validated_confirmation_reaches_the_planner` [3]. It is parametrised over:
      - a step with no `confirmed_goal` on a session with no goal;
      - the same with `last_step` done;
      - a heard transcription followed by a step without a confirmation;
      - each invalid confirmation: unknown id, another session, expired, cancelled, replaced, unusable, mismatched text, claimed under another `step_id`.

      In every case, zero `chat` calls.
  - `test_transcriptions.py`:
    - `test_transcription_never_calls_the_planner` [1], parametrised over `heard`, `not_heard`, `withheld` and `failed`: zero `chat` calls.
    - `test_a_heard_transcript_creates_one_open_record`: `heard`; the normalised `transcript`; state `OPEN`; `expires_at == now + 90`; `purpose == "goal"`.
    - `test_an_empty_transcript_is_not_heard_and_cannot_be_confirmed`: `not_heard`, `transcript is None`, state `UNUSABLE`; confirming it raises `TranscriptionNotValid`.
    - `test_a_goal_giving_a_secret_is_withheld_never_stored_or_returned` [10], parametrised over the existing secret goals in English, Hindi and Kannada:
      - `withheld` and `transcript is None`;
      - the record is `UNUSABLE` with no text;
      - neither the serialised response nor the captured log records contain the secret;
      - zero `chat` calls.
    - `test_an_answer_naming_a_secret_is_withheld` [10]: on an answer turn, `"the code is 4815"` → `withheld`, with no text kept.
    - `test_a_goal_that_only_mentions_a_code_is_heard`: `"scan a QR code"` → `heard`.
    - `test_a_failed_transcription_reports_failed_and_keeps_nothing`: the port raises `SarvamError` → `failed`, `UNUSABLE`, one `transcribe` call.
    - `test_a_slow_transcription_reports_failed_within_the_budget`: with a 2 s budget and a 5 s port → `failed`.
    - `test_transcription_sends_no_hints`: `keyterms == []`.
    - `test_the_same_transcription_id_replays_without_transcribing_again`: for `heard` and for `not_heard`, an identical response and one `transcribe` call.
    - `test_a_new_transcription_replaces_the_live_record` [8]: for `OPEN` and for `HELD`, the record is already `REPLACED` when the spy's `transcribe` is called for the new id.
    - `test_cancel_closes_the_live_record` [7]: `OPEN` and `HELD` → `CANCELLED`; the result is `cancelled`; the transcript is erased.
    - `test_cancel_before_the_transcription_arrives_refuses_that_id`: cancel `t1`, then transcribe `t1` → `TranscriptionNotValid`, with zero `transcribe` calls.
    - `test_repeated_cancel_is_harmless`: `cancelled` twice; the state is unchanged.
    - `test_cancel_reports_what_it_could_not_undo`: `COMPLETED` or `FAILED` → `already_confirmed`; `REPLACED`, `EXPIRED` or `UNUSABLE` → `already_closed`; the state is unchanged in every case.
    - `test_terminal_records_keep_no_transcript`: after each terminal transition, `transcript is None`.
    - `test_records_are_bounded_and_the_live_one_is_kept`: after 65 transcriptions, 64 records remain, the live one among them, and the evicted id is in `retired_ids`.
    - `test_an_evicted_tombstone_still_refuses_its_id`:
      - cancel `t0` before it is transcribed (a tombstone), then make 64 more transcriptions;
      - `t0` is no longer in `transcriptions`, it is in `retired_ids`, and `transcriptions` holds 64 records;
      - transcribing `t0` → `TranscriptionNotValid`, with zero new `transcribe` calls;
      - a confirmation of `t0` → `TranscriptionNotValid`, with zero `chat` calls;
      - cancelling `t0` → `already_closed`, with no record created.
    - `test_a_session_accepts_at_most_256_transcription_ids`:
      - after 256 distinct ids (transcriptions and tombstones mixed), `len(transcriptions) == 64` and `len(retired_ids) == 192`;
      - a 257th id on transcribe → `TranscriptionNotValid`, with zero new `transcribe` calls and the live record unchanged;
      - a 257th id on cancel → `cancelled`, with nothing stored;
      - a later transcribe of that id → `TranscriptionNotValid`.
    - `test_a_closed_session_refuses_transcription_and_cancel`: `SessionNotFound` for both.
  - `test_confirmed_steps.py` (all through `handle`):
    - `test_a_valid_confirmation_plans_exactly_once` [11]:
      - exactly one planner run;
      - `next_step`;
      - the record is `COMPLETED`, with `consumed_by` set to that `step_id`;
      - `session.goal` equals the text.
    - `test_a_heard_transcript_is_never_planned_without_a_confirmation` [3]: an `OPEN` record, then a step without `confirmed_goal` → `need_user` with the `NEED_USER` phrase, zero `chat` calls, the record still `OPEN`.
    - `test_an_unknown_transcription_id_is_rejected` [4].
    - `test_a_transcription_id_from_another_session_is_rejected` [5]: transcribed in session A, confirmed in session B → `TranscriptionNotValid`; session A's record is still `OPEN`.
    - `test_an_expired_transcription_cannot_be_planned` [6]:
      - `OPEN` with the clock 91 s on → `EXPIRED`;
      - `HELD` with the clock 91 s after its last renewal → `EXPIRED`;
      - zero `chat` calls.
    - `test_a_cancelled_transcription_cannot_be_planned` [7].
    - `test_a_replaced_transcription_cannot_be_planned` [8].
    - `test_confirmed_text_must_match_the_stored_transcript` [9]: a different text is rejected; whitespace- and NFC-equivalent text is accepted.
    - `test_the_same_step_id_replays_the_original_result` [12]: an identical response, with `chat` calls unchanged.
    - `test_a_different_step_id_cannot_reuse_the_transcription` [13], parametrised over `COMPLETED` and `FAILED`: `TranscriptionNotValid`, with `chat` calls unchanged.
    - `test_concurrent_confirmations_plan_once` [14]. The planner is blocked on an event:
      - (a) two concurrent requests with the same `step_id` → one planning run and identical responses;
      - (b) two with different `step_id`s → one plans, the other gets `TranscriptionNotValid`;
      - (c) the second request doesn't start validating until the first has released the lock.
    - `test_a_retry_after_a_lost_response_does_not_plan_again` [15]: complete a confirmation, then send the same request again → identical response, no new `chat` call.
    - `test_a_planner_failure_after_confirmation_is_stored_and_replayed` [16], parametrised over: two rejected replies; `SarvamError`; the step budget running out; a `RuntimeError` from the port. In every case:
      - the record is `FAILED`;
      - the response is `need_user` with the fallback phrase;
      - `chat` calls equal the attempts made;
      - the same `step_id` replays an identical response;
      - a new `step_id` gets `TranscriptionNotValid`;
      - `session.goal` is kept;
      - no record is left `CONFIRMING`.
    - `test_a_retry_after_a_server_timeout_does_not_plan_again`: the response deadline fires mid-plan → `FAILED`; a retry with the same `step_id` replays; `chat` calls unchanged.
    - `test_a_cancelled_request_task_leaves_no_record_confirming`: the `handle` task is cancelled while the planner is blocked → the record is `FAILED`, the fallback is stored, and a retry replays it.
    - `test_cancel_racing_confirmation_is_deterministic` [17]:
      - (a) the cancel takes the lock first → `cancelled`; the confirmation gets `TranscriptionNotValid`; zero `chat` calls;
      - (b) the confirmation takes the lock first, with the planner blocked → the cancel waits; after release it returns `already_confirmed`; the record is `COMPLETED`.
    - `test_a_short_circuit_holds_the_confirmation_and_renews_its_expiry`: `user_input` and `cannot_see` → `HELD` with `expires_at == now + 90`; a second short-circuit 80 s later renews it again.
    - `test_refused_closes_the_session_and_the_confirmation`:
      - the record is `CANCELLED`;
      - the session is `closed`, its goal, history and transcriptions erased;
      - a new `step_id` gets `SessionNotFound`;
      - the same `step_id` replays `refused`.
    - `test_requests_queued_behind_a_refusal_get_session_not_found`:
      - the refusing request holds the lock, with the speech port blocked on an event;
      - meanwhile a step with another `step_id`, a transcription and a cancel are started for the same session, and all three pass lookup;
      - after release, all three raise `SessionNotFound`, with zero `chat` and zero `transcribe` calls;
      - a step repeating the refusing `step_id` replays `refused`.
    - `test_the_confirmed_text_is_checked_for_secrets_again`: a record whose transcript holds a secret (set directly) → `need_user` with the withheld phrase, the record `CANCELLED`, zero `chat` calls.
    - `test_a_confirmed_answer_is_added_only_when_a_question_was_open`: appended when `question_open` is true; ignored, with planning from the stored goal, when it is false.
    - `test_a_goal_turn_confirmed_after_a_goal_exists_is_rejected`.
    - `test_later_steps_plan_from_the_claimed_goal`: after `COMPLETED`, a `last_step` done request without `confirmed_goal` plans from `session.goal`.
    - `test_an_expired_session_invalidates_its_pending_transcription`: with the session clock past 30 min, both confirm and cancel get `SessionNotFound`.
  - `test_two_stage.py` (through the HTTP app):
    - `test_fake_mode_cannot_bypass_confirmation` [18]: a non-live injected port with a scripted transcript; `/v1/healthz` says `fake`.
      - After `/v1/transcribe`: zero `chat` calls.
      - A step without `confirmed_goal` → `need_user`, still zero `chat` calls.
      - The confirming step → one planning run.
    - `test_fake_mode_enforces_the_same_lifecycle`. It is parametrised over expired, cancelled, replaced, another session, mismatched text, and claimed under another `step_id`. Each gets `409` in fake mode, and a same-`step_id` retry replays.
    - `test_live_mode_follows_the_same_boundary`: the same flow with an injected port whose `live` attribute is true.
    - `test_a_step_with_an_audio_part_is_rejected_before_any_sarvam_call`: `422`, loc `["body", "audio"]`, zero calls.
    - `test_transcribe_requires_audio`: `422`.
    - `test_transcribe_refuses_a_screen_field`: `422`, zero calls.
    - `test_a_confirmation_missing_its_transcription_id_gets_422` [4]: the field missing, and the field empty.
    - `test_a_blank_or_oversized_step_id_gets_422`.
    - `test_a_session_with_goal_text_gets_422` (P3-N).
    - `test_unsupported_language_gets_422`.
    - The five moved tests, rewritten against `/v1/transcribe`:
      - the secret one asserts that the transcript is not echoed;
      - the oversized one gets `413` with zero `transcribe` calls;
      - the one that set the transcript now checks it in the `/v1/transcribe` response, and that `/v1/step` returns `transcript: null`.
    - `test_transcription_invalid_has_one_fixed_body`, parametrised over: unknown id, another session, expired, cancelled, claimed, mismatched text. For each: `409`, and the body is exactly `{"error": "transcription_invalid"}`, with no id or text echoed.
    - `test_cancel_reports_what_happened`:
      - `cancelled` twice;
      - `already_confirmed` after a planned confirmation;
      - `404` for an unknown session.
    - `test_a_refused_session_replays_the_same_step_and_refuses_everything_else`. It replaces the earlier `test_a_refused_session_answers_404_afterwards` and runs through the HTTP app:
      - create a session, transcribe, then confirm with a screen whose package is on the deny-list → `200`, `status == "refused"`;
      - post the identical `/v1/step` request again → `200`, a byte-identical body, and no new Sarvam call;
      - a `/v1/step` with a different `step_id` → `404 {"error": "session_not_found"}`;
      - `/v1/transcribe`, `/v1/transcribe/cancel` and `/v1/explain` on that session → `404` each, with no Sarvam call;
      - `create_app` takes no clock, so the end of replay at the idle expiry is pinned by `test_a_closed_session_is_found_only_for_replay` instead.
  - `test_sessions.py`: `test_a_closed_session_is_found_only_for_replay`:
    - after `close`, `get` returns `None` and `get_for_replay` returns the session, with `closed` true and `responses` kept;
    - neither lookup moves `last_seen`;
    - with the clock past the idle expiry, both return `None` and the session is gone.
  - `test_models.py`:
    - `test_the_v02_shapes_validate`;
    - `test_confirmed_goal_text_over_2000_characters_is_rejected`;
    - `test_the_v02_examples_parse`: the five new examples, and `step-request.json` and `step-response.json` unchanged;
    - `test_transcribe_request_and_session_create_refuse_unknown_fields`.
  - `test_steps.py`: the nine, rewritten as listed in P3-M:
    - **user_input and cannot_see:** a short-circuit leaves the record `HELD` with zero `chat` calls, and the same confirmation on the retry plans once (`COMPLETED`).
    - **refused:** the record is `CANCELLED`, the session is closed, and `last_step` is not applied.
    - The other assertions are unchanged.
  - **[18] and the rest.** The nine rewritten tests must pass; there are still exactly nine.
- [ ] **Step 2:** Run `cd backend; uv run pytest tests -q -k "transcri or confirmed or two_stage or planning_boundary or short_circuit or v02 or replay or refusal"`. Expected: FAIL (missing modules and routes; the old `handle` signature; no `get_for_replay`).
- [ ] **Step 3: Implement.**
  - Implement the models, `transcriptions.py` (with `insert`, eviction to `retired_ids`, and the id budget), the session fields, `close` and `get_for_replay`, the new `handle(request)` with `_claim` and the `finally` guard, the routes, and the contract v0.2 text.
  - Remove `_hear` and the `audio_wav` parameters from `StepService`, and `goal_text` from `SessionCreate` and `SessionStore.create`.
  - Don't change prompts, guards, the planner schema, `explain`, or any route not named here.
- [ ] **Step 4: Verify.**
  - Run `pwsh -NoProfile -File scripts/check-backend.ps1`. Expected: `check-backend: OK`, with coverage at least 85%.
  - Then run `uv run pytest --collect-only -q -k short_circuit tests/services/test_steps.py`. Expected: exactly 9 tests.
  - Then run `git grep -n -e audio_wav -e _hear -- backend/src/nativeguide/services/steps.py` and `git grep -n goal_text -- backend/src/nativeguide/api`. Expected: no output from either. The Sarvam adapters and `Transcriber` keep their `audio_wav` parameter, and `state.py` keeps its internal `goal_text` event.
- [ ] **Step 5: Commit**: `feat: contract v0.2 two-stage voice turn with atomic confirmation`.

### Task 3.1: Build setup, network security and settings

**Files:**
- Modify: `android/gradle/libs.versions.toml` (add `okhttp = "4.12.0"`, libraries `okhttp` and `okhttp-mockwebserver`).
- Modify: `android/core/build.gradle.kts`: `implementation(libs.kotlinx.serialization.json)` → `api(...)`.
- Modify: `android/app/build.gradle.kts`:
  - add the okhttp dependencies;
  - set `buildFeatures.buildConfig = true`;
  - add `tasks.withType<Test> { systemProperty("repo.dir", rootDir.resolve("..").absolutePath) }`.
- Create: `android/app/src/main/res/xml/network_security_config.xml` (`<base-config cleartextTrafficPermitted="false"/>`).
- Create: `android/app/src/debug/res/xml/network_security_config.xml` (`<base-config cleartextTrafficPermitted="true"/>`).
- Modify: `android/app/src/main/AndroidManifest.xml`:
  - add `android:networkSecurityConfig="@xml/network_security_config"`;
  - add the `INTERNET` and `RECORD_AUDIO` permissions.
- Create: `android/app/src/main/kotlin/app/nativeguide/settings/BackendConfig.kt`, `SettingsStore.kt`.
- Modify: `android/app/src/main/kotlin/app/nativeguide/MainActivity.kt` (setup screen).
- Test: `android/app/src/test/kotlin/app/nativeguide/settings/BackendUrlTest.kt`, `DemoTokenTest.kt`, `NetworkSecurityConfigTest.kt`.

**Interfaces:**
- Produces:
  - `data class BackendConfig(val baseUrl: String, val demoToken: String, val language: Language)`;
  - `object BackendUrl { fun validate(raw: String, allowCleartext: Boolean): String? }`: the normalised URL, or null;
  - `object DemoToken { const val MIN_LENGTH = 16; fun isValid(raw: String): Boolean }`;
  - `class SettingsStore(context: Context) { fun load(): BackendConfig?; fun save(config: BackendConfig) }`, with prefs file `"nativeguide_settings"`, `MODE_PRIVATE`.

- [ ] **Step 1: Write the failing tests.**
  - `BackendUrlTest`:
    - `acceptsHttpsAndStripsTrailingSlash`: `validate(" https://abc.trycloudflare.com/ ", false) == "https://abc.trycloudflare.com"`.
    - `rejectsHttpWithoutCleartext`: `validate("http://10.0.2.2:8000", false) == null`.
    - `acceptsLanAndEmulatorHttpWithCleartext`: `"http://10.0.2.2:8000"` and `"http://192.168.1.5:8000"` return themselves.
    - `rejectsQueryFragmentUserInfoBlankAndOtherSchemes`: each of `"https://h/?a=1"`, `"https://h/#x"`, `"https://u:p@h"`, `""`, `"ftp://h"` and `"https://"` → null.
  - `DemoTokenTest`:
    - `requiresSixteenCharacters`: 15 characters → false, 16 → true.
    - `rejectsWhitespaceAndControlCharacters`: `"abcdefgh ijklmnop"` and a token containing `\n` → false.
  - `NetworkSecurityConfigTest` (reads files under `System.getProperty("repo.dir")`):
    - `releaseRefusesCleartext`: the main file contains `cleartextTrafficPermitted="false"` and does not contain `"true"`.
    - `debugAllowsCleartext`: the debug file contains `cleartextTrafficPermitted="true"`.
    - `manifestUsesTheConfig`: the main manifest contains `android:networkSecurityConfig="@xml/network_security_config"`.
- [ ] **Step 2:** Run `android\gradlew.bat -p android :app:testDebugUnitTest --console=plain`. Expected: FAIL (unresolved `BackendUrl`, `DemoToken`, missing files).
- [ ] **Step 3: Implement.**
  - `validate`: parse with `java.net.URI`. The scheme must be `https`, or `http` when `allowCleartext`. The URL needs a host and must have no user info, query or fragment. Trim, then drop a trailing `/`.
  - `isValid`: length at least 16, and every character is visible ASCII (`'!'..'~'`).
  - `SettingsStore` wraps `SharedPreferences` with keys `base_url`, `demo_token`, `language` (the contract code). `load()` returns null until all three are valid.
  - **Setup screen** (Compose, theme colours, 18 sp body, 56 dp buttons):
    - URL field, validated with `BuildConfig.DEBUG` as `allowCleartext`;
    - token field with `PasswordVisualTransformation`. It is never pre-filled; an empty field on save keeps the stored token, and a "Token saved" line shows when one exists;
    - language list of all 11 `Language` values, with untested ones marked "(untested)";
    - "Allow microphone" (requests `RECORD_AUDIO`);
    - "Open accessibility settings" (`Settings.ACTION_ACCESSIBILITY_SETTINGS`);
    - "Save", enabled only when the URL is valid and a valid token is entered or already stored.
- [ ] **Step 4:** Run `pwsh -NoProfile -File scripts/check-android.ps1`. Expected: `check-android: OK`.
- [ ] **Step 5: Commit**: `feat(app): settings, network security config and OkHttp`.

### Task 3.2: Contract v0.2 models and the backend client

**Files:**
- Modify: `android/core/src/main/kotlin/app/nativeguide/core/contract/Models.kt` (the v0.2 shapes of Task 3.0).
- Test, modify: `android/core/src/test/kotlin/app/nativeguide/core/contract/ModelsTest.kt`. The existing round trip of `CreateSessionRequest(Language.EN, "bigger text")` becomes `CreateSessionRequest(Language.EN)` (P3-N).
- Create: `android/app/src/main/kotlin/app/nativeguide/net/GuideApi.kt`, `OkHttpGuideApi.kt`. No `android.*` imports, so they are testable on the JVM.
- Test: `android/app/src/test/kotlin/app/nativeguide/net/OkHttpGuideApiTest.kt` (MockWebServer).

**Interfaces:**
- Consumes:
  - `RetryPolicy.classify(Int?)`, `RetryPolicy.delayBeforeAttemptMs(attempt)`, `RetryPolicy.MAX_ATTEMPTS`;
  - `ContractJson`, `StepRequest`, `StepResponse`, `CreateSessionRequest`, `CreateSessionResponse`, `Language`.
- Produces, in `:core` `Models.kt`:
  - `CreateSessionRequest(val language: Language)`: `goalText` removed (P3-N)
  - `@Serializable data class ConfirmedGoal(@SerialName("transcription_id") val transcriptionId: String, val text: String)`
  - `StepRequest` gains `@SerialName("confirmed_goal") val confirmedGoal: ConfirmedGoal? = null`
  - `@Serializable enum class TranscribeStatus { @SerialName("heard") HEARD, @SerialName("not_heard") NOT_HEARD, @SerialName("withheld") WITHHELD, @SerialName("failed") FAILED }`
  - `@Serializable data class TranscribeRequest(@SerialName("session_id") val sessionId: String, @SerialName("transcription_id") val transcriptionId: String, val language: Language)`, with no screen
  - `@Serializable data class TranscribeResponse(val status: TranscribeStatus, @SerialName("transcription_id") val transcriptionId: String, val transcript: String? = null)`
  - `@Serializable data class CancelTranscriptionRequest(@SerialName("session_id") val sessionId: String, @SerialName("transcription_id") val transcriptionId: String)`
  - `@Serializable enum class CancelStatus { @SerialName("cancelled") CANCELLED, @SerialName("already_confirmed") ALREADY_CONFIRMED, @SerialName("already_closed") ALREADY_CLOSED }` and `@Serializable data class CancelTranscriptionResponse(val status: CancelStatus)`
- Produces, in `:app`:
  - `sealed interface ApiResult<out T> { data class Ok<T>(val value: T) : ApiResult<T>; data object SessionGone : ApiResult<Nothing>; data class Failed(val httpStatus: Int?) : ApiResult<Nothing> }`. A `409` arrives as `Failed(409)`, because `RetryPolicy` already classifies it as fatal.
  - `interface GuideApi`, with four blocking methods (callers run them off the main thread):
    - `fun createSession(language: Language): ApiResult<String>`
    - `fun transcribe(request: TranscribeRequest, wav: ByteArray): ApiResult<TranscribeResponse>`
    - `fun cancelTranscription(request: CancelTranscriptionRequest): ApiResult<CancelStatus>`: one attempt, no retry. The controller ignores the result.
    - `fun step(request: StepRequest): ApiResult<StepResponse>`: there is no audio parameter.
  - `class OkHttpGuideApi(baseUrl: String, demoToken: String, client: OkHttpClient = defaultClient(), sleep: (Long) -> Unit = Thread::sleep) : GuideApi`, with `companion object { fun defaultClient(): OkHttpClient }`, call timeout 35 s.

- [ ] **Step 1: Write the failing tests.**
  - `ModelsTest`:
    - `transcribeExamplesRoundTrip`: `transcribe-request.json` and `transcribe-response.json` decode, and encode back to equal JSON trees.
    - `cancelExamplesRoundTrip`: `transcribe-cancel-request.json` and `transcribe-cancel-response.json`, the same way.
    - `confirmedStepRequestExampleDecodes`: `step-request-confirmed.json` gives a non-null `confirmedGoal`, whose id equals the one in `transcribe-response.json`.
    - `stepRequestWithoutConfirmedGoalOmitsTheField`: no `confirmed_goal` key when it is null.
    - `transcribeAndSessionRequestsCarryOnlyTheirFields`: the encoded `TranscribeRequest` has exactly the keys `session_id`, `transcription_id` and `language`; the encoded `CreateSessionRequest` has exactly `language`.
  - `OkHttpGuideApiTest`:
    - `stepSendsTokenHeaderAndOnlyTheRequestPart`:
      - the recorded request is `POST /v1/step` with header `X-Demo-Token` equal to the token;
      - the body is multipart with one part, `request` (`application/json`), which decodes to the sent `StepRequest`, `confirmed_goal` included;
      - the body contains no `name="audio"`.
    - `transcribeSendsTheRequestAndTheWav`:
      - `POST /v1/transcribe` with two parts;
      - `request` decodes to the sent `TranscribeRequest` and contains no `screen` key;
      - `audio` is `audio/wav`, with bytes equal to the WAV.
    - `transcribeRetriesWithTheSameTranscriptionIdAndBytes`: 503, then 200 → `Ok`; both requests carry the same `transcription_id` and identical audio bytes.
    - `retriesOn503WithTheSameStepIdThenSucceeds`: responses 503, 503, then 200 with the contract example JSON. Result `Ok`, 3 requests, all with the same `step_id`, and `sleep` called with `[1000, 2000]`.
    - `givesUpAfterThreeAttempts`: 503 ×3 → `Failed(503)`, exactly 3 requests.
    - `droppedConnectionIsRetriedWithTheSameStepId` (Review Focus 4): first response `SocketPolicy.DISCONNECT_AFTER_REQUEST`, then 200 → `Ok`, and both requests carry the same `step_id`.
    - `conflictIsFailed409WithoutRetry`: 409 on `step` and on `transcribe` → `Failed(409)`, one request each.
    - `cancelIsOneAttemptWithoutRetry`:
      - 503 → `Failed(503)`, exactly 1 request, and its body decodes to the sent `CancelTranscriptionRequest`;
      - a 200 with `{"status":"already_confirmed"}` → `Ok(ALREADY_CONFIRMED)`.
    - `notFoundIsSessionGoneWithoutRetry`: 404 → `SessionGone`, 1 request.
    - `unauthorizedFailsWithoutRetry`: 401 → `Failed(401)`, 1 request.
    - `malformedSuccessBodyFails`: 200 with `{"x":1}` → `Failed(200)`.
    - `createSessionPostsOnlyTheLanguage`:
      - the body is exactly `{"language":"kn-IN"}`;
      - the result is `Ok("abc")` for the response `{"session_id":"abc"}`;
      - the path is `/v1/sessions`.
    - `resultsNeverContainTheToken`: for every result above, `toString()` does not contain the token.
- [ ] **Step 2:** Run `android\gradlew.bat -p android :core:test :app:testDebugUnitTest --tests "app.nativeguide.net.*" --console=plain`. Expected: FAIL (unresolved `TranscribeRequest`, `OkHttpGuideApi`; `CreateSessionRequest` still has `goalText`).
- [ ] **Step 3: Implement.**
  - **Loop** (for `createSession`, `transcribe` and `step`): for each attempt from 1 to `MAX_ATTEMPTS`, sleep `delayBeforeAttemptMs(attempt)` when it is greater than 0, then execute. `cancelTranscription` makes one attempt.
  - **Status handling:** an `IOException` counts as status `null`. `classify` the status:
    - `SUCCESS` → decode;
    - `NEW_SESSION` → `SessionGone`;
    - `FATAL` → `Failed(status)`;
    - `RETRY` → next attempt.
  - **Hygiene:** close every response body, and never put the token, a transcript or a body into an exception message.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): contract v0.2 models and backend client with same-id retries`.

### Task 3.3: Screen reading on the device

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/screen/`: `PasswordInputTypes.kt`, `DenyList.kt`, `OtpFilter.kt`, `A11yUiNode.kt`, `ScreenReader.kt`.
- Create: `android/app/src/main/assets/denylist.txt`, a byte-for-byte copy of `backend/src/nativeguide/domain/denylist.txt`.
- Test in `android/app/src/test/kotlin/app/nativeguide/screen/`: `PasswordInputTypesTest.kt`, `DenyListTest.kt`, `DenyListSyncTest.kt`, `OtpFilterTest.kt`.

**Interfaces:**
- Consumes: `UiNode`, `RawRect`, `SnapshotBuilder.build(root, packageName, title, secureWindow)`, `ScreenRead`, `ScreenSnapshot`, `UiElement`.
- Produces:
  - `object PasswordInputTypes { fun isPassword(inputType: Int): Boolean }`
  - `class DenyList(private val packages: Set<String>) { fun contains(packageName: String?): Boolean; companion object { fun parse(text: String): DenyList } }`
  - `object OtpFilter { fun apply(snapshot: ScreenSnapshot): ScreenSnapshot }`
  - `class A11yUiNode(private val info: AccessibilityNodeInfo) : UiNode`
  - `class ScreenReader(private val service: AccessibilityService, private val denyList: DenyList) { fun read(): ScreenRead }`. Main thread only.

- [ ] **Step 1: Write the failing tests.**
  - `PasswordInputTypesTest`:
    - `textPasswordVariantsArePasswords`: `0x81`, `0x91` and `0xE1` → true.
    - `numberPasswordIsPassword`: `0x12` → true.
    - `ordinaryTypesAreNot`: `0x1` (text), `0x21` (email), `0x2` (number), `0x3` (phone) and `0` → false.
  - `DenyListTest`:
    - `parseSkipsCommentsBlankLinesAndInlineComments`: `parse("# c\n\nnet.one97.paytm   # Paytm\n a.b \n")` contains `"net.one97.paytm"` and `"a.b"`, and not `"# c"`.
    - `nullAndUnknownAreNotListed`.
  - `DenyListSyncTest.assetMatchesBackend`: the bytes of `android/app/src/main/assets/denylist.txt` equal those of `backend/src/nativeguide/domain/denylist.txt`, both under `repo.dir`.
  - `OtpFilterTest`, using text elements (role `"text"`, not clickable) unless stated:
    - `dropsStandaloneFourToEightDigitText`: `"482913"` and `"48 29 13"` are removed; `"Wi-Fi"` is kept.
    - `dropsNonLatinDigits`: `"४८२९"` is removed.
    - `keepsShortLongMixedAndClickableNumbers`: `"100"`, `"123456789"`, `"12:30"`, `"₹500"`, `"Android 14"`, and a clickable `"1234"` button are all kept.
    - `dropsARunOfFourSingleDigitTexts`: `"4"`, `"8"`, `"2"`, `"9"` in a row are all removed; a run of three is kept.
    - `keepsSnapshotFieldsOtherThanElements`: package, title and the password fields are unchanged.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.screen.*"`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - **`isPassword`.** Class = `inputType and 0x0F`, variation = `inputType and 0xFF0`. True for class 1 with variation `0x80`, `0x90` or `0xE0`, and for class 2 with variation `0x10`.
  - **`A11yUiNode`.**
    - Flags map one to one.
    - `isPassword = info.isPassword || PasswordInputTypes.isPassword(info.inputType)`.
    - `contentDescriptionIsTypedText = info.isEditable` (P3-C).
    - `hintText = info.hintText?.toString()`.
    - `isCollectionItem = info.collectionItemInfo != null`.
    - `rect` comes from `getBoundsInScreen`.
    - `children()` wraps `getChild(i)` for each index, skipping nulls.
    - The `text` getter is the only place `info.text` is touched, and only `SnapshotBuilder` calls it.
  - **`ScreenReader.read()`.**
    - Take `root = service.rootInActiveWindow` and `pkg = root?.packageName?.toString() ?: ""`.
    - If `denyList.contains(pkg)`, return `SnapshotBuilder.build(null, pkg, null, secureWindow = true)` (P3-B).
    - Otherwise the title is the active window's `title` from `service.windows`, and the result is the read with `OtpFilter` applied to its snapshot.
  - Load the deny-list once from assets.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): device screen reading with deny-list and OTP filter`.

### Task 3.4: Bubble, caption, confirmation card and spotlight overlays

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/overlay/`: `SpotlightGeometry.kt`, `EdgeSnap.kt`, `BubbleState.kt`, `ConfirmationText.kt` (pure Kotlin), `SpotlightView.kt`, `BubbleView.kt`, `CaptionView.kt`, `ConfirmationCard.kt`, `OverlayManager.kt`.
- Create: `android/app/src/main/res/values/strings.xml` entries `bubble_listening`, `bubble_thinking`, `bubble_speaking`, `bubble_waiting`, `mic_unavailable`, `connection_problem` and `voice_unsupported` ("Voice guidance needs Android 10 or newer."). The confirmation labels are not Android resources: they follow the session language, not the device locale (`ConfirmationText`).
- Test in `android/app/src/test/kotlin/app/nativeguide/overlay/`: `SpotlightGeometryTest.kt`, `EdgeSnapTest.kt`, `BubbleStateTest.kt`, `ConfirmationTextTest.kt`.

**Interfaces:**
- Consumes: `Bounds`, `Phase`, `Language`.
- Produces:
  - `data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int)`
  - `object SpotlightGeometry`, with:
    - `fun cutout(target: Bounds, originX: Int, originY: Int, marginPx: Int, width: Int, height: Int): IntRect?`
    - `fun pulseEnabled(animatorDurationScale: Float): Boolean`
  - `object EdgeSnap { fun snapX(centerX: Int, screenWidth: Int, bubbleWidth: Int): Int }`
  - `enum class BubbleState { IDLE, LISTENING, THINKING, SPEAKING, WAITING }` and `fun bubbleStateFor(phase: Phase): BubbleState`
  - `data class ConfirmationLabels(val heard: String, val confirm: String, val reject: String, val tryAgain: String, val sayOnlyTheTask: String, val connectionProblem: String)` and `object ConfirmationText { fun forLanguage(language: Language): ConfirmationLabels }`. Kannada, Hindi and English have their own labels; the eight untested languages use English.
  - `interface OverlayPort { fun showBubble(state: BubbleState); fun showInstruction(text: String, prominent: Boolean); fun clearInstruction(); fun highlight(bounds: Bounds); fun clearHighlight(); fun showConnectionProblem(); fun showMicrophoneProblem(); fun showVoiceUnsupported(); fun showGoalConfirmation(transcript: String, labels: ConfirmationLabels, onConfirm: () -> Unit, onReject: () -> Unit); fun clearGoalConfirmation(); fun showVoiceMessage(text: String); fun removeAll() }`. `OverlayManager(service, onTap: () -> Unit, onLongPress: () -> Unit) : OverlayPort` implements it.
- **Exact label copy.** These are drafts that need a native speaker's check (U9).

  | Field | English | Hindi | Kannada |
  | --- | --- | --- | --- |
  | `heard` | I heard: | मैंने सुना: | ನಾನು ಕೇಳಿದ್ದು: |
  | `confirm` | Yes, that's right | हाँ, सही है | ಹೌದು, ಸರಿ |
  | `reject` | No, try again | नहीं, फिर से बोलें | ಇಲ್ಲ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ |
  | `tryAgain` | Tap the bubble and say it again. | बबल पर टैप करें और फिर से बोलें। | ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಹೇಳಿ. |
  | `sayOnlyTheTask` | Please say only what you want to do. Never say a code or password. | सिर्फ़ बताइए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न बोलें। | ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಹೇಳಬೇಡಿ. |
  | `connectionProblem` | Connection problem. Tap the bubble to try again. | कनेक्शन में समस्या है। फिर से कोशिश करने के लिए बबल पर टैप करें। | ಸಂಪರ್ಕ ಸಮಸ್ಯೆ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ. |

- [ ] **Step 1: Write the failing tests.**
  - `SpotlightGeometryTest`:
    - `subtractsOriginAndAddsMargin` (Review Focus 1): `cutout(Bounds(100, 500, 300, 600), originX = 0, originY = 63, marginPx = 21, width = 1080, height = 2337) == IntRect(79, 416, 321, 558)`.
    - `landscapeCutoutOffset`: an origin of `(88, 0)` shifts left and right by −88.
    - `clampsToTheOverlay`: `Bounds(0, 0, 50, 50)` with margin 21 → left and top 0.
    - `offOverlayIsNull`: a target entirely outside the overlay → null.
    - `pulseOffWhenAnimationsRemoved`: `pulseEnabled(0f) == false`, `pulseEnabled(1f) == true`.
  - `EdgeSnapTest`:
    - `leftHalfSnapsLeft`: `snapX(300, 1080, 168) == 0`.
    - `rightHalfSnapsRight`: `snapX(700, 1080, 168) == 912`.
  - `BubbleStateTest.phaseMapping`: IDLE, DONE and NEED_USER → `IDLE`; the other phases map to the same-named state.
  - `ConfirmationTextTest` (required Android test [A10]):
    - `kannadaHindiAndEnglishHaveTheirOwnLabels`: each field equals the table above for `KN`, `HI` and `EN`;
    - `everyLabelIsNonBlankAndDistinctAcrossTheThreeLanguages`: per field, the three values differ;
    - `untestedLanguagesUseEnglish`: all eight return the English labels.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.overlay.*"`. Expected: FAIL.
- [ ] **Step 3: Implement** the pure objects, then the views. All windows are `TYPE_ACCESSIBILITY_OVERLAY`.
  - **Spotlight.**
    - Window: full-screen, with `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`.
    - Drawing: dim `#0F172A` at alpha 140 (55%); the cutout is cleared with `PorterDuff.Mode.CLEAR` on a software layer; then a 4 dp `#F59E0B` ring.
    - Pulse: ring alpha 255 → 100 → 255 over 1200 ms, only when `pulseEnabled(Settings.Global ANIMATOR_DURATION_SCALE)` is true.
    - Origin: from `getLocationOnScreen` after layout. Margin: 8 dp.
  - **Bubble.**
    - 56 dp minimum, teal `#0F766E` circle with a white icon and a white label; the label is hidden when the state is IDLE.
    - It can be dragged, and snaps with `EdgeSnap` on release.
    - Tap → `onTap`. Long-press (`ViewConfiguration.getLongPressTimeout()`) → `onLongPress`.
  - **Caption.**
    - A card near the bubble, white `#FFFFFF` with `#0F172A` text at 18 sp.
    - `prominent` → 22 sp bold, staying until the next instruction. Otherwise it hides after the instruction's step ends.
    - `showVoiceMessage(text)` uses the caption, prominent, until the next session starts.
  - **Confirmation card (P3-L).**
    - A touchable card, white with `#0F172A` text at 18 sp. It shows `labels.heard`, then the transcript (at most 3 lines, ellipsised).
    - Two buttons at least 56 dp tall: `labels.confirm` (filled teal `#0F766E`) and `labels.reject` (outlined).
    - After the first tap on either button, both buttons are disabled.
    - Only the user's tap on a button calls `onConfirm` or `onReject`. A bubble tap never does.
    - The transcript is shown, never logged.
  - **`removeAll()`** removes every window and is safe to call twice.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): bubble, caption, confirmation card and spotlight overlays`.

### Task 3.5: Recording and playback (P3-K: no foreground service)

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/audio/`:
  - pure Kotlin, no `android.*` imports: `PcmBuffer.kt`, `CaptureLoop.kt`, `CaptureSession.kt`, `PcmRecorder.kt`, `ClipTracker.kt`, `PlaybackWatchdog.kt`;
  - Android: `AudioRecordDevice.kt`, `AndroidRecorder.kt`, `AndroidPlayer.kt`, `ListenSheet.kt` (the `ListenSheetPort` implementation and its bridge), `ListenActivity.kt`.
- Modify: `AndroidManifest.xml`. Declare `ListenActivity` with:
  - `android:exported="false"`, `android:excludeFromRecents="true"`, `android:taskAffinity=""`, `android:noHistory="true"`;
  - the theme `Theme.NativeGuide.Sheet`: an opaque white bottom sheet over a 55% slate scrim, with no gradients or blur.
- Do **not** add `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` or any recording service.
- Test in `android/app/src/test/kotlin/app/nativeguide/audio/`: `PcmBufferTest.kt`, `CaptureLoopTest.kt`, `CaptureSessionTest.kt`, `PcmRecorderTest.kt`, `ClipTrackerTest.kt`, `PlaybackWatchdogTest.kt`, `ManifestPermissionsTest.kt`.

**Interfaces:**
- Consumes: `WavEncoder.wrap`, `WavEncoder.MAX_PCM_BYTES`, `WavEncoder.SAMPLE_RATE`.
- Produces:
  - `class PcmBuffer(private val maxBytes: Int = WavEncoder.MAX_PCM_BYTES) { fun append(chunk: ByteArray, length: Int): Boolean; val isFull: Boolean; fun toByteArray(): ByteArray; fun clear() }`. `append` returns false once full.
  - `interface PcmSource { fun read(into: ByteArray): Int; fun silenced(): Boolean? }`
    - `read` never blocks: it returns the number of bytes read (0 when no data is ready yet), or a negative `AudioRecord` error code. `AudioRecordDevice` implements it as `audioRecord.read(into, 0, into.size, AudioRecord.READ_NON_BLOCKING)` (D16).
    - `silenced()` is `getActiveRecordingConfiguration()?.isClientSilenced`, so it is `null` when there is no active configuration.
  - `interface CaptureDevice : PcmSource { fun registerConfigCallback(onChanged: () -> Unit); fun unregisterConfigCallback(); fun startRecording(): Boolean; fun stop(); fun release() }`
    - `startRecording` returns false when the recorder isn't initialised, throws, or isn't recording afterwards.
    - `stop` catches `IllegalStateException`.
  - `enum class LoopEvent { CONTINUE, NO_DATA, CAP_REACHED, SILENCED, SOURCE_ERROR, ENDED }`
  - `class CaptureLoop(private val source: PcmSource, private val buffer: PcmBuffer, private val chunkBytes: Int = 4_096, private val pollEveryBytes: Int = 16_000) { fun checkAtStart(): LoopEvent; fun step(): LoopEvent; fun configChanged(): LoopEvent; val nonZeroSeen: Boolean }`
    - `step` reads one chunk from `source`, appends it and polls when due. A read of 0 bytes returns `NO_DATA`. `pollEveryBytes` is 0.5 s of 16 kHz PCM16.
    - `configChanged` consults `source.silenced()` at once.
    - `SILENCED` is returned **only** when `source.silenced() == true`. Audio content (quiet, all-zero, delayed speech) never produces `SILENCED`, and neither does `null`.
    - `nonZeroSeen` is diagnostic only.
  - `class CaptureSession(private val device: CaptureDevice, private val loop: CaptureLoop) { fun start(): StartResult; fun onConfigChanged(); fun requestStop(); fun runReader(onEvent: (LoopEvent) -> Unit, sleep: (Long) -> Unit); internal fun pump(): LoopEvent?; internal fun cleanUpOnce(); fun pcm(): ByteArray; val ended: Boolean; val callbackSeen: Boolean; companion object { const val IDLE_SLEEP_MS = 10L } }`
    - **`start`** (main thread, before any reader exists): registers the callback, then calls `startRecording`, then `loop.checkAtStart()`. A failure or `SILENCED` → `cleanUpOnce()` on the main thread, then `BLOCKED`.
    - **`onConfigChanged`** (the framework's callback thread): returns at once if `stopRequested` or `cleanedUp` is set. Otherwise it sets `callbackSeen`, then `configurationChanged`. It never calls `silenced()`, reads audio or touches the buffer.
    - **`requestStop`** (main thread only): `stopRequested.set(true)`. It returns at once.
    - **`pump()`** is one turn of the reader loop, in this order:
      1. `stopRequested.get()` is true → return `null` ("stopped"): no event, and the buffer is kept;
      2. otherwise, if `configurationChanged.getAndSet(false)` returned true → return `loop.configChanged()`, which re-reads `silenced()` at once;
      3. otherwise → return `loop.step()`.

      Stop is checked before the configuration flag, so after the reader sees Stop it never acts on a callback. `pump` is `internal` so that tests can drive single turns.
    - **`runReader`** is the reader thread's whole body. It repeats `pump()` until a turn returns `null` or a terminal event:
      - `null` (stopped) → leave the loop with no event, keeping the buffer;
      - `NO_DATA` → `sleep(IDLE_SLEEP_MS)`, then the next turn;
      - `CONTINUE` → the next turn;
      - `CAP_REACHED` → `onEvent`, then leave the loop, keeping the buffer;
      - `SILENCED` and `SOURCE_ERROR` → clear the buffer, `onEvent`, then leave the loop;
      - in `finally` → `cleanUpOnce()`.
    - **`cleanUpOnce()`**: if `cleanedUp.compareAndSet(false, true)` succeeds, it runs `device.stop()`, then `unregisterConfigCallback()`, then `release()`. Otherwise it does nothing.
    - **`ended`** is `stopRequested.get() || cleanedUp.get()`.
    - **`pcm`** returns the buffer. Only the reader thread calls it, after `runReader` has returned. The main thread never touches the buffer; it receives the finished WAV through a post.
  - **Thread-safety contract of `CaptureSession`** (Planned).
    - **Which threads touch a session.** Three threads can:
      - the main thread;
      - the reader thread;
      - the thread the audio framework delivers the configuration callback from. Its executor runs the callback in place, so this is a framework thread, never assumed to be the main thread or the reader.
    - **How they share state.** Every field the threads share is a `java.util.concurrent.atomic.AtomicBoolean`. Its `get`, `set`, `getAndSet` and `compareAndSet` have volatile semantics, so a write on one thread happens-before any later read of that field on another thread.

    | Field | Written by | Read by | Rule |
    | --- | --- | --- | --- |
    | `stopRequested` | the main thread only, in `requestStop()` (from `stop`, `discard` and service shutdown): `set(true)` | the reader, at the start of every turn; the callback thread, in `onConfigChanged` | Goes from false to true once and is never cleared |
    | `configurationChanged` | the callback thread only, in `onConfigChanged`: `set(true)` | the reader only, with `getAndSet(false)` | Only the reader clears it |
    | `callbackSeen` | the callback thread: `set(true)` | the reader, once, for the diagnostic line | Diagnostic only; never drives behaviour |
    | `cleanedUp` | the recorder's current owner, in `cleanUpOnce()`: `compareAndSet(false, true)` (the main thread before a reader exists, the reader afterwards) | the callback thread, in `onConfigChanged`; `ended` | Only the winner of the `compareAndSet` runs stop, unregister and release |

    - **Not shared.** The `PcmBuffer`, the `CaptureLoop` and the `AudioRecord` are not shared: from `Thread.start` on, only the reader touches them (D16).
    - **How the callback reaches the reader.** Through `configurationChanged` only. The reader reads and clears it with one `getAndSet(false)`.
      - A callback that arrives after that call sets the flag again, so the next turn re-checks. No callback is lost.
      - Several callbacks between two turns collapse into one re-check, which is all a re-check needs.
    - **How Stop reaches the reader.** `stopRequested.set(true)` on the main thread is a volatile write, and the reader's `get()` at the start of its next turn sees it.
      - Reads never block and an idle turn sleeps 10 ms, so the reader leaves within one turn: one non-blocking read plus at most 10 ms, plus scheduling.
      - A read stuck in native code (U8) delays this. The 500 ms timer and `BUSY` cover that case.
    - **Stop racing a callback.**
      - **Stop is already visible to the callback:** `onConfigChanged` returns at once.
      - **The callback read `stopRequested` as false just before Stop was set:** it may still set `configurationChanged`. The reader's next turn checks Stop first, so the flag is never acted on.
      - **The reader finds silencing in the same turn that Stop is set:** that turn finishes. The reader clears the buffer, posts `onBlocked` with its recording number, and leaves the loop.
        - `PcmRecorder` has already stopped forwarding that recording's events, so `onBlocked` is dropped.
        - The exit message carries no audio, so the stop's callback gets `null` ("Microphone unavailable").
        - Silenced audio is never delivered.
    - **Exactly-once clean-up.**
      - Ownership already means only one thread calls `cleanUpOnce()` at a time: the main thread before `Thread.start`, the reader after it.
      - The `compareAndSet` guard is defence in depth. A second call, from `finally` after an earlier path or from a test calling on two threads at once, does nothing.
    - **Exactly-once delivery.**
      - The reader posts exactly one exit message, from the outermost `finally` of its body.
      - Who receives the WAV is decided by `PcmRecorder` on the main thread, using state that only the main thread touches (below). No two threads ever decide delivery.
  - `enum class StartResult { RECORDING, BLOCKED, NO_PERMISSION, BUSY }`. `BUSY`: the previous recording's reader hasn't finished yet.
  - `interface ReaderThread { fun start(body: () -> Unit) }`. The Android implementation is a daemon `Thread`. Nothing ever joins it.
  - `interface MainPoster { fun post(task: () -> Unit); fun postDelayed(delayMs: Long, task: () -> Unit): () -> Unit }`. The returned function cancels the delayed task.
  - `class PcmRecorder(private val supported: () -> Boolean, private val permission: () -> Boolean, private val openDevice: () -> CaptureDevice?, private val newReader: () -> ReaderThread, private val main: MainPoster, private val chunkBytes: Int = 4_096) : RecorderPort`, with `companion object { const val STOP_TIMEOUT_MS = 500L }`. All of the recorder's lifecycle lives here, in pure Kotlin.
    - **Its own state** is plain fields, read and written only on the main thread:
      - `nextRecording`, a counter;
      - `current`, the recording whose events still reach the controller, or none. Comparing a post's recording number with `current` is the "generation check" referred to elsewhere in this plan;
      - `readerAlive`, the recording whose reader hasn't posted its exit yet, or none;
      - `pendingStop`: a recording, its `onStopped` and the timer's cancel function, or none;
      - `endedResult`: a recording and its WAV or null, kept when the reader ended by itself before any stop.
    - **Every reader post** (an event or the exit message) carries its recording number, and runs on the main thread.
    - **An event post** (`onCapReached`, `onBlocked`, `onFailed`) reaches the controller only while its recording is `current`.
    - **The exit message for recording `r`** does, in order:
      1. `readerAlive = none`, which ends `BUSY`;
      2. if `pendingStop` is for `r`: take it (set it to none), cancel its timer, and call `onStopped(wav)`;
      3. otherwise, if `current == r` (the reader ended by itself at the cap, on silencing or on a read error, before any stop): keep `endedResult = (r, wav)`;
      4. otherwise drop the WAV. The recording was discarded, or the timer already answered.
    - **`stop(onStopped)`**: does nothing if `current` is none or a stop is pending. Otherwise:
      1. `session.requestStop()`, and `current = none`;
      2. if `endedResult` is for that recording, take it and `main.post { onStopped(wav) }`. It is posted, so `onStopped` never runs inside `stop`;
      3. otherwise keep `pendingStop` and post the `STOP_TIMEOUT_MS` timer.
    - **The timer for recording `r`**: if `pendingStop` is still for `r`, take it and call `onStopped(null)`. Otherwise it does nothing.
    - **`discard()`**: calls `session.requestStop()` if a reader is alive, then sets `current = none`. It cancels and clears `pendingStop` and clears `endedResult`.
    - **`start`** clears `endedResult`.
    - **Why delivery happens at most once.** The exit message, the timer and `stop` all run on the main thread, and each takes `pendingStop` or `endedResult` (reads it and sets it to none) before calling `onStopped`. So `onStopped` is called at most once per recording.
  - `interface RecorderPort { fun isSupported(): Boolean; fun hasPermission(): Boolean; fun start(onCapReached: () -> Unit, onBlocked: () -> Unit, onFailed: () -> Unit): StartResult; fun stop(onStopped: (ByteArray?) -> Unit); fun discard() }`
    - `isSupported()` is `Build.VERSION.SDK_INT >= 29` in `AndroidRecorder` (P3-K).
    - `onBlocked` fires on `SILENCED` mid-recording, and `onFailed` on `SOURCE_ERROR` mid-recording (for example, permission revoked). The buffer is cleared before either.
    - **`stop` returns at once.** `onStopped` runs later on the main thread, at most once. It gets the WAV, or null when nothing was captured or the reader hadn't delivered within `STOP_TIMEOUT_MS`.
    - **`discard` returns at once** and never delivers audio. A stop callback still pending is dropped.
    - **Repeats.**
      - A second `stop` does nothing, and its callback is never called.
      - `discard` after `stop` drops the pending callback.
      - A second `discard` does nothing.
  - `interface ListenSheetPort { fun open(onShown: () -> Unit, onTapToSpeak: () -> Unit, onDone: () -> Unit, onCancel: () -> Unit); fun close() }`
  - `class ClipTracker { fun start(): Long; fun isCurrent(id: Long): Boolean; fun invalidate() }`
  - `object PlaybackWatchdog { const val GRACE_MS = 3_000L; const val UNKNOWN_DURATION_MS = 30_000L; fun timeoutMs(durationMs: Int?): Long }`. A non-positive or null duration counts as unknown.
  - `interface PlayerPort { fun play(mp3: ByteArray, onEnded: () -> Unit): Int?; fun stop(); fun thinkingTone() }`. `play` returns the duration in ms when known; `onEnded` also fires on error.
  - `AudioRecordDevice(audioRecord) : CaptureDevice`.
  - `AndroidRecorder(context) : RecorderPort` is a `PcmRecorder` wired with:
    - `SDK_INT >= 29`;
    - `checkSelfPermission(RECORD_AUDIO)`;
    - an `AudioRecordDevice` factory;
    - a daemon-`Thread`-backed `ReaderThread`;
    - a `MainPoster` over `Handler(mainLooper)` (`post`, `postDelayed`, `removeCallbacks`).
  - `AndroidListenSheet(context) : ListenSheetPort`, `AndroidPlayer(context) : PlayerPort`.

**Capture lifecycle (Planned; see "Platform findings").** Every start comes from a user tap, and only on API 29+.
1. **Bubble tap (path A).** At that tap the controller checks `isSupported()` and `hasPermission()`. `PcmRecorder.start` then runs in the accessibility service while the bubble shows "Listening".
   - **Busy check.** If the previous recording's reader hasn't posted its exit yet → `BUSY`.
   - **Creating the recorder** (`openDevice`).
     - `AudioRecord(MediaRecorder.AudioSource.MIC, 16_000, CHANNEL_IN_MONO, ENCODING_PCM_16BIT, max(minBufferSize × 2, 3_200))`.
     - Any of these → release and return `BLOCKED` (D1): a non-positive `getMinBufferSize` result; a `SecurityException`, `IllegalArgumentException` or `IllegalStateException`; a state other than `STATE_INITIALIZED`.
   - **Order inside `CaptureSession.start`** (D14), on the main thread:
     1. `registerAudioRecordingCallback(directExecutor, cb)`. The callback only calls `session.onConfigChanged()`.
     2. `startRecording()`. A recording state other than `RECORDSTATE_RECORDING` → `BLOCKED`.
     3. `checkAtStart()`. `SILENCED` → `BLOCKED`.
   - **The reader thread** starts only after `RECORDING`. Until then only the main thread has touched the `AudioRecord`. `Thread.start` hands it over, and from then on the reader alone touches it (D16).
     - `CaptureSession.runReader` maps its events. Each is posted to the main thread with the recording's number:
       - `CAP_REACHED` → `onCapReached`;
       - `SILENCED` → `onBlocked`;
       - `SOURCE_ERROR` (any negative `read`, for example `ERROR_DEAD_OBJECT` after permission is revoked; D15) → `onFailed`.
     - The reader reads only with `READ_NON_BLOCKING`, sleeps 10 ms after an empty read, and runs the clean-up (stop, unregister, release) in its `finally`.
     - **The reader's body** is `try { session.runReader(…) } finally { exit }`. At `exit`:
       - if the buffer holds audio, the reader builds `WavEncoder.wrap(session.pcm())` on its own thread. `SILENCED` and `SOURCE_ERROR` have already cleared the buffer, so they give null;
       - it posts exactly one message to the main thread with its recording number and the WAV (or null). The post gives the happens-before edge for the bytes;
       - the main thread handles that message by `PcmRecorder`'s exit rules above. After a discard, the WAV is dropped there without being delivered, sent or stored.
     - The `finally` also covers an unexpected exception in the reader, so clean-up and the exit post always happen. Such an exception is caught at the outermost level of the body and posted as `onFailed` (with the recording number, so the generation check still applies), before the exit message. The buffer is then treated as empty.
   - `silenced()` reads `audioRecord.activeRecordingConfiguration?.isClientSilenced` (D9).
   - **Stop, discard and cancellation** (main thread; nothing here waits).
     1. `session.requestStop()` sets `stopRequested`. The reader checks it at the start of every turn, which is enough because no read blocks.
     2. `current = none`, so the reader's event posts (`onCapReached`, `onBlocked`, `onFailed`) no longer reach the controller.
     3. **Stop:** if the reader already ended by itself, post `onStopped` with its kept result. Otherwise keep `onStopped` as `pendingStop` and post a `STOP_TIMEOUT_MS` timer. **Discard:** keep no callback, so the exit message delivers nothing.
     4. Return at once. The controller has already updated the UI.
     5. **The exit message arrives first:** `onStopped(wav or null)`, once, and the timer is cancelled.
     6. **The 500 ms timer fires first:** `onStopped(null)`, once. `readerAlive` stays set, so `start` answers `BUSY` until the reader's exit message arrives. The recorder is **never** released from the main thread; the reader releases it when its current read returns.
     - A second `stop` does nothing; `discard` after `stop` drops the pending callback. The clean-up runs exactly once, on the reader thread.
     - A configuration callback after the end is ignored by `CaptureSession`.
     - Service shutdown calls `discard`, which returns at once. A reader still inside a read finishes on its own.
2. **Path B.** On `BLOCKED` or `onBlocked`, the controller opens the listening sheet.
   - `ListenActivity` is started with `FLAG_ACTIVITY_NEW_TASK`, directly as a result of the user's tap. Whether that launch is allowed is **Unverified** (U3).
   - The sheet shows "Tap to speak" and **does not record**. Only the user's tap on "Tap to speak" calls `start` again.
   - "Done" stops; "Cancel", or leaving the sheet (`onStop`), cancels.
3. **No foreground service** is started on any path.
4. **Diagnostics.** One `Log.i("NativeGuide", "capture path=A|B silenced=<true|false|na> nonZero=<true|false> callback=<true|false>")` per recording. No audio content is logged.

- [ ] **Step 1: Write the failing tests.** `CaptureLoopTest` uses a scripted `FakePcmSource`, a list of chunks and `silenced()` values.
  - `PcmBufferTest`:
    - `capsAtTheContractLimit`: appending 1,000,000 bytes in 4,096-byte chunks gives `toByteArray().size == 960_000` and `isFull`.
    - `partialChunkIsTruncated`.
    - `clearEmpties`.
  - `CaptureLoopTest`:
    - `delayedSpeechIsNotTreatedAsBlocked`: 1 s of zero samples, then speech-like samples, with `silenced() == false` → never `SILENCED`; the buffer holds every byte.
    - `quietInputIsNotTreatedAsBlocked`: samples within ±3 for 3 s → never `SILENCED`.
    - `initialZerosThenSpeechKeepsEverything`: the buffer equals the concatenated input.
    - `allZeroAudioWithNoSilencingSignalNeverBlocks`: `silenced() == null` and 3 s of zeros → never `SILENCED`. This pins that audio content is never used as a detector.
    - `systemSilencedAtStartIsBlocked`: `silenced() == true` before the first chunk → `checkAtStart() == SILENCED`.
    - `systemSilencedMidRecordingIsBlocked`: `false` for the first 1 s, then `true` → `SILENCED` at the first poll after the change, within 16,000 bytes.
    - `silencingIsPolledEveryHalfSecond`: with 4,096-byte chunks, `silenced()` is consulted at start and at least once per 16,000 bytes.
    - `negativeReadIsSourceError`: `read` returns `-3` (`ERROR_INVALID_OPERATION`) → `SOURCE_ERROR`.
    - `zeroByteReadIsNoData`: `read` returns 0 → `NO_DATA`, and nothing is appended.
    - `capIsReported`: `CAP_REACHED` once 960,000 bytes are held.
    - `nonZeroSeenIsDiagnosticOnly`: the same events for an all-zero run and a non-zero run when `silenced()` is equal.
    - `configChangedChecksTheSignalImmediately`: `silenced()` turns `true` 100 bytes after a poll → `configChanged() == SILENCED` without waiting for the next poll.
  - `CaptureSessionTest` uses a `FakeCaptureDevice` that records the order of calls and the calling thread:
    - `registersTheCallbackBeforeStartingCapture`: the call order is `register`, then `startRecording`.
    - `silencedBeforeTheFirstChunkIsBlockedAndCleanedUp`: `silenced() == true` right after start → `BLOCKED`; `stop`, `unregister`, `release`, once each, in that order.
    - `startFailureCleansUpOnce`: `startRecording() == false` → `BLOCKED`; `unregister` and `release` once each.
    - `callbackSilencingAfterRecordingBeginsEndsTheRecording`: two `pump()`s with `silenced() == false`; then `silenced()` turns `true` and `onConfigChanged()` is called → the reader reports `SILENCED`, the buffer is empty, and the clean-up ran once.
    - `callbackWithoutSilencingContinues`: `onConfigChanged()` while `silenced() == false` (for example, a device change) → `CONTINUE`, and the audio is kept.
    - `unsilencingAfterSilencingHasNoEffect`: after `SILENCED`, `silenced()` turns `false` and `onConfigChanged()` is called → no second event and no second clean-up.
    - `nullActiveConfigurationIsNotSilenced`: `silenced() == null` at start and at a callback → `RECORDING`, then `CONTINUE`.
    - `pollCatchesSilencingWithoutACallback`: no `onConfigChanged()`; `silenced()` turns `true` → `SILENCED` within 16,000 bytes.
    - `callbackAfterStopIsIgnored`: `requestStop()`, then `onConfigChanged()` → `callbackSeen` is unchanged and the reader exits without an event.
    - `cleanupRunsOnTheReaderThreadInOrder`: after `runReader` returns, `stop`, `unregister`, `release` ran once each, in that order, on the reader thread.
    - `emptyReadsSleepInsteadOfSpinning`: three reads of 0 → `sleep(10)` called three times.
    - `negativeReadEndsTheSessionAsSourceError`: `read` returns `-6` (`ERROR_DEAD_OBJECT`) → `SOURCE_ERROR`, the buffer is cleared, and the clean-up ran once.
    - **Cross-thread tests.** These use real threads, a 5 s `@Timeout` each, and `CountDownLatch`es to force each interleaving. The race tests are `@RepeatedTest(200)`. They check the flag protocol on the JVM; they don't prove behaviour on a device.
      - `stopFromTheMainThreadIsSeenByARunningReader`:
        - `runReader` runs on its own thread over a source that always returns 0;
        - another thread calls `requestStop()`;
        - `runReader` returns within 1 s with no event, and the clean-up ran once, on the reader thread.
      - `aCallbackFromAnotherThreadIsSeenByTheReader`: a third thread makes `silenced()` true and calls `onConfigChanged()` → the reader reports `SILENCED` within 1 s, and every `silenced()` call after `start` was made on the reader thread.
      - `aCallbackDuringTheReadersRecheckIsNotLost`:
        - while the reader is inside the `silenced()` call that follows its `getAndSet(false)`, the test calls `onConfigChanged()` again and makes the next `silenced()` return true;
        - the reader's next turn re-checks and reports `SILENCED`.

        This pins read-and-clear in one step, rather than a read followed by a separate clear.
      - `stopIsCheckedBeforeAPendingCallback`: `onConfigChanged()` with `silenced()` true, then `requestStop()`, both before the next turn → that `pump()` returns `null`, `silenced()` isn't called again, and no event is reported.
      - `stopAndCallbackRacingLeaveOneCleanUpAndAtMostOneEvent` (`@RepeatedTest(200)`):
        - one latch releases `requestStop()` on one thread and `onConfigChanged()` (with `silenced()` true) on another, while the reader runs;
        - `runReader` returns, at most one event is reported, the clean-up ran exactly once, and no exception escaped.
      - `cleanUpOnceFromTwoThreadsRunsEachStepOnce` (`@RepeatedTest(200)`): two threads released by one latch both call `cleanUpOnce()` → `stop`, `unregister` and `release` ran once each.
  - `PcmRecorderTest` uses a real reader thread with `CountDownLatch`es, and a `FakeMainPoster`: a queue the test drains by hand, with virtual time for `postDelayed`.
    - Each test has a 5 s `@Timeout`.
    - A `FakeCaptureDevice` can make `read` hang on a latch, which simulates a native read that doesn't return.
    - These JVM tests check the coordination logic only. They don't replace device tests DT1 and DT10.
    - The tests:
      - `stopDuringRecordingDeliversTheWav`: after the reader's exit post is drained, `onStopped` is called once with `WavEncoder.wrap` of the captured PCM; the clean-up ran once, on the reader thread.
      - `stopNeverBlocksTheCaller`: `read` hangs; `stop(onStopped)` returns while the read is still hung (the latch is still closed).
      - `discardDuringRecordingDeliversNothing`: no `onStopped`, no `onCapReached`, `onBlocked` or `onFailed`; the clean-up ran once.
      - `repeatedStopIsIdempotent`: the second `stop`'s callback is never called; the first is called once; the clean-up ran once.
      - `stopThenDiscardCleansUpOnceAndDeliversNothing`.
      - `stopThenImmediateRestartIsBusyUntilTheReaderExits`: `start()` before the exit post is drained → `BUSY`; after it → `RECORDING`.
      - `hungReadTimesOutWithoutAudioAndNeverReleasesConcurrently`:
        - `read` hangs; virtual time advances 500 ms → `onStopped(null)`;
        - `release` is not called while the read is in progress;
        - `start()` → `BUSY`;
        - after the latch opens: `stop`, `unregister` and `release` run once each, on the reader thread; `onStopped` isn't called again; `start()` → `RECORDING`.
      - `readerFailureDuringShutdownPostsNothing`: `discard()`, then `read` returns `-6` → `onFailed` is not called; the clean-up ran once.
      - `unexpectedReaderExceptionStillCleansUpAndEndsBusy`: `read` throws `RuntimeException` → the clean-up ran once, `onFailed` is posted, and `start()` → `RECORDING` afterwards.
      - `callbackAfterStopIsIgnored`: `onConfigChanged` after `stop` → nothing posted, no second clean-up.
      - `serviceShutdownDuringRecordingReturnsAtOnce`: `discard()` with a hung read returns at once; no callback runs; `start()` → `BUSY` until the reader exits.
      - `eventsFromAnOldGenerationAreDropped`: an `onBlocked` posted by a stopped recording never runs its callback.
      - `lateExitAfterTheTimeoutDeliversNothingTwice`: a reader that exits 1 ms after the timer fired → `onStopped` was called once, with null.
      - `exitBeforeTheTimerDeliversOnceAndCancelsTheTimer`: the exit message is drained first → `onStopped(wav)` once; advancing virtual time 500 ms calls nothing more.
      - `readerEndedByTheCapThenStopDeliversTheWavOnce`:
        - the cap is reached and the exit message is drained before the controller calls `stop`;
        - `stop` posts `onStopped(wav)` once, with no timer armed;
        - advancing virtual time 1 s calls nothing more.
      - `discardAfterTheReaderEndedByItselfDeliversNothing`: the reader ends at the cap, then `discard()` → no `onStopped`; a later `stop` does nothing.
      - `noPermissionIsReportedWithoutOpeningADevice`: `permission() == false` → `NO_PERMISSION`, and `openDevice` is not called.
  - `ClipTrackerTest`:
    - `onlyTheLatestClipIsCurrent`: `a = start()`, `b = start()` → `isCurrent(a) == false`, `isCurrent(b) == true`.
    - `invalidateMakesNoneCurrent`.
  - `PlaybackWatchdogTest`: `timeoutMs(4_000) == 7_000`, `timeoutMs(null) == 33_000`, `timeoutMs(0) == 33_000`.
  - `ManifestPermissionsTest` (reads the main manifest under `repo.dir`):
    - `declaresRecordAudio`;
    - `declaresNoForegroundServicePermissionOrRecordingService`: no `FOREGROUND_SERVICE` substring, and no `foregroundServiceType`;
    - `listenActivityIsNotExported`.
  - `AudioRecordDevice` and `AndroidRecorder` are thin adapters with no logic of their own. Their device behaviour is covered by DT1–DT10, not by unit tests.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.audio.*"`. Expected: FAIL.
- [ ] **Step 3: Implement** the pure classes, then `AudioRecordDevice` and `AndroidRecorder`, then `AndroidListenSheet` and `ListenActivity`, then `AndroidPlayer`.
  - **`ListenActivity`** is a Compose bottom sheet:
    - the title "Speak your request" (24 sp);
    - a teal `#0F766E` "Tap to speak" button, 56 dp tall;
    - while recording, "Listening…" with a "Done" button;
    - a "Cancel" text button.
  - **The sheet bridge.** `AndroidListenSheet` talks to the activity through a process-wide bridge object. The activity calls `onShown` from `onResume`, and `close()` finishes it.
  - **`AndroidPlayer`.**
    - Writes the MP3 to `cacheDir/tts/<uuid>.mp3` and plays it with `MediaPlayer`, requesting `AUDIOFOCUS_GAIN_TRANSIENT`.
    - Deletes the file and abandons focus on completion, error and `stop`.
    - `thinkingTone()` plays `ToneGenerator(STREAM_MUSIC, 60).startTone(TONE_PROP_BEEP, 150)`.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): push-to-talk capture without a foreground service, and playback`.

### Task 3.6: Guide controller (the loop, unit-tested with fakes)

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/guide/` (no `android.*` imports): `Ports.kt`, `HeldGoal.kt`, `GoalGate.kt`, `GuideController.kt`.
- Test: `android/app/src/test/kotlin/app/nativeguide/guide/HeldGoalTest.kt`, `GoalGateTest.kt` and `GuideControllerTest.kt`, with fakes for every port and a manual scheduler and clock.

**Interfaces:**
- Consumes:
  - `SessionMachine`, `SessionState`, `SessionEvent`, `Effect`, `Phase`, `StepStatus`;
  - `GuideApi`, `ApiResult`, `TranscribeRequest`, `TranscribeResponse`, `TranscribeStatus`, `CancelTranscriptionRequest`, `ConfirmedGoal`;
  - `RecorderPort` (asynchronous `stop`), `StartResult`, `ListenSheetPort`, `PlayerPort`, `OverlayPort`, `bubbleStateFor`, `ConfirmationText`;
  - `ClipTracker`, `PlaybackWatchdog`, `ScreenRead`, `StepRequest`, `Language`.
- Produces:
  - `interface ScreenPort { fun read(): ScreenRead }`
  - `interface Cancellable { fun cancel() }`
  - `interface Scheduler { fun post(delayMs: Long, task: () -> Unit): Cancellable }`, which runs tasks on the controller thread.
  - `interface Background { fun <T> run(work: () -> T, onResult: (T) -> Unit) }`. `work` runs off-thread and `onResult` runs on the controller thread.
  - `enum class DropReason { RESPONSE, FAILED, SESSION_ENDED, REPLACED }`
  - `class HeldGoal`, with:
    - `val goal: ConfirmedGoal?`, `val lastDropReason: DropReason?`;
    - `fun hold(goal: ConfirmedGoal)`: over an existing goal it records `REPLACED`;
    - `fun onResponse(status: StepStatus)`: drops the goal with `RESPONSE` unless `retains(status)`;
    - `fun onFailed(): ConfirmedGoal?` and `fun onSessionEnded(): ConfirmedGoal?`: drop the goal with `FAILED` or `SESSION_ENDED`, and return it (or null) so that the controller can cancel it;
    - `companion object { fun retains(status: StepStatus): Boolean }`: true only for `CANNOT_SEE` and `USER_INPUT` (P3-J).
  - `enum class GateState { IDLE, TRANSCRIBING, AWAITING_CONFIRMATION, CONFIRMED }`
  - `class GoalGate`, with:
    - `val state: GateState`, `val transcriptionId: String?`, `val deferredStepId: String?`;
    - `fun begin(transcriptionId: String, stepId: String): Boolean`: `IDLE` → `TRANSCRIBING`; false otherwise.
    - `fun heard(transcriptionId: String, transcript: String): Boolean`: `TRANSCRIBING` with the same id → `AWAITING_CONFIRMATION`; false otherwise.
    - `fun confirm(): ConfirmedGoal?`: `AWAITING_CONFIRMATION` → `CONFIRMED`, returning the goal exactly once; null otherwise.
    - `fun reject(): String?`: `TRANSCRIBING` or `AWAITING_CONFIRMATION` → `IDLE`, returning the id to cancel on the backend; null otherwise.
    - `fun reset()`: any state → `IDLE`.
    - An invalid call leaves the state unchanged.
  - `class GuideController(machine: SessionMachine, api: () -> GuideApi?, language: () -> Language, screen: ScreenPort, recorder: RecorderPort, sheet: ListenSheetPort, player: PlayerPort, overlay: OverlayPort, scheduler: Scheduler, background: Background, clock: () -> Long, newTranscriptionId: () -> String, ownPackage: String, onActiveChanged: (Boolean) -> Unit)` with:
    - `fun onBubbleTapped()`, `fun onStopRequested()`, `fun onScreenEvent(packageName: String?)`, `fun onServiceStopping()`;
    - `val phase: Phase`;
    - `val heldGoal: HeldGoal` and `val gate: GoalGate`, exposed read-only for tests.
  - **Constants:**
    - `SETTLE_QUIET_MS = 500L`;
    - `TICK_MS = 1_000L`;
    - `MAX_SESSION_RECREATIONS_PER_STEP = 1`;
    - `SHEET_SHOW_TIMEOUT_MS = 1_000L`;
    - `CONFIRM_TIMEOUT_MS = 60_000L`. It must stay below the backend's `PENDING_TTL_S` (90 s).

**Rules the tests pin.** The machine already filters stale responses; the controller must not undo that.
- **Session id.**
  - `StartNewSession` clears the session id. The next backend call (the transcription) first calls `createSession(language)`.
  - `EndSession` first takes the session id, then clears it, and cancels every scheduled task (delayed sends, settle timers, ticks, watchdogs, the sheet timeout, the confirmation timeout).
  - It also:
    - calls `recorder.discard()` if a recording or stop is in progress (it returns at once);
    - closes the sheet;
    - clears the confirmation card.
  - **The cancel.** It collects `gate.reject()` and `heldGoal.onSessionEnded()`. For each distinct id they return, it sends one `cancelTranscription` with the taken session id, in the background, and ignores the result. A goal already dropped by a `refused` response returns nothing, so no cancel goes to a session the backend has closed.
  - It calls `onActiveChanged(false)`.
  - `EndSession` does **not** stop playback, so a final `task_done` or `refused` clip plays out.
- **No screen before confirmation.**
  - The controller reads the screen only:
    - for a step request after the session's first "Yes" (the confirming request and every later one);
    - for settling in `SPEAKING` or `WAITING`.
  - A transcription request carries no screen. No read is made while the gate is `TRANSCRIBING` or `AWAITING_CONFIRMATION`.
- **Snapshots.** A step request reads the screen when it is actually sent, and keeps that snapshot for exactly that `stepId`. `StepReceived` carries the snapshot recorded for its own `stepId`.
- **Voice turn, stage 1 (P3-L).** The machine emits `SendStep(withRecording = true)` when the user ends a recording.
  - The controller calls `recorder.stop(onStopped)`, which returns at once; the bubble already shows "Thinking". It keeps the `SendStep` as the gate's deferred step and calls `gate.begin(newTranscriptionId(), stepId)`.
  - **`onStopped`** is applied only if the gate is `TRANSCRIBING` with that id and no `EndSession` has happened since.
    - `null` → reduce `StopRequested`, then `overlay.showMicrophoneProblem()`.
    - A WAV → `api.transcribe(TranscribeRequest(sessionId, transcriptionId, language()), wav)` in the background. The WAV is referenced only by that call and dropped when it returns.
  - **Results** are applied only if the gate is still `TRANSCRIBING` for that id and no `EndSession` has happened since.
    - **`HEARD`:**
      - `gate.heard(…)`;
      - `overlay.showGoalConfirmation(transcript, ConfirmationText.forLanguage(language()), …)`;
      - arm `CONFIRM_TIMEOUT_MS`;
      - `overlay.showBubble(WAITING)`.
    - **`NOT_HEARD`, `FAILED` or `Failed(409)`:** reduce `StopRequested`, then `overlay.showVoiceMessage(labels.tryAgain)`.
    - **`WITHHELD`:** reduce `StopRequested`, then `overlay.showVoiceMessage(labels.sayOnlyTheTask)`. No transcript exists to show.
    - **`SessionGone`:** create a new session and transcribe the same WAV again under the same `transcriptionId`, at most once per turn. A second `SessionGone` counts as a network failure.
    - **Any other `Failed`** (the network after 3 attempts, `401`, `413`, or a malformed body): reduce `StopRequested`, then `overlay.showVoiceMessage(labels.connectionProblem)`. The `EndSession` rule sends the cancel.
- **Voice turn, stage 2.**
  - **`onConfirm`:** `gate.confirm()` returns the goal once; later taps get null and do nothing. Then:
    - clear the card and cancel the timeout;
    - `heldGoal.hold(goal)`;
    - `onActiveChanged(true)` at the session's first confirmation, which subscribes accessibility events;
    - read the screen, and send the deferred step with the same `stepId` and `confirmedGoal = goal`.
  - **`onReject`, the timeout, or Stop:** reduce `StopRequested`; the `EndSession` rule sends the cancel. For reject and the timeout, show `labels.tryAgain`.
  - **Bubble taps** are ignored while the gate is `TRANSCRIBING` or `AWAITING_CONFIRMATION`.
  - When the deferred step's response is accepted, `gate.reset()`.
- **Held confirmed goal (P3-J, matching the contract).**
  - Every step request attaches `heldGoal.goal` as `confirmed_goal` while one is held. That includes the confirming request and the `user_input` and `cannot_see` retries.
  - A response accepted for the pending step calls `heldGoal.onResponse(status)`. Only `CANNOT_SEE` and `USER_INPUT` keep the goal.
  - A `REFUSED` response drops it (`RESPONSE`), and the machine's `EndSession` ends the session.
  - **A request that carries a held goal and fails for good** (`Failed(409)`, `SessionGone`, or any other `Failed` after the client's 3 attempts):
    - `heldGoal.onFailed()`;
    - reduce `StopRequested`;
    - show `labels.tryAgain` for `409` and `SessionGone`, and `labels.connectionProblem` otherwise.

    The dropped goal's id is cancelled once. It is never re-sent under a new `stepId`.
  - A step request never carries audio: `GuideApi.step` has no audio parameter.
- **Verification requests without a held goal** keep the Phase 2 rules:
  - a failure → `RequestFailed(stepId)` → `NEED_USER` with the connection problem;
  - `SessionGone` → create a new session and re-send the same `stepId`, at most once per step. A second `SessionGone` posts `RequestFailed`.
- **Capture (P3-K).**
  - **At every `StartRecording`:**
    - if `!recorder.isSupported()`, reduce `StopRequested` and call `overlay.showVoiceUnsupported()`;
    - otherwise, if `!recorder.hasPermission()`, reduce `StopRequested` and call `overlay.showMicrophoneProblem()`.
    - In both cases `recorder.start` is never called.
  - **`RECORDING`:** path A.
  - **`BLOCKED`, or `onBlocked` later:** call `sheet.open(...)`. The phase stays `LISTENING`, and nothing records until `onTapToSpeak`. `BLOCKED` comes only from a start failure or the start-time silencing check, and `onBlocked` only from the system silencing signal. Neither comes from quiet audio.
  - **`BUSY` or `NO_PERMISSION`:** reduce `StopRequested` and call `showMicrophoneProblem()`.
  - **`onFailed`** (a read error mid-recording, for example permission revoked): reduce `StopRequested` and call `showMicrophoneProblem()`. The partial recording is discarded.
  - **Sheet timeout:** if `onShown` hasn't arrived within `SHEET_SHOW_TIMEOUT_MS`, close the sheet, reduce `StopRequested`, and call `showMicrophoneProblem()`.
  - **`onTapToSpeak`:** calls `recorder.start` again. Anything other than `RECORDING` closes the sheet, stops and shows the microphone problem.
  - **`onDone`** acts as the second tap: the machine emits `SendStep`, the sheet closes, and stage 1 begins. No screen is read for the transcription.
  - **After "Yes", if the step's screen read is still `ownPackage`** (for example, the sheet is somehow still in front), NativeGuide never sends its own window. It sends an empty read instead (`SnapshotBuilder.build(null, ownPackage, null)`). The backend answers `cannot_see`, the usual retry follows, and the confirmed goal rides along (P3-J).
  - **`onCancel`:** reduces `StopRequested`.
  - **Bubble taps while the sheet is open** are ignored.
  - **The recording cap** acts as the second tap.
  - **Late recorder callbacks.** `onCapReached`, `onBlocked`, `onFailed` and `onStopped` are ignored unless they belong to the current recording and turn. The recorder's generation check (Task 3.5) is the first line, and this rule is the second.
- **Playback.**
  - `PlayAudio` decodes base64, starts a clip with `ClipTracker`, and arms a watchdog for `PlaybackWatchdog.timeoutMs(duration)`.
  - `onEnded` and the watchdog post `PlaybackEnded` only if that clip is still current.
  - `StopAudio` invalidates the tracker.
- **Late background results.** A `createSession`, `transcribe` or `step` result is applied only if no `EndSession` has happened since the request was issued, and only if it is still awaited:
  - a step result: its `stepId` is still the machine's `pendingStepId`;
  - a transcription: its `transcriptionId` is the gate's.

  A session id created for a session that has since ended is discarded, never reused. A late `step` result also passes through the machine's stale filter.
- **Settling.**
  - `onScreenEvent` is ignored when the phase is not `SPEAKING` or `WAITING`, or when `packageName == ownPackage`.
  - Otherwise it (re)starts a 500 ms quiet timer, then reads the screen and posts `ScreenSettled`.
- **Ticks.** While `WAITING`, a `Tick(clock())` is posted every 1 s.
- **Effects.** `Highlight` and `ClearHighlight` map to the overlay. Every transition calls `overlay.showBubble(bubbleStateFor(phase))`, except while the gate is `AWAITING_CONFIRMATION`, when the bubble shows `WAITING`. Entering `THINKING` plays `player.thinkingTone()`.
- **No configuration.** If `api()` returns null, the controller ends the turn with the connection problem; no request is made.
- **Active flag.** `onActiveChanged(true)` fires at the first confirmation of a session, and `onActiveChanged(false)` when the phase returns to `IDLE`.
- **Service stopping.** `onServiceStopping()` reduces `StopRequested`, which runs the `EndSession` rules above. It then calls `overlay.removeAll()`, `sheet.close()` and `recorder.discard()`, and returns without waiting for any thread.

- [ ] **Step 1: Write the failing tests.** [A1]–[A11] refer to this review's required Android tests. [A10], the Kannada, Hindi and English labels, is `ConfirmationTextTest` in Task 3.4.
  - `HeldGoalTest`:
    - `cannotSeeAndUserInputRetain`: after `hold(g)`, `onResponse` with either leaves `goal` equal to `g`.
    - `nextStepTaskDoneNeedUserAndRefusedDrop`: `goal == null`, `lastDropReason == RESPONSE`.
    - `failureDropsAndReturnsTheGoal`: `onFailed() == g`, `lastDropReason == FAILED`.
    - `sessionEndDiscardsAndReturnsTheGoal`: `onSessionEnded() == g`, `lastDropReason == SESSION_ENDED`; a second call returns null.
    - `newGoalReplaces`: `lastDropReason == REPLACED`, and `goal` is the new one.
    - `retainsMatchesTheContract`: `retains(s)` is true exactly for `CANNOT_SEE` and `USER_INPUT`.
  - `GoalGateTest`:
    - `fullTurnFollowsTheStates`: `begin` → `heard` → `confirm` → `reset`.
    - `confirmReturnsTheGoalOnlyOnce` [A6].
    - `heardForAnOldIdIsIgnored`.
    - `confirmBeforeHeardIsIgnored`.
    - `rejectReturnsTheIdToCancelAndGoesIdle`.
    - `rejectAfterConfirmIsIgnored`.
    - `beginWhileBusyIsRefused`.
  - `GuideControllerTest`:
    1. `firstTapStartsRecordingAndCreatesTheSessionOnlyForTheTranscription`: `recorder.start` is called at the tap; `createSession` is called only when the transcription is sent.
    2. `secondTapStopsWithoutWaitingAndShowsThinking`: `recorder.stop` is called with a callback; the phase is `THINKING` and the bubble shows "Thinking" before `onStopped` is delivered; no `transcribe` yet.
    3. `deliveredRecordingGoesToTranscribeOnly` [A1]: exactly one `transcribe`, carrying the WAV and a request of exactly `sessionId`, `transcriptionId` and `language`; zero `step` calls; zero screen reads.
    4. `stopDeliveringNoAudioShowsMicrophoneProblem`: `onStopped(null)` → `StopRequested`, the microphone problem shown, no `transcribe`.
    5. `heardTranscriptShowsTheConfirmation`: `showGoalConfirmation("open settings", labels for the session language, …)`.
    6. `noInstructionIsShownBeforeConfirmation` [A1].
    7. `noHighlightBeforeConfirmation` [A1].
    8. `noInstructionAudioBeforeConfirmation` [A1].
    9. `noScreenIsReadAndNoEventsAreSubscribedBeforeConfirmation` [A1]: zero screen reads, and `onActiveChanged(true)` not called, until `onConfirm`.
    10. `confirmSendsExactlyOneStepWithTheTranscriptionIdAndText` [A2]:
        - one `step` call;
        - its `confirmedGoal` equals the transcription's id and transcript;
        - its `stepId` is the deferred one;
        - the screen is read once, at that moment.
    11. `confirmingPresentsTheStep`: the response's instruction, highlight and audio are presented after "Yes".
    12. `rejectEndsTheSessionAndCancelsOnTheBackend` [A3]:
        - zero `step` calls and one `cancelTranscription` call;
        - `EndSession`;
        - `heldGoal.goal == null`;
        - `showVoiceMessage(labels.tryAgain)`.
    13. `stopWhileConfirmingEndsTheSession` [A4]: the card is cleared, one cancel is sent, nothing is presented, and no step is sent.
    14. `stopWhileTranscribingEndsTheSession` [A4]: one cancel; a later `onStopped` or transcription result is ignored.
    15. `unansweredConfirmationTimesOut` [A5]: 60,000 ms with no answer → the same as reject.
    16. `duplicateConfirmTapsSendOneStepRequest` [A6].
    17. `transcriptionResultAfterStopIsIgnored` [A7]: no card, no step.
    18. `stepResultAfterStopShowsNothing` [A7]: a `step` result arriving after Stop → no instruction, highlight or audio.
    19. `heardResultForAnOldTranscriptionIsIgnored` [A7].
    20. `transcriptionNetworkFailureEndsTheSessionWithConnectionProblem` [A8]: `Failed(null)` → `StopRequested`, `showVoiceMessage(labels.connectionProblem)`, no card, one cancel. The next tap creates a new session and records again.
    21. `confirmationNetworkFailureEndsTheSessionAndNeverResends` [A8]: `Failed(null)` on the confirming step → the connection problem, one cancel. The next tap records, transcribes and confirms afresh, and no request carries the old confirmation.
    22. `conflictOnTheConfirmingStepEndsTheTurn`: `Failed(409)` → `StopRequested`, then `labels.tryAgain`.
    23. `verificationStepFailureKeepsTheSessionInNeedUser` [A8]: a request without a held goal fails → `RequestFailed` → `NEED_USER` with the connection problem; the next tap records in the same session.
    24. `withheldResultNeverShowsATranscript` [A9]: `WITHHELD` → no `showGoalConfirmation`; `showVoiceMessage(labels.sayOnlyTheTask)`.
    25. `notHeardAndFailedEndTheTurnWithTryAgain`.
    26. `fakeModeFollowsTheSameWorkflow` [A11]: a `HEARD` carrying the canned demo goal ("Show me how this works") is confirmed like any other; nothing is sent to `step` before `onConfirm`.
    27. `bubbleTapsAreIgnoredWhileTranscribingOrConfirming`.
    28. `sessionGoneDuringTranscriptionRecreatesOnce`: a new session, the same WAV, the same `transcriptionId`.
    29. `sessionGoneWithAConfirmedGoalEndsTheTurn`.
    30. `heldGoalRidesAlongThroughCannotSeeAndUserInputUntilClosed`: the same `confirmedGoal` on the retry and on the request after `user_input`; none after a closing `next_step`.
    31. `refusedDropsTheGoalAndEndsTheSessionWithoutACancel`: `heldGoal.lastDropReason == RESPONSE`; `EndSession`; zero `cancelTranscription` calls; the final `refused` audio still plays.
    32. `failedRequestCarryingTheHeldGoalEndsTheSessionAndCancels`: a `cannot_see` retry fails for good → `lastDropReason == FAILED`, `StopRequested`, one cancel for that id.
    33. `verificationSessionGoneRecreatesTheSessionOncePerStep`.
    34. `waitingTicksEverySecondAndSendsNotDoneAt45s`: `SendStep` with `LastStep(prev, NOT_DONE)` once the clock reaches 45,000 ms.
    35. `screenEventsSettleAfter500msQuiet`: events at 0, 200 and 400 ms → exactly one read, at 900 ms.
    36. `screenEventsIgnoredWhenIdleOrFromOwnPackage`: zero reads.
    37. `noScreenReadWhileIdle`.
    38. `playbackEndedFromAnOlderClipIsIgnored`.
    39. `finalTaskDoneAudioIsNotCutByEndSession`.
    40. `stopCutsAudioDiscardsRecordingAndCancelsTheDelayedRetry`.
    41. `watchdogEndsSpeakingWhenThePlayerNeverReports`.
    42. `permissionIsCheckedAtEveryTap`: permission true for session 1 and false for session 2 → no `recorder.start` in session 2, and the microphone problem is shown (Review Focus 5, DT5).
    43. `unsupportedVersionNeverRecords`: `isSupported() == false` → no `recorder.start`, `showVoiceUnsupported()` called, back to `IDLE`.
    44. `busyRecorderShowsMicrophoneProblem`: `start` returns `BUSY` → `StopRequested`, microphone problem.
    45. `blockedCaptureOpensTheSheetWithoutRecording`: `start` called once, returning `BLOCKED`; the sheet opens; after 10 s of advanced time, still one `start` call.
    46. `silencedMidRecordingOpensTheSheet`.
    47. `sheetTapToSpeakStartsRecordingAndDoneTranscribesWithoutAScreenRead`.
    48. `sheetThatNeverAppearsStopsWithMicrophoneProblem`.
    49. `sheetCancelStops`.
    50. `bubbleTapsAreIgnoredWhileTheSheetIsOpen`.
    51. `recordingCapActsAsSecondTap`.
    52. `quietRecordingIsTranscribedNormally`: the recorder delivers a WAV of quiet audio with no `onBlocked` → `transcribe` carries it; no sheet; no microphone problem.
    53. `readFailureMidRecordingStopsWithMicrophoneProblem`: `onFailed` → `StopRequested`, the microphone problem shown, nothing transcribed.
    54. `stopDuringRecordingDiscardsItWithoutWaiting`: long-press while `LISTENING` → `recorder.discard()`; the bubble shows `IDLE` in the same call; no `transcribe`.
    55. `afterAMicrophoneProblemTheNextTapStartsAFreshAttempt`: after the microphone problem, a tap → a new session, `recorder.start` called again, and no old goal held.
    56. `sessionCreatedAfterStopIsDiscarded`: Stop while `createSession` is in flight → its result is ignored, and the next session creates a new id.
    57. `recorderCallbacksAfterStopAreIgnored`: Stop, then `onBlocked`, `onFailed`, `onCapReached` and `onStopped` → no sheet, no microphone problem, no `transcribe`.
    58. `readAfterConfirmationThatIsStillOwnPackageSendsAnEmptyRead`: after "Yes", the step's screen read returns `ownPackage` → the request carries no elements, and the confirmed goal is attached.
    59. `serviceStoppingStopsEverythingWithoutWaiting` (Review Focus 3): no pending scheduled tasks; overlays removed; sheet closed; `recorder.discard()` called; gate `IDLE`; one best-effort cancel if a record was open.
    60. `enteringThinkingPlaysTheTone`.
    61. `activeFlagTurnsOnAtTheFirstConfirmationAndOffAtIdle`.
    62. `eachDroppedConfirmationIsCancelledAtMostOnce`: Stop while confirming, then the service stops → exactly one cancel.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.guide.*"`. Expected: FAIL.
- [ ] **Step 3: Implement `HeldGoal`, `GoalGate`, then `GuideController`.** The controller is a single-threaded executor of `Transition.effects` in list order. `SessionEvent`s raised inside an effect are queued and reduced after the current effect list finishes, never reentrantly.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): guide controller runs the two-stage session loop`.

### Task 3.7: Accessibility service wiring

**Files:**
- Create: `android/app/src/main/kotlin/app/nativeguide/service/GuideAccessibilityService.kt`, `ServiceEvents.kt`.
- Create: `android/app/src/main/res/xml/accessibility_service_config.xml`.
- Modify: `AndroidManifest.xml` (the service with `android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`, `exported="true"`, the intent filter, and the meta-data `android.accessibilityservice`) and `strings.xml` (`accessibility_description`, in plain language: "Reads the screen only while you ask NativeGuide for help. Never taps for you.").
- Test: `android/app/src/test/kotlin/app/nativeguide/service/ServiceEventsTest.kt`, `AccessibilityConfigTest.kt`.

**Interfaces:**
- Consumes: `GuideController`, `ScreenReader`, `OverlayManager`, `AndroidRecorder`, `AndroidListenSheet`, `AndroidPlayer`, `SettingsStore`, `OkHttpGuideApi`, `DenyList`.
- Produces: `object ServiceEvents { fun typesFor(active: Boolean): Int }`, giving `0` when idle and `TYPE_WINDOW_STATE_CHANGED or TYPE_WINDOW_CONTENT_CHANGED` (`0x20 or 0x800`) when active.

- [ ] **Step 1: Write the failing tests.**
  - `ServiceEventsTest`: `typesFor(false) == 0`, `typesFor(true) == 0x820`.
  - `AccessibilityConfigTest`, reading the XML under `repo.dir`:
    - `canRetrieveWindowContent="true"` and `canPerformGestures="false"`;
    - no `canTakeScreenshot` (P3-E);
    - `accessibilityFlags` contains `flagRequestAccessibilityButton`, `flagRetrieveInteractiveWindows` and `flagReportViewIds`;
    - `accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged"`;
    - the manifest service declares `BIND_ACCESSIBILITY_SERVICE`.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.service.*"`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - **`onServiceConnected`:**
    - build the controller with `Handler(mainLooper)` as the `Scheduler`, one single-thread executor plus a main handler as the `Background`, and `newTranscriptionId = { UUID.randomUUID().toString() }`;
    - read `api` from `SettingsStore.load()` at each use, so settings changes apply without a restart;
    - set `serviceInfo.eventTypes = ServiceEvents.typesFor(false)`;
    - register the accessibility-button callback → `onBubbleTapped`;
    - show the bubble.
  - **`onActiveChanged`** updates `serviceInfo.eventTypes`.
  - **`onAccessibilityEvent`** → `controller.onScreenEvent(event.packageName?.toString())`.
  - **`onInterrupt`, `onUnbind` and `onDestroy`** → `controller.onServiceStopping()`, which also closes the listening sheet and discards any recording without waiting for the reader thread (Task 3.5). Then shut down the executor.
  - The service never starts a foreground service (P3-K).
  - `AndroidRecorder.isSupported()` is `Build.VERSION.SDK_INT >= 29`. On API 26–28 a tap shows "Voice guidance needs Android 10 or newer.", nothing is recorded, and no backend session is created. That is pinned by `unsupportedVersionNeverRecords`; on a device it is **Unverified** (no image).
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK, with the no-automation check passing.
- [ ] **Step 5: Commit**: `feat(app): accessibility service connects the guide loop`.

### Task 3.8: Fake-mode demo step with a safe target (backend; only if P3-A is approved)

Depends on Task 3.0.

**Files:**
- Modify: `backend/src/nativeguide/services/steps.py`.
  - Add the optional `StepService` constructor argument `demo_planner: Callable[[StepRequest, list[str]], str] | None = None`.
  - When it is set, `_plan` uses its returned raw reply in place of `port.chat`, and **the same parse and guard path** validates it.
  - Default `None`, so live behaviour is unchanged.
  - `_plan` runs only at step 9 of `handle`, after a claim or from a goal an earlier claim set (P3-L, P3-M). The hook is therefore unreachable before a confirmation.
- Modify: `backend/src/nativeguide/api/app.py`:
  - the fake-mode composition passes `demo_planner=demo_plan`;
  - `DemoSarvam.transcribe` returns `CANNED_DEMO_GOAL`, through the same `TranscriptionService` as live mode;
  - the live composition passes nothing.
- Test: `backend/tests/api/test_app.py` (API level, through the HTTP app) and `backend/tests/services/test_confirmed_steps.py` (the hook goes through the guards).

**Interfaces:**
- Consumes: the existing `DemoSarvam(FakeSarvam)`, `CANNED_DEMO_REPLY` (`task_done`), `StepRequest`, `ScreenSnapshot`, `UiElement`, the existing guards, and Task 3.0's `/v1/transcribe`, `confirmed_goal` and claim.
- Produces, in `api/app.py`:
  - `CANNED_DEMO_GOAL = "Show me how this works"`
  - `CANNED_DEMO_STEP` (`next_step`, `element_id "e1"`, `action "tap"`, instruction `"Tap the highlighted item."`, `done_when {"kind": "screen_changed", "value": ""}`)
  - `CANNED_DEMO_NO_TARGET` (`need_user`, `element_id ""`, `action "none"`, instruction `"This demo needs a screen with a button to point at."`, `done_when {"kind": "screen_changed", "value": ""}`)
  - `def demo_plan(req: StepRequest, history: list[str]) -> str`, with these rules:
    - history not empty → `CANNED_DEMO_REPLY`;
    - else, if the snapshot has an element with `id == "e1"`, `clickable is True` and a non-blank `label` → `CANNED_DEMO_STEP`;
    - else → `CANNED_DEMO_NO_TARGET`.

- [ ] **Step 1: Write the failing tests.**
  - **Setup.** These are API tests through the app created with no Sarvam key (fake mode), with the demo token and a session from `POST /v1/sessions` (language only).
  - **The two-stage flow:**
    1. `POST /v1/transcribe` with a WAV gets `heard`, with `transcript == CANNED_DEMO_GOAL`.
    2. `POST /v1/step` with `confirmed_goal = {transcription_id, CANNED_DEMO_GOAL}`.
  - **Tests:**
    - `test_fake_mode_transcription_hears_the_demo_goal_and_does_not_plan`: `heard`, `CANNED_DEMO_GOAL`, no `chat` call recorded by `DemoSarvam`, and the demo hook not called.
    - `test_fake_mode_without_confirmation_never_plans`: a step without `confirmed_goal` → `need_user`, no `chat` call, and the hook not called.
    - `test_fake_mode_valid_clickable_e1_gets_one_highlighted_step`: after the flow:
      - `status == "next_step"`, `element_id == "e1"`;
      - `bounds` equals `e1`'s submitted bounds;
      - `delivery == "text_only"`, and `transcript is None` (v0.2).
    - `test_fake_mode_missing_e1_gives_need_user_without_a_highlight`: the snapshot has only a clickable `e2` → `status == "need_user"`, `element_id is None`, `bounds is None`.
    - `test_fake_mode_non_clickable_e1_gives_need_user_without_a_highlight`: `e1` with `clickable: false` → as above.
    - `test_fake_mode_never_highlights_an_ineligible_target`, parametrised over:
      - `e1` missing;
      - `e1` not clickable;
      - `e1` with label `""`;
      - `e1` with label `"   "`.

      For each: `status != "next_step"`, `element_id is None` and `bounds is None`.
    - `test_fake_mode_after_the_step_is_done_says_all_done`: the next request with `last_step {id, "done"}` and no `confirmed_goal` → `status == "task_done"`, with no bounds.
    - `test_live_mode_never_uses_the_demo_planner`: an app built with an injected port and an eligible `e1` → after transcribe and confirm, the response comes from the port's scripted reply, and the port's `chat` was called.
  - In `test_confirmed_steps.py`, `test_demo_planner_reply_still_passes_the_guards`: a `demo_planner` returning a `next_step` on an absent `e9` is rejected by the unknown-element guard, and the response is `need_user` with no bounds.
  - `test_two_stage.py`'s `test_fake_mode_cannot_bypass_confirmation` and `test_fake_mode_enforces_the_same_lifecycle` (Task 3.0) keep passing with the hook in place.
- [ ] **Step 2:** Run `cd backend; uv run pytest tests -q -k "fake_mode or demo_planner or live_mode_never"`. Expected: FAIL.
- [ ] **Step 3: Implement** the hook and `demo_plan` as specified. Don't change prompts, guards, the planner schema or any live code path.
- [ ] **Step 4:** Run `pwsh -NoProfile -File scripts/check-backend.ps1`. Expected: `check-backend: OK`, coverage ≥85%. Then `uv run pytest --collect-only -q -k short_circuit tests/services/test_steps.py`. Expected: exactly 9 tests.
- [ ] **Step 5: Commit**: `feat(backend): fake mode demonstrates one step on an eligible target`.

### Task 3.9: End-to-end run on emulators

**Files:**
- Create: `docs/checklists/phase3-e2e.md`, the written checklist with a result column, where every row starts as **untested**.
- Modify: none in code, unless the run finds a defect. Defects are fixed test-first in the owning task's files.

- [ ] **Step 1: Set up.**
  - Create API 34, API 33 and API 35 Google APIs x86_64 AVDs from the installed system images.
  - In each emulator's extended controls, turn on "Virtual microphone uses host audio input".
  - Start the backend in fake mode with `scripts/run-backend.ps1`, keeping its console visible: its INFO lines include `sarvam_call name=…` (no content).
- [ ] **Step 2: Install and configure.** Install the debug APK (`android\gradlew.bat -p android :app:installDebug`). On the setup screen enter `http://10.0.2.2:8000`, the token and Kannada, then allow the microphone.
- [ ] **Step 3:** The tester turns on NativeGuide in Accessibility settings by hand. The app never does this itself.
- [ ] **Step 4: Microphone device tests** (DT1–DT10 in "Platform findings"; run them as written there).
  - For each test, record the fields listed there and a result: pass, fail or **untested**.
  - Emulator tests: DT1, DT2, DT3, DT5, DT6, DT7 (if the emulator supports the toggle), DT9 and DT10.
  - Physical-device tests: DT4, DT8, and DT1 and DT7 again. If no physical device is available in Phase 3, they are written down as **untested (no device)**.
  - API 26–28 is out of scope (U2) and is written down as untested, never as passed or failed.
- [ ] **Step 5: Run the checklist** (on API 34), recording pass or fail and the observation for each:
  1. Bubble visible over Settings and draggable; it snaps to an edge.
  2. Tap, speak, tap (or the sheet flow):
     - "Thinking" plus the tone, then the confirmation card in Kannada: "ನಾನು ಕೇಳಿದ್ದು:", the heard text, "ಹೌದು, ಸರಿ" and "ಇಲ್ಲ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ". The Kannada text renders, with no empty boxes.
     - Nothing else is shown, and the backend console shows no `sarvam_call name=chat`, until "Yes".
     - After "Yes", the caption shows the instruction.
  3. With P3-A on a screen whose `e1` is clickable, after "Yes": the spotlight surrounds `e1`, and the dim is 55% slate.
  4. With P3-A on a screen whose `e1` is missing or not clickable, after "Yes": no spotlight, and the caption shows the demo's "needs a screen with a button" line.
  5. Tapping `e1` yourself completes the step: `last_step done` is sent, then "All done."
  6. Waiting 45 s without acting sends `not_done`.
  7. Long-press stops: highlight, caption, confirmation card, sheet and recording all clear within 1 s, with no visible freeze.
  8. With "remove animations" on, the ring does not pulse.
  9. Rotating the emulator: the spotlight stays on target after the next step.
  10. Deny-listed package: `refused`, and the session ends. The backend console shows `session_closed reason=refused`, and the next tap starts a new session. To check the deny-list path, use a test app with that package id only if one is available; otherwise mark it untested.
  11. A focused password field gives `user_input`, with the field highlighted. Type a distinctive dummy string (not a real password) into the field, and confirm it appears in no logcat line and no backend log line. That the request body carries no field text is pinned by the Phase 2 `SnapshotBuilder` tests, not by this device check.
  12. Stopping the backend mid-request shows the connection problem after 3 attempts. During a transcription or a confirmation, the session also ends, and the next tap starts a new one.
  13. Disabling the service mid-session removes all overlays and closes the sheet.
  14. Logcat filtered by `NativeGuide`, and the backend console, contain no screen text, token, URL, transcript or confirmed goal.
  15. "No, try again" on the confirmation:
      - no instruction, highlight or audio is presented;
      - the session ends, and the try-again message is shown;
      - the backend console shows no `sarvam_call name=chat` after the transcription.
  16. Leaving the confirmation unanswered for 60 s ends the session the same way.
  17. Tapping "Yes" twice quickly sends one step request. In fake mode the backend console shows exactly one `sarvam_call name=chat` for it.
  18. Switch the language to Hindi, then English, in settings and repeat item 2. The card's labels follow the language and render correctly.
  19. Long-press to Stop while the bubble shows "Thinking", before the card appears:
      - the session ends;
      - the backend console shows a `transcription_cancel result=…` line and no `sarvam_call name=chat`;
      - no card appears afterwards.
- [ ] **Step 6: Commit** the filled checklist: `docs: Phase 3 end-to-end checklist results`. Anything not run stays **untested**, never passed.

## Implementation order and dependencies

| Order | Task | Depends on | Why this order |
| --- | --- | --- | --- |
| 1 | 3.0 Contract v0.2 and backend | — | The security boundary lives in the backend; every phone task codes against v0.2 |
| 2 | 3.1 Build setup and settings | — | Dependencies and configuration for every `:app` task |
| 3 | 3.2 v0.2 models and client | 3.0, 3.1 | The client speaks the new contract |
| 4 | 3.3 Screen reading | 3.1 | Independent of the voice turn |
| 5 | 3.4 Overlays and confirmation card | 3.1 | The card and its labels are needed by 3.6 |
| 6 | 3.5 Recording and playback | 3.1 | The asynchronous `RecorderPort` is needed by 3.6 |
| 7 | 3.6 Guide controller | 3.2, 3.3, 3.4, 3.5 | Wires the ports together |
| 8 | 3.7 Accessibility service | 3.6 | Composition on the device |
| 9 | 3.8 Fake-mode demo step | 3.0 (only if P3-A is approved) | Needed for the emulator run without a live key |
| 10 | 3.9 End-to-end run | all | Device evidence |

## Planned test counts and acceptance

None of these tests exists yet; none has been run. The counts are what the plan specifies; parametrised tests count once.

| Task | New or changed tests | Count |
| --- | --- | --- |
| 3.0 | `test_planning_boundary.py`; `test_transcriptions.py`; `test_confirmed_steps.py`; `test_two_stage.py` (including the 5 moved); `test_models.py` additions; `test_sessions.py` addition | 7; 20; 24; 18; 4; 1 |
| 3.0 | `test_steps.py`: the nine rewritten (still nine); the other recording tests moved or changed to a confirmed goal; every other call loses its audio argument | 9 rewritten |
| 3.0 | `test_app.py`: the ten tests that relied on a typed goal get a confirmed goal; `test_sessions.py`: `create(language)` for the existing tests | setup only |
| 3.1 | `BackendUrlTest`, `DemoTokenTest`, `NetworkSecurityConfigTest` | 9 |
| 3.2 | `ModelsTest` additions; `OkHttpGuideApiTest` | 5; 13 |
| 3.3 | screen tests | 11 |
| 3.4 | overlay tests, including `ConfirmationTextTest` (3) | 11 |
| 3.5 | `PcmBufferTest`, `CaptureLoopTest`, `CaptureSessionTest`, `PcmRecorderTest`, `ClipTrackerTest`, `PlaybackWatchdogTest`, `ManifestPermissionsTest` | 3, 12, 18, 17, 2, 1, 3 |
| 3.6 | `HeldGoalTest`, `GoalGateTest`, `GuideControllerTest` | 6, 7, 62 |
| 3.7 | `ServiceEventsTest`, `AccessibilityConfigTest` | 2 |
| 3.8 | fake-mode API tests; guard test | 8; 1 |
| 3.9 | device tests DT1–DT10 and a 19-item checklist | manual |

**Where the mandatory tests live.**
- **Backend [1]–[18]:**
  - [1] `test_transcription_never_calls_the_planner`;
  - [2] `test_the_transcription_module_imports_nothing_that_plans` and `test_the_transcription_service_needs_only_a_transcriber`;
  - [3] `test_a_heard_transcript_is_never_planned_without_a_confirmation` and `test_no_request_without_a_validated_confirmation_reaches_the_planner`;
  - [4] `test_a_confirmation_missing_its_transcription_id_gets_422` and `test_an_unknown_transcription_id_is_rejected`;
  - [5] `test_a_transcription_id_from_another_session_is_rejected`;
  - [6] `test_an_expired_transcription_cannot_be_planned`;
  - [7] `test_a_cancelled_transcription_cannot_be_planned`;
  - [8] `test_a_replaced_transcription_cannot_be_planned`;
  - [9] `test_confirmed_text_must_match_the_stored_transcript`;
  - [10] `test_a_goal_giving_a_secret_is_withheld_never_stored_or_returned` and `test_an_answer_naming_a_secret_is_withheld`;
  - [11] `test_a_valid_confirmation_plans_exactly_once`;
  - [12] `test_the_same_step_id_replays_the_original_result`;
  - [13] `test_a_different_step_id_cannot_reuse_the_transcription`;
  - [14] `test_concurrent_confirmations_plan_once`;
  - [15] `test_a_retry_after_a_lost_response_does_not_plan_again`;
  - [16] `test_a_planner_failure_after_confirmation_is_stored_and_replayed`;
  - [17] `test_cancel_racing_confirmation_is_deterministic`;
  - [18] `test_fake_mode_cannot_bypass_confirmation`.
- **Android [A1]–[A11]:**
  - [A1] tests 3 and 6–9 (no output before "Yes");
  - [A2] test 10 (exactly one confirmation request);
  - [A3] test 12 ("No" ends the session);
  - [A4] tests 13–14 (Stop ends the session);
  - [A5] test 15 (the timeout);
  - [A6] test 16 and `confirmReturnsTheGoalOnlyOnce` (duplicate "Yes" taps);
  - [A7] tests 17–19 (late responses ignored);
  - [A8] tests 20, 21 and 23 (network failures, with recovery);
  - [A9] test 24 (secret transcripts never shown);
  - [A10] `ConfirmationTextTest` (Kannada, Hindi and English labels);
  - [A11] test 26 (fake mode follows the same flow).
- **Recorder cases (P3-K):** `PcmRecorderTest`, listed in Task 3.5. JVM tests simulate a hung native read; they do not replace device tests DT1 and DT10.
- **The three corrections in this revision:**
  - **Closed-session replay:**
    - `test_a_refused_session_replays_the_same_step_and_refuses_everything_else` (HTTP);
    - `test_requests_queued_behind_a_refusal_get_session_not_found`;
    - `test_a_closed_session_is_found_only_for_replay`;
    - `test_only_the_step_service_can_see_a_closed_session`.
  - **Recorder thread safety:**
    - the six cross-thread tests in `CaptureSessionTest`;
    - `exitBeforeTheTimerDeliversOnceAndCancelsTheTimer`, `readerEndedByTheCapThenStopDeliversTheWavOnce` and `discardAfterTheReaderEndedByItselfDeliversNothing` in `PcmRecorderTest`.
  - **Tombstone retention:** `test_an_evicted_tombstone_still_refuses_its_id` and `test_a_session_accepts_at_most_256_transcription_ids`.

**Acceptance:**
- every listed test exists, was seen failing first, and passes;
- `check-android` and `check-backend` exit 0;
- the nine rewritten short-circuit tests pass, and there are still exactly nine;
- no `audio_wav` or `_hear` remains in `steps.py`, and no `goal_text` remains in the backend API;
- a refused session answers its own `step_id` by replay and `404` to everything else, and no transcription id is ever accepted twice in one session;
- the recorder's cross-thread race tests pass on every repetition;
- the device results are recorded honestly, with anything not run marked **untested**.

## Phase exit checks

- [ ] `pwsh -NoProfile -File scripts/check-android.ps1` exits 0 in the working tree. It runs the core and app unit tests, `assembleDebug`, `lintDebug`, the no-automation check and the secret scan.
- [ ] `pwsh -NoProfile -File scripts/check-backend.ps1` exits 0.
- [ ] `pwsh -NoProfile -File scripts/tests/run-guard-tests.ps1` passes.
- [ ] `uv run pytest --collect-only -q -k short_circuit tests/services/test_steps.py` (in `backend`) lists exactly 9 tests, and `test_planning_boundary.py` passes.
- [ ] `shared/contract/step-api.md` says v0.2, and `ModelsTest` decodes every example in `shared/contract/examples/`.
- [ ] `android\gradlew.bat -p android --version` reports Gradle 8.14.1, and `libs.versions.toml` still says `agp = "8.13.2"`.
- [ ] The `docs/checklists/phase3-e2e.md` results are filled in. Anything not run is marked untested, never passed.
