# Phase 2 report: Android core logic (`:core`)

Date: 2026-12-27
Plan: `docs/superpowers/plans/2026-12-27-phase2-android-core.md` (approved with corrections C1 and C2)
Range: `c0b2325..9f334db` (13 commits, local `main` only)

Status: **Phase 2 is implemented and tested on the JVM. It has not run on a phone yet.** Phase 2 is pure logic with no screen. Phase 3 connects it to the accessibility service, microphone, speaker and overlay.

---

## 1. What was implemented

All of it lives in the pure Kotlin/JVM module `android/core`. There are no Android imports and no new dependencies.

| Task | Component | What it does |
| --- | --- | --- |
| 2.1 | Contract models and JSON | Kotlin types for every request and response in `shared/contract/step-api.md`, with the exact wire names. The tests decode the real contract example files. Malformed bounds are rejected, unknown fields are tolerated and nulls are omitted. |
| 2.2 | Label normalisation | NFC normalisation, whitespace collapse, trimming, and a 300-code-point cap that never splits an emoji or Indic character. Label matching ignores Kannada/Indic joiners (ZWJ and ZWNJ). |
| 2.3 | Screen snapshot builder | Turns an abstract screen tree into the snapshot the backend expects. It returns at most 60 elements and drops invalid bounds. The walk is iterative, with a depth limit and a visit limit. A clickable row takes its first descendant text as its label (D1). See section 4 for the privacy rules. |
| 2.4 | Step verification | Decides whether the user finished the current step (`text_visible`, `element_gone`, `screen_changed`, `toggle_state`). The verdict is done, not done, or keep waiting, with a 45 s timeout. A blank, loading or other-app screen is never taken as proof of success. |
| 2.5 | Guidance state machine | A pure reducer with the phases Idle, Listening, Thinking, Speaking, Waiting, Done and Need-user. It outputs effects such as record, send step, show text, highlight and play audio. There is no resting Verifying phase (D3). Stale or duplicate replies are ignored. |
| 2.6 | Network retry rules | No response, 408 or 5xx means retry (3 attempts, 0/1/2 s delays). 404 means start a new session. Everything else is fatal. |
| 2.7 | WAV packaging | Wraps 16 kHz mono 16-bit recordings in a standard WAV header, capped at 30 s so the backend's audio limit is never exceeded. |

## 2. Files created or modified

**Created: production code** (`android/core/src/main/kotlin/app/nativeguide/core/`)
- `contract/Models.kt`, `contract/ContractJson.kt`
- `text/Labels.kt`
- `screen/UiNode.kt`, `screen/SnapshotBuilder.kt`
- `verify/DoneWhenEvaluator.kt`, `verify/VerificationPolicy.kt`
- `session/SessionMachine.kt`
- `net/RetryPolicy.kt`
- `audio/WavEncoder.kt`

**Created: tests** (`android/core/src/test/kotlin/app/nativeguide/core/`)
- `contract/ModelsTest.kt`
- `text/LabelsTest.kt`
- `screen/FakeNode.kt`, `screen/SnapshotBuilderTest.kt`
- `verify/DoneWhenEvaluatorTest.kt`, `verify/VerificationPolicyTest.kt`
- `session/SessionMachineTest.kt`
- `net/RetryPolicyTest.kt`
- `audio/WavEncoderTest.kt`

**Modified**
- `android/core/build.gradle.kts`: one line, so the tests can find the shared contract examples.
- `docs/superpowers/plans/2026-12-27-phase2-android-core.md`: transition table amended for ruling R9-P2.

**Unchanged:** `shared/` (the contract), `backend/` and `scripts/`. `git diff c0b2325..HEAD` over those paths is empty.

## 3. Tests executed and actual results

All results below come from runs on 2026-12-27 at HEAD `9f334db`.

| Check | Where | Result |
| --- | --- | --- |
| `:core:test --rerun` (forced fresh run) | clean clone of HEAD | **177 tests, 0 failures, 0 errors, 0 skipped** |
| `scripts/check-android.ps1` (core tests, app unit tests, debug build, lint, no-automation check, secret scan) | clean clone of HEAD | **exit 0**. No-automation check OK (33 files). Secret scan OK (108 tracked files). |
| `scripts/check-backend.ps1` | working tree | **exit 0**. 760 passed, 5 deselected, 1 xfailed. Coverage 100% (gate is 85%). Secret scan OK. |
| `scripts/tests/run-guard-tests.ps1` | working tree | **all guard tests passed** |

Tests per class:

| Class | Tests |
| --- | --- |
| DoneWhenEvaluatorTest | 12 |
| LabelsTest | 11 |
| ModelsTest | 14 |
| RetryPolicyTest | 28 |
| SessionMachineTest | 63 |
| SnapshotBuilderTest | 33 |
| VerificationPolicyTest | 11 |
| VersionTest | 1 |
| WavEncoderTest | 4 |

The Android checks ran in a clean clone because of an uncommitted local change in the working tree (see section 7, item 1). The working tree itself currently cannot run the Android build.

**Review process.** Each of the seven tasks had a fresh builder and an independent reviewer.
- Tasks 2.3, 2.4 and 2.5 each needed one fix round, and each fix had a scoped re-review.
- A final whole-branch review on the most capable model found **0 Critical, 2 Important and 7 Minor** issues.
- Both Important issues were fixed in one fix wave, and the scoped re-review of that wave was clean.

## 4. What works, verified by tests

**Screen privacy (corrections C1 and C2)**
- **Every visible password field is detected, focused or not.** Its text is never read, and nothing under it is visited.
  - The contract fields `has_focused_password` and `focused_password_bounds` keep their exact meaning.
  - "Any password field visible" is a phone-only flag. It is never sent.
- **Editable fields:** the typed text is never read. Nothing under an editable node is visited. The label comes only from the hint or description, and a description equal to the typed text is not used.
- **How the tests prove "never read":** the test tree makes any read of protected text fail the test outright.
- A secure (protected) window sends no title and no text.
- `:core` contains no logging, so nothing typed can reach a log.

**Robustness**
- **Invalid bounds:** zero-size or inverted bounds are dropped, so one bad view can't get the whole request rejected.
- **Very large or deep screens:** a 10,000-deep or 20,000-node tree returns at most 60 elements without crashing. A `complete` flag reports when a read was cut short.
- **Long labels:** labels are capped at 300 characters without breaking emoji or Indic characters.

**Stale-reply protection**
- A reply is acted on only while the app is Thinking and only if it matches the step id the app is waiting for.
- A late, duplicate, post-Stop or superseded reply produces no speech, no text and no highlight. Failed-request events follow the same rule.

**Verification**
- Joiner, no-break-space and line-break differences still match.
- A blank, loading, other-app or secure screen never counts as "done".
- Toggle states match regardless of case and surrounding spaces (R10-P2).

**State machine**
- **Retries:** "cannot see the screen" is retried up to 3 times, 1.5 s apart. Each retry re-sends the previous step result and recording, so the spoken goal isn't lost.
- **Fresh start:** tapping after Stop or after a finished task starts a fresh session (R9-P2).

**Contract:** all models decode the real contract example files and round-trip unchanged.

**No automation:** the repo guard confirms there are no tap, gesture or global-action calls anywhere under `android/`.

## 5. What remains untested or not built

- **Nothing in Phase 2 has run on a real phone.** There is no accessibility service, overlay, microphone or speaker yet; those are Phase 3.
- **Real Android screens are untested.** No real Android view tree has been read: every screen test uses a fake tree. How Settings toggle rows, WebViews, Compose screens and system dialogs actually appear is still unverified.
- **No live Sarvam call.** No real Sarvam request has been made in any phase. Live tests are skipped without a key, by design.
- **Only three languages are tested** (Kannada, Hindi, English). The other eight are present but not tested.

## 6. Known limitations and deferred items

**Deferred minors.** None of these changes behaviour a user would notice today.
1. Contract example files aren't declared as Gradle test inputs, so an examples-only edit can leave the tests marked up to date.
2. Some wire names (`focused_password_bounds`, `last_step`, `goal_text`, `session_id` in explain and create) aren't pinned by an encode test. The final reviewer checked them by hand and they are correct.
3. The bad-bounds test lacks a fractional-number case.
4. Label matching lacks composition-only and no-break-space-only assertions.
5. Unpaired surrogate characters pass through normalisation unchanged.
6. An unlabelled full-screen clickable container takes the first screen text as its label. To be checked on a device.
7. The depth guard in the label search is redundant, and some screen-builder tests are missing.
8. The depth and visit limits still fetch whole child lists. The Phase 3 adapter should load children lazily.
9. `element_gone` trusts a capped or incomplete read. An element pushed past the 60-element cap looks "gone"; the planner then re-plans.
10. Toggle matching with duplicate labels is a known limit, and joiner parity is tested in one direction only.
11. Some state-machine tests are weak, and there is a little duplication.
12. The WAV size cap is written as a literal rather than computed.
13. The `complete` flag stays true when a password field sits inside an editable field's subtree, because C2 forbids looking inside. Rare.
14. `:core` exposes JSON types but declares the serialization library as internal. Phase 3 will see this at compile time; the fix is a one-word build change.
15. The plan text for Task 2.4 still describes toggle matching as exact. The code follows R10-P2.

The earlier deferred minor "toggle_state compares state exactly" was **fixed** by R10-P2.

**Carried to Phase 3.** These are design inputs for the device layer.
- **Screen reading**
  - Custom OTP widgets that show digits in non-editable views need a device-side deny rule.
  - Load children lazily.
  - Compute "description equals typed text", and map password input types.
  - Check on a device how Settings toggle rows appear (row versus child switch).
  - Decide which package name system surfaces (permission dialogs, notification shade) report.
  - Screen reads must run on the state machine's thread, or carry the step they belong to so stale reads can be dropped.
- **Playback and session**
  - Forward "playback ended" only for the latest clip.
  - Ending a session must not cut off the final spoken message.
  - Ending a session cancels any delayed step request, and stops and discards any recording in progress.
  - Add a playback watchdog so a missing "playback ended" can't leave the app stuck in Speaking.
  - The snapshot used for verification must be the one sent with that step id.
- **Recording**
  - Keep the recording until a reply other than "cannot see" arrives.
  - A `user_input` reply also drops a first spoken goal; carry the recording across it.
  - The recorder must produce 16 kHz mono 16-bit PCM.
- **Network:** limit session re-creation on 404 to once per step, since a wrong address also returns 404.

**Phase 1 limits that still apply**
- The Hindi "है" rule can over-block some password or OTP goals.
- Spelled-out or look-alike characters are not caught.
- A hostile on-screen label could be spoken.
- Untested languages may exceed the time budget.
- Typed goals are not checked.

## 7. Blockers and decisions that need your approval

1. **An uncommitted local change breaks the Android build in the working tree.**
   - **What changed:** `android/gradle/wrapper/gradle-wrapper.properties` was changed at 19:43 today from Gradle 8.14.1 to 9.7.1. Neither I nor any subagent made this change; it looks like an IDE upgrade prompt.
   - **Effect:** the Android plugin version in use (8.13.2) doesn't run on Gradle 9.7.1, so `android\gradlew.bat` fails in this checkout. I left the file as it is.
   - **Your choice:** revert it to keep the tested toolchain (recommended), or approve a toolchain upgrade as a separate, reviewed change.
2. **Rulings R9-P2 and R10-P2** changed behaviour after the final review (section 8). Both are phone-side only and easy to reverse. Please confirm them.
3. **Recommended contract clarification (documentation only).**
   - **The gap:** the contract doesn't say that `cannot_see`, `user_input` and `refused` replies don't consume the step result or the recorded audio. The backend already behaves this way and the phone now relies on it.
   - **Proposal:** a one-paragraph note in `step-api.md`. I made no contract change; it needs your approval.
4. **Phase 3** (device layer: accessibility service, overlay, recorder, player, network client) needs its own plan. I haven't started it.

## 8. Rulings made during Phase 2

These are in the order they were made. Each shows what it costs if it's wrong.

- **Setup:** work on local `main`, with no branch, per your standing instruction. Cost if wrong: the commits can be moved to a branch later.
- **R1-P2:** a phone-side `ScreenRead.complete` flag, false when a depth or visit limit cut the walk short. "No password visible" means nothing unless the read was complete, and Phase 3 allows the screenshot fallback only when the read is complete and no password field is visible. Cost if wrong: one more field for Phase 3 to read.
- **R2-P2:** a secure window also sends no title. Cost if wrong: none.
- **R3-P2:** each node's children are fetched at most once per build. Cost if wrong: none.
- **R4-P2:** `element_gone` counts as done only for a non-empty read of the same app, and `toggle_state` only for the same app. Cost if wrong: a genuine element_gone that also switches app is reported not done, and the planner re-plans.
- **R5-P2:** a blank `done_when` value or a blank toggle target never counts as done. Cost if wrong: such steps time out after 45 s.
- **R6-P2:** `screen_changed` counts as done only for a non-empty read. Cost if wrong: a real change to a screen with nothing readable waits 45 s, then re-plans.
- **R7-P2:** for state fields the plan table leaves open, entering Listening starts fresh, and Need-user and Done clear the active step. Cost if wrong: internal state only, with no change to what the app does.
- **R8-P2:** a "cannot see" retry re-sends the previous step result and recording. Phone-side only, no contract change. Cost if wrong: a re-sent recording is transcribed once the screen loads, which is the intended behaviour.
- **R9-P2:** tapping from Idle starts a new session, as tapping from Done does; Need-user keeps its session. Idle is reached only at first launch or after Stop, and Stop ends the session. Without this, a new goal after Stop could go to the old session. Cost if wrong: one extra session request per goal after Stop.
- **R10-P2:** toggle states are compared ignoring case and surrounding spaces, so a planner writing "On" doesn't leave a correctly flipped switch stuck for 45 s. Cost if wrong: none plausible.

## 9. How to run and demonstrate Phase 2

Run these from the repo root on Windows, with JDK 17 and the Android SDK installed. The working tree first needs the committed Gradle wrapper; see section 7, item 1.

```powershell
# 1. Core logic tests (fresh run) and per-class counts
android\gradlew.bat -p android :core:test --rerun --console=plain
start android\core\build\reports\tests\test\index.html

# 2. Full Android gate: tests, debug build, lint, no-automation check, secret scan
pwsh -NoProfile -File scripts/check-android.ps1

# 3. Backend still green; the contract is unchanged
pwsh -NoProfile -File scripts/check-backend.ps1

# 4. Repository guard tests
pwsh -NoProfile -File scripts/tests/run-guard-tests.ps1
```

**Expected results**
- Step 1: 177 tests, 0 failures.
- Steps 2 and 3: each prints `OK` and exits 0.
- Step 4: prints `all guard tests passed`.

**What to show:** Phase 2 has no screen. The demo is the test report: privacy tests showing protected text is never read, stale-reply tests, and verification tests in Kannada, Hindi and English. The first on-device demo comes in Phase 3.

This report contains no credentials, tokens or security configuration values. This is a hackathon prototype, not production software.
