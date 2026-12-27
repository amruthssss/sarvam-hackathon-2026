# Phase 3: Android shell implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Connect the tested `:core` rules to a real phone: an accessibility service that reads the screen only during a session, a floating bubble, the spotlight highlight, push-to-talk recording, playback, the backend client and the verification loop. Finish with a hand-checked end-to-end run on an emulator.

**Architecture:**
- **`:app` stays thin.** Android-only code lives in small adapters: the node adapter, the overlays, the recorder, the player and the service.
- **`GuideController` is plain Kotlin** with no Android imports. It runs the `SessionMachine` effects through interfaces ("ports"), so the whole loop is unit-tested on the JVM with fakes, including every Phase 2 carry item.
- **One thread.** The controller and the screen reads run on the service's main thread. Network calls run on one background thread and post their results back.

**Tech stack:** Kotlin 2.2.21, AGP 8.13.2, Gradle 8.14.1 (no toolchain change), Compose BOM 2025.07.00, OkHttp 4.12.0, kotlinx-serialization 1.9.0, JUnit 5.14.5. Test-only: OkHttp MockWebServer 4.12.0.

**Spec:** `docs/superpowers/specs/2026-12-27-nativeguide-hackathon-mvp-design.md` (sections 4, 7.4, 7.5, 7.6, 7.7), contract `shared/contract/step-api.md`, and the Phase 2 report `docs/reports/2026-12-27-phase2-android-core-report.md`, section 6 (items carried to Phase 3).

## Global Constraints

- **Toolchain.**
  - `minSdk 26`, `compileSdk`/`targetSdk 35`, JVM target 17.
  - Gradle 8.14.1 and AGP 8.13.2 stay as committed: no wrapper, AGP or Kotlin change.
- **Dependencies.** The only new ones are `com.squareup.okhttp3:okhttp:4.12.0` (implementation, `:app`) and `com.squareup.okhttp3:mockwebserver:4.12.0` (testImplementation, `:app`). No coroutines, DI, security or camera libraries.
- **No automation.** `performAction(`, `dispatchGesture(` and `performGlobalAction(` appear nowhere under `android/`, and the service config sets `canPerformGestures="false"`.
- **Screen privacy.**
  - The tree is read only while a session is active. When idle, the service subscribes to no events (`eventTypes = 0`).
  - The privacy rules of `SnapshotBuilder` are never bypassed: `:app` never calls `UiNode.text` itself and never reads an editable or password node's text.
  - A deny-listed (banking/UPI) app is never read: only its package name is sent.
- **Logging.** Nothing may log screen text, labels, transcripts, instructions, audio, the demo token or the backend URL. Allowed in `Log` calls: phase names, HTTP status codes, attempt numbers and durations. Every `Log` tag is `"NativeGuide"`.
- **Recording.**
  - Audio is recorded only between two user taps (or a tap and the 30 s cap) inside a session.
  - The WAV stays in memory and is never written to disk.
  - Downloaded speech is written only to `cacheDir/tts/` and deleted when playback ends or the session ends.
- **Network.**
  - Cleartext HTTP only in the debug build.
  - The demo token is kept only in app-private storage, entered in a masked field, never shown again after saving, never logged, and sent only as the `X-Demo-Token` header.
- **Contract and core.** `shared/contract/` is unchanged. `:core` stays free of Android APIs; its only change is `implementation` → `api` for kotlinx-serialization (Task 3.1).
- **Visual design** (spec 7.5).
  - Colours: teal `#0F766E` primary, amber `#F59E0B` spotlight, slate `#0F172A` dim at 55%.
  - Type and touch: body text 18 sp, touch targets at least 56 dp, system font.
  - None of: gradients, purple, emoji.
- **UI chrome** is English in this phase. Localisation is Phase 4.

## Review Focus

1. **Overlay origin offset.** An overlay window can start below the status bar or beside a display cutout, or be rotated. The spotlight must still surround the target exactly, because screen-coordinate bounds are converted by the overlay's own on-screen origin. Pinned in Task 3.4.
2. **Cleartext in release on Android 8.0–8.1.** API 26–27 allow cleartext by default. A release build must refuse `http://` so the demo token never travels unencrypted. Pinned in Task 3.1.
3. **Service killed or turned off mid-session** (OEM battery killers, the user disabling it). Microphone, overlays, timers and temp audio must all stop, and nothing keeps running. Pinned in Tasks 3.6 and 3.7.
4. **Network drop mid-request** (the Wi-Fi switch in T2). The same `step_id` is sent again, so no step is lost or doubled. Pinned in Task 3.2.
5. **Microphone unavailable** (permission denied, or another app holding it). The user must not be stuck in "Listening": the session stops and says the microphone is unavailable. Pinned in Task 3.6.

## Decisions in this plan (need your approval)

- **P3-A. Fake mode shows one real step (backend change, demo mode only, Task 3.8).**
  - **The problem:** today, without a Sarvam key, the backend hears an empty transcript and always answers "All done.", so highlight and verification can never be shown on a phone.
  - **The change:** in fake mode only, the first plan of each session returns one `next_step` on element `e1` ("Tap the highlighted item.", `done_when: screen_changed`), and later plans return `task_done`. Fake transcription returns a fixed demo goal.
  - **Unchanged:** live mode and the contract.
  - **If not approved:** Task 3.8 is skipped, and the on-device loop waits for a live key.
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
- **P3-J. The held recording rides along until it is used.** The WAV from the last listening turn is attached to every request until a response other than `cannot_see` or `user_input` arrives. That response is when the backend has actually heard it (contract note, commit d6b823a). Covers both carry items with no `:core` change.

---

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

### Task 3.2: Backend client

**Files:**
- Create: `android/app/src/main/kotlin/app/nativeguide/net/GuideApi.kt`, `OkHttpGuideApi.kt`. No `android.*` imports, so they are testable on the JVM.
- Test: `android/app/src/test/kotlin/app/nativeguide/net/OkHttpGuideApiTest.kt` (MockWebServer).

**Interfaces:**
- Consumes:
  - `RetryPolicy.classify(Int?)`, `RetryPolicy.delayBeforeAttemptMs(attempt)`, `RetryPolicy.MAX_ATTEMPTS`;
  - `ContractJson`, `StepRequest`, `StepResponse`, `CreateSessionRequest`, `CreateSessionResponse`, `Language`.
- Produces:
  - `sealed interface ApiResult<out T> { data class Ok<T>(val value: T) : ApiResult<T>; data object SessionGone : ApiResult<Nothing>; data class Failed(val httpStatus: Int?) : ApiResult<Nothing> }`
  - `interface GuideApi { fun createSession(language: Language, goalText: String?): ApiResult<String>; fun step(request: StepRequest, wav: ByteArray?): ApiResult<StepResponse> }`. Both are blocking; callers run them off the main thread.
  - `class OkHttpGuideApi(baseUrl: String, demoToken: String, client: OkHttpClient = defaultClient(), sleep: (Long) -> Unit = Thread::sleep) : GuideApi`, with `companion object { fun defaultClient(): OkHttpClient }`, call timeout 35 s.

- [ ] **Step 1: Write the failing tests.**
  - `stepSendsTokenHeaderAndMultipartParts`:
    - the recorded request is `POST /v1/step` with header `X-Demo-Token` equal to the token;
    - the body is multipart with a part `request` (`application/json`) that decodes to the sent `StepRequest`;
    - and a part `audio` (`audio/wav`) whose bytes equal the WAV.
  - `stepOmitsAudioPartWithoutRecording`: no `name="audio"` in the body when `wav == null`.
  - `retriesOn503WithTheSameStepIdThenSucceeds`: responses 503, 503, then 200 with the contract example JSON. Result `Ok`, 3 requests, all with the same `step_id`, and `sleep` called with `[1000, 2000]`.
  - `givesUpAfterThreeAttempts`: 503 ×3 → `Failed(503)`, exactly 3 requests.
  - `droppedConnectionIsRetriedWithTheSameStepId` (Review Focus 4): first response `SocketPolicy.DISCONNECT_AFTER_REQUEST`, then 200 → `Ok`, and both requests carry the same `step_id`.
  - `notFoundIsSessionGoneWithoutRetry`: 404 → `SessionGone`, 1 request.
  - `unauthorizedFailsWithoutRetry`: 401 → `Failed(401)`, 1 request.
  - `malformedSuccessBodyFails`: 200 with `{"x":1}` → `Failed(200)`.
  - `createSessionPostsLanguageWithoutNullGoal`:
    - the body is exactly `{"language":"kn-IN"}`;
    - the result is `Ok("abc")` for the response `{"session_id":"abc"}`;
    - the path is `/v1/sessions`.
  - `resultsNeverContainTheToken`: for every result above, `toString()` does not contain the token.
- [ ] **Step 2:** Run `android\gradlew.bat -p android :app:testDebugUnitTest --tests "app.nativeguide.net.*" --console=plain`. Expected: FAIL (unresolved `OkHttpGuideApi`).
- [ ] **Step 3: Implement.**
  - **Loop:** for each attempt from 1 to `MAX_ATTEMPTS`, sleep `delayBeforeAttemptMs(attempt)` when it is greater than 0, then execute.
  - **Status handling:** an `IOException` counts as status `null`. `classify` the status:
    - `SUCCESS` → decode;
    - `NEW_SESSION` → `SessionGone`;
    - `FATAL` → `Failed(status)`;
    - `RETRY` → next attempt.
  - **Hygiene:** close every response body, and never put the token or a body into an exception message.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): backend client with same-step-id retries`.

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

### Task 3.4: Bubble, caption and spotlight overlays

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/overlay/`: `SpotlightGeometry.kt`, `EdgeSnap.kt`, `BubbleState.kt`, `SpotlightView.kt`, `BubbleView.kt`, `CaptionView.kt`, `OverlayManager.kt`.
- Create: `android/app/src/main/res/values/strings.xml` entries `bubble_listening`, `bubble_thinking`, `bubble_speaking`, `bubble_waiting`, `mic_unavailable`, `connection_problem`.
- Test in `android/app/src/test/kotlin/app/nativeguide/overlay/`: `SpotlightGeometryTest.kt`, `EdgeSnapTest.kt`, `BubbleStateTest.kt`.

**Interfaces:**
- Consumes: `Bounds`, `Phase`.
- Produces:
  - `data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int)`
  - `object SpotlightGeometry`, with:
    - `fun cutout(target: Bounds, originX: Int, originY: Int, marginPx: Int, width: Int, height: Int): IntRect?`
    - `fun pulseEnabled(animatorDurationScale: Float): Boolean`
  - `object EdgeSnap { fun snapX(centerX: Int, screenWidth: Int, bubbleWidth: Int): Int }`
  - `enum class BubbleState { IDLE, LISTENING, THINKING, SPEAKING, WAITING }` and `fun bubbleStateFor(phase: Phase): BubbleState`
  - `interface OverlayPort { fun showBubble(state: BubbleState); fun showInstruction(text: String, prominent: Boolean); fun clearInstruction(); fun highlight(bounds: Bounds); fun clearHighlight(); fun showConnectionProblem(); fun showMicrophoneProblem(); fun removeAll() }`. `OverlayManager(service, onTap: () -> Unit, onLongPress: () -> Unit) : OverlayPort` implements it.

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
  - **`removeAll()`** removes every window and is safe to call twice.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): bubble, caption and spotlight overlays`.

### Task 3.5: Recording and playback

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/audio/`: `PcmBuffer.kt`, `ClipTracker.kt`, `PlaybackWatchdog.kt`, `AndroidRecorder.kt`, `RecordingService.kt`, `AndroidPlayer.kt`.
- Modify: `AndroidManifest.xml`:
  - add `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_MICROPHONE`;
  - add `<service android:name=".audio.RecordingService" android:exported="false" android:foregroundServiceType="microphone"/>`.
- Test in `android/app/src/test/kotlin/app/nativeguide/audio/`: `PcmBufferTest.kt`, `ClipTrackerTest.kt`, `PlaybackWatchdogTest.kt`.

**Interfaces:**
- Consumes: `WavEncoder.wrap`, `WavEncoder.MAX_PCM_BYTES`, `WavEncoder.SAMPLE_RATE`.
- Produces:
  - `class PcmBuffer(private val maxBytes: Int = WavEncoder.MAX_PCM_BYTES) { fun append(chunk: ByteArray, length: Int): Boolean; val isFull: Boolean; fun toByteArray(): ByteArray; fun clear() }`. `append` returns false once full.
  - `class ClipTracker { fun start(): Long; fun isCurrent(id: Long): Boolean; fun invalidate() }`
  - `object PlaybackWatchdog { const val GRACE_MS = 3_000L; const val UNKNOWN_DURATION_MS = 30_000L; fun timeoutMs(durationMs: Int?): Long }`. A non-positive or null duration counts as unknown.
  - `interface RecorderPort { fun start(onCapReached: () -> Unit): Boolean; fun stop(): ByteArray?; fun discard() }`. `stop` returns a WAV, or null when nothing was captured.
  - `interface PlayerPort { fun play(mp3: ByteArray, onEnded: () -> Unit): Int?; fun stop(); fun thinkingTone() }`. `play` returns the duration in ms when known; `onEnded` also fires on error.
  - `AndroidRecorder(context) : RecorderPort` and `AndroidPlayer(context) : PlayerPort`.

- [ ] **Step 1: Write the failing tests.**
  - `PcmBufferTest`:
    - `capsAtTheContractLimit`: appending 1,000,000 bytes in 4,096-byte chunks gives `toByteArray().size == 960_000` and `isFull`.
    - `partialChunkIsTruncated`.
    - `clearEmpties`.
  - `ClipTrackerTest`:
    - `onlyTheLatestClipIsCurrent`: `a = start()`, `b = start()` → `isCurrent(a) == false`, `isCurrent(b) == true`.
    - `invalidateMakesNoneCurrent`.
  - `PlaybackWatchdogTest`: `timeoutMs(4_000) == 7_000`, `timeoutMs(null) == 33_000`, `timeoutMs(0) == 33_000`.
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.audio.*"`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - **`AndroidRecorder`.**
    - `AudioRecord(MIC, 16_000, CHANNEL_IN_MONO, ENCODING_PCM_16BIT, minBuffer × 2)` on a reader thread.
    - `start` returns false when the permission is missing or initialisation or `startRecording` fails.
    - At the cap it calls `onCapReached` on the main thread.
    - On API 29+ it starts `RecordingService` as a foreground service of type microphone, with a silent low-importance notification "NativeGuide is listening", for the recording only, and stops it in `stop` and `discard`.
  - **`AndroidPlayer`.**
    - Writes the MP3 to `cacheDir/tts/<uuid>.mp3` and plays it with `MediaPlayer`, requesting `AUDIOFOCUS_GAIN_TRANSIENT`.
    - It deletes the file and abandons focus on completion, error and `stop`.
    - `thinkingTone()` plays `ToneGenerator(STREAM_MUSIC, 60).startTone(TONE_PROP_BEEP, 150)`.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): push-to-talk recording and speech playback`.

### Task 3.6: Guide controller (the loop, unit-tested with fakes)

**Files:**
- Create in `android/app/src/main/kotlin/app/nativeguide/guide/` (no `android.*` imports): `Ports.kt`, `GuideController.kt`.
- Test: `android/app/src/test/kotlin/app/nativeguide/guide/GuideControllerTest.kt`, with fakes for every port and a manual scheduler and clock.

**Interfaces:**
- Consumes:
  - `SessionMachine`, `SessionState`, `SessionEvent`, `Effect`, `Phase`;
  - `GuideApi`, `ApiResult`, `RecorderPort`, `PlayerPort`, `OverlayPort`, `bubbleStateFor`;
  - `ClipTracker`, `PlaybackWatchdog`, `ScreenRead`, `StepRequest`, `Language`.
- Produces:
  - `interface ScreenPort { fun read(): ScreenRead }`
  - `interface Cancellable { fun cancel() }`
  - `interface Scheduler { fun post(delayMs: Long, task: () -> Unit): Cancellable }`, which runs tasks on the controller thread.
  - `interface Background { fun <T> run(work: () -> T, onResult: (T) -> Unit) }`. `work` runs off-thread and `onResult` runs on the controller thread.
  - `class GuideController(machine, api: () -> GuideApi?, language: () -> Language, screen: ScreenPort, recorder: RecorderPort, player: PlayerPort, overlay: OverlayPort, scheduler: Scheduler, background: Background, clock: () -> Long, ownPackage: String, onActiveChanged: (Boolean) -> Unit)` with:
    - `fun onBubbleTapped()`, `fun onStopRequested()`, `fun onScreenEvent(packageName: String?)`, `fun onServiceStopping()`;
    - `val phase: Phase`.
  - **Constants:**
    - `SETTLE_QUIET_MS = 500L`;
    - `TICK_MS = 1_000L`;
    - `MAX_SESSION_RECREATIONS_PER_STEP = 1`.

**Rules the tests pin.** The machine already filters stale responses; the controller must not undo that.
- **Session id.** `StartNewSession` clears the session id. The next `SendStep` first calls `createSession(language, null)`, then sends the step.
  - `EndSession` clears the session id and cancels every scheduled task (delayed sends, settle timers, ticks, watchdogs). It discards any recording in progress and drops the held WAV.
  - `EndSession` does **not** stop playback, so a final `task_done` or `refused` clip plays out.
- **Snapshots.** `SendStep` reads the screen at send time and keeps that snapshot for exactly that `stepId`. `StepReceived` carries the snapshot recorded for its own `stepId`.
- **Held recording (P3-J).**
  - The second tap's WAV is held.
  - Every `SendStep` attaches the held WAV, whether or not its `withRecording` is set.
  - The held WAV is dropped when a response for the pending step arrives with a status other than `CANNOT_SEE` or `USER_INPUT`, or the request fails, or the session ends.
- **Playback.**
  - `PlayAudio` decodes base64, starts a clip with `ClipTracker`, and arms a watchdog for `PlaybackWatchdog.timeoutMs(duration)`.
  - `onEnded` and the watchdog post `PlaybackEnded` only if that clip is still current.
  - `StopAudio` invalidates the tracker.
- **Session lost.** On `SessionGone`, the controller creates a new session and re-sends the same `stepId`, at most once per step. A second `SessionGone`, or any `Failed`, posts `RequestFailed(stepId)`.
- **Settling.**
  - `onScreenEvent` is ignored when the phase is not `SPEAKING` or `WAITING`, or when `packageName == ownPackage`.
  - Otherwise it (re)starts a 500 ms quiet timer, then reads the screen and posts `ScreenSettled`.
- **Ticks.** While `WAITING`, a `Tick(clock())` is posted every 1 s.
- **Effects.** `Highlight` and `ClearHighlight` map to the overlay. Every transition calls `overlay.showBubble(bubbleStateFor(phase))`. Entering `THINKING` plays `player.thinkingTone()`.
- **Microphone failure.** If `recorder.start` returns false, the controller reduces `StopRequested` and calls `overlay.showMicrophoneProblem()`.
- **Cap.** The recording cap behaves as a second tap.
- **No configuration.** If `api()` returns null, the controller posts `RequestFailed` for the step and shows the connection problem.
- **Active flag.** `onActiveChanged(true)` fires when the phase leaves `IDLE`, and `onActiveChanged(false)` when it returns to `IDLE`.
- **Service stopping.** `onServiceStopping()` reduces `StopRequested`, then calls `overlay.removeAll()` and `recorder.discard()`.

- [ ] **Step 1: Write the failing tests** in `GuideControllerTest`:
  - `firstTapCreatesSessionAndStartsRecording`
  - `secondTapSendsStepWithRecordingAndTheSnapshotReadAtSendTime`
  - `playbackEndedFromAnOlderClipIsIgnored`
  - `finalTaskDoneAudioIsNotCutByEndSession`
  - `stopCutsAudioDiscardsRecordingAndCancelsTheDelayedRetry`
  - `heldRecordingRidesAlongThroughCannotSeeAndUserInputUntilConsumed`
  - `sessionGoneRecreatesTheSessionOncePerStep`
  - `requestFailureShowsConnectionProblem`
  - `waitingTicksEverySecondAndSendsNotDoneAt45s` (`SendStep` with `LastStep(prev, NOT_DONE)` once the clock reaches 45,000 ms)
  - `screenEventsSettleAfter500msQuiet` (events at 0, 200 and 400 ms → exactly one read, at 900 ms)
  - `screenEventsIgnoredWhenIdleOrFromOwnPackage` (zero reads)
  - `noScreenReadWhileIdle`
  - `watchdogEndsSpeakingWhenThePlayerNeverReports`
  - `microphoneFailureStopsAndExplains` (Review Focus 5)
  - `recordingCapActsAsSecondTap`
  - `serviceStoppingStopsEverything` (Review Focus 3: no pending scheduled tasks, overlays removed, recording discarded)
  - `enteringThinkingPlaysTheTone`
  - `activeFlagFollowsIdle`
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "app.nativeguide.guide.*"`. Expected: FAIL.
- [ ] **Step 3: Implement `GuideController`**, a single-threaded executor of `Transition.effects` in list order. `SessionEvent`s raised inside an effect are queued and reduced after the current effect list finishes, never reentrantly.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK.
- [ ] **Step 5: Commit**: `feat(app): guide controller runs the session loop`.

### Task 3.7: Accessibility service wiring

**Files:**
- Create: `android/app/src/main/kotlin/app/nativeguide/service/GuideAccessibilityService.kt`, `ServiceEvents.kt`.
- Create: `android/app/src/main/res/xml/accessibility_service_config.xml`.
- Modify: `AndroidManifest.xml` (the service with `android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`, `exported="true"`, the intent filter, and the meta-data `android.accessibilityservice`) and `strings.xml` (`accessibility_description`, in plain language: "Reads the screen only while you ask NativeGuide for help. Never taps for you.").
- Test: `android/app/src/test/kotlin/app/nativeguide/service/ServiceEventsTest.kt`, `AccessibilityConfigTest.kt`.

**Interfaces:**
- Consumes: `GuideController`, `ScreenReader`, `OverlayManager`, `AndroidRecorder`, `AndroidPlayer`, `SettingsStore`, `OkHttpGuideApi`, `DenyList`.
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
    - build the controller with `Handler(mainLooper)` as the `Scheduler` and one single-thread executor plus a main handler as the `Background`;
    - read `api` from `SettingsStore.load()` at each use, so settings changes apply without a restart;
    - set `serviceInfo.eventTypes = ServiceEvents.typesFor(false)`;
    - register the accessibility-button callback → `onBubbleTapped`;
    - show the bubble.
  - **`onActiveChanged`** updates `serviceInfo.eventTypes`.
  - **`onAccessibilityEvent`** → `controller.onScreenEvent(event.packageName?.toString())`.
  - **`onInterrupt`, `onUnbind` and `onDestroy`** → `controller.onServiceStopping()`, then shut down the executor.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then `scripts/check-android.ps1` → OK, with the no-automation check passing.
- [ ] **Step 5: Commit**: `feat(app): accessibility service connects the guide loop`.

### Task 3.8: Fake-mode demo step (backend; only if P3-A is approved)

**Files:**
- Modify: `backend/src/nativeguide/api/app.py` (`DemoSarvam` only).
- Test: `backend/tests/api/test_app.py`, or the existing fake-mode test file that covers `DemoSarvam`.

**Interfaces:**
- Consumes: the existing `DemoSarvam(FakeSarvam)`, `CANNED_DEMO_REPLY`, and the prompt's step history (`prompt.py`, which lists completed steps only when there are some).
- Produces: `CANNED_DEMO_STEP` (`next_step`, `element_id "e1"`, `action "tap"`, instruction `"Tap the highlighted item."`, `done_when {"kind": "screen_changed", "value": ""}`) and `CANNED_DEMO_GOAL = "Show me how this works"`.

- [ ] **Step 1: Write the failing tests** (API tests through the app created with no Sarvam key, i.e. fake mode):
  - `test_fake_mode_first_spoken_turn_gives_one_highlighted_step`: a session with a WAV and a snapshot containing `e1` → `status == "next_step"`, `element_id == "e1"`, `transcript == CANNED_DEMO_GOAL`, `delivery == "text_only"`.
  - `test_fake_mode_after_the_step_is_done_says_all_done`: the next request with `last_step {id, "done"}` → `task_done`.
  - `test_live_mode_is_unchanged`: the injected-port path never uses the canned replies.
- [ ] **Step 2:** Run `cd backend; uv run pytest tests -q -k fake_mode`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `DemoSarvam.transcribe` returns `CANNED_DEMO_GOAL`.
  - `DemoSarvam.chat` with a schema returns `CANNED_DEMO_STEP` when the prompt shows no completed steps, else `CANNED_DEMO_REPLY`.
- [ ] **Step 4:** Run `pwsh -NoProfile -File scripts/check-backend.ps1`. Expected: `check-backend: OK`, coverage ≥85%.
- [ ] **Step 5: Commit**: `feat(backend): fake mode demonstrates one highlighted step`.

### Task 3.9: End-to-end run on the emulator

**Files:**
- Create: `docs/checklists/phase3-e2e.md`, the written checklist with a result column.
- Modify: none in code, unless the run finds a defect. Defects are fixed test-first in the owning task's files.

- [ ] **Step 1:** Create an API 34 Google APIs x86_64 AVD from the installed system image. Start the backend in fake mode with `scripts/run-backend.ps1`.
- [ ] **Step 2:** Install the debug APK (`android\gradlew.bat -p android :app:installDebug`). On the setup screen enter `http://10.0.2.2:8000`, the token and Kannada. Then allow the microphone.
- [ ] **Step 3:** The tester turns on NativeGuide in Accessibility settings by hand. The app never does this itself.
- [ ] **Step 4: Run the checklist**, recording pass or fail and the observation for each:
  1. Bubble visible over Settings and draggable; it snaps to an edge.
  2. Tap, speak, tap: "Thinking" plus the tone, then the caption shows the instruction.
  3. With P3-A: the spotlight surrounds element `e1` and the dim is 55% slate.
  4. Tapping `e1` yourself completes the step: `last_step done` is sent, then "All done."
  5. Waiting 45 s without acting sends `not_done`.
  6. Long-press stops: highlight, caption and the recording indicator all clear.
  7. With "remove animations" on, the ring does not pulse.
  8. Rotating the emulator: the spotlight stays on target after the next step.
  9. Opening a deny-listed package's screen gives `refused`. To check the deny-list path, use a test app with that package id only if one is available; otherwise mark it untested.
  10. A focused password field gives `user_input`, with the field highlighted and its text never sent. Check on the backend that the request has no field text.
  11. Stopping the backend mid-request shows the connection problem after 3 attempts.
  12. With the microphone permission revoked, tapping shows "Microphone unavailable".
  13. Disabling the service mid-session removes all overlays.
  14. Logcat filtered by `NativeGuide` contains no screen text, token or URL.
- [ ] **Step 5: Commit** the filled checklist: `docs: Phase 3 end-to-end checklist results`.

## Phase exit checks

- [ ] `pwsh -NoProfile -File scripts/check-android.ps1` exits 0 in the working tree. It runs the core and app unit tests, `assembleDebug`, `lintDebug`, the no-automation check and the secret scan.
- [ ] `pwsh -NoProfile -File scripts/check-backend.ps1` exits 0.
- [ ] `pwsh -NoProfile -File scripts/tests/run-guard-tests.ps1` passes.
- [ ] `android\gradlew.bat -p android --version` reports Gradle 8.14.1, and `libs.versions.toml` still says `agp = "8.13.2"`.
- [ ] The `docs/checklists/phase3-e2e.md` results are filled in. Anything not run is marked untested, never passed.
