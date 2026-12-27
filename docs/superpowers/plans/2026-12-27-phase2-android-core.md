# Phase 2: Android core implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the pure-Kotlin `:core` module: contract models, screen reading rules, step verification, the phone-side guidance state machine, network retry rules and WAV packaging, all unit-tested on the JVM, with no device needed.

**Architecture:** `android/core` is a Kotlin/JVM library with no Android dependency. The app module (Phase 3) adapts Android types to `core` interfaces (`UiNode`) and executes the effects the state machine emits. Every rule that decides *what* the phone does lives here. Every Android call that *does* it lives in `:app` later.

**Tech Stack:** Kotlin 2.2.21 (JVM 17 target), kotlinx-serialization-json 1.9.0, JUnit 5.14.5 (Jupiter, params), Gradle 8.14.1 wrapper. All are already in `android/gradle/libs.versions.toml`.

**Spec:** `docs/superpowers/specs/2026-12-27-nativeguide-hackathon-mvp-design.md` (sections 7.1, 7.4, 7.6, 7.7). The API shapes come from `shared/contract/step-api.md`, which is the single source and overrides the spec's summary.

## Global Constraints

- Package root `app.nativeguide.core`. Sources go in `android/core/src/main/kotlin/app/nativeguide/core/`, tests in `android/core/src/test/kotlin/app/nativeguide/core/`.
- `:core` is pure Kotlin/JVM. No `android.*` or `androidx.*` imports. JDK classes that also exist on Android API 26 are allowed (e.g. `java.text.Normalizer`, `java.nio.ByteBuffer`).
- No new dependencies beyond the version catalog: kotlinx-serialization-json and the JUnit BOM.
- **No automation, anywhere under `android/`, not even in comments or test names:** the strings `performAction(`, `dispatchGesture(` and `performGlobalAction(` must not appear (`scripts/no-automation-check.ps1` fails on them). The app never taps for the user.
- The phone never sends password-field content, text typed into editable fields (including text held by their descendant nodes), or any text from a secure window. `:core` never reads a password node's or an editable node's `text`, and contains no logging.
- The contract (`shared/contract/step-api.md`) is not changed in this phase. A conflict with it stops the work and is reported to the user.
- Wire names are exactly the contract's snake_case names (`package`, `has_focused_password`, `step_id`, `audio_mp3_b64`, `delivery`, ...). Enum values are exactly the contract's strings.
- Element limits from the contract:
  - at most 60 elements;
  - a label is at most 300 characters, counted as Unicode code points (the backend counts Python `str` length);
  - bounds are `[left, top, right, bottom]` integers with `left < right` and `top < bottom`.
- Labels follow backend R19/R31:
  - whitespace runs collapse to one space, then trimmed;
  - NFC-normalised;
  - comparisons ignore U+200C and U+200D.
- The guidance timing values come from spec 7.4:
  - 500 ms quiet period (Phase 3 uses it);
  - 45 s wait before `not_done`;
  - up to 3 network attempts re-sending the same `step_id`.
- Audio format comes from the contract: WAV, 16 kHz, mono, 16-bit PCM, at most 30 s, which is 960,044 bytes including the 44-byte header.
- Test command for one task: `android\gradlew.bat -p android :core:test --console=plain` (from repo root). The phase gate is `pwsh -NoProfile -File scripts/check-android.ps1`, which must exit 0.
- Test-first for every unit. Each task ends with a commit on local `main`. Never push, branch or add a remote.

## Review Focus

1. **Nodes with zero-size or inverted bounds** (collapsed views, off-screen rows): these must be dropped, never sent. One bad element makes the backend reject the whole request with 422, and the user gets no guidance. Pinned in Task 2.3.
2. **Labels longer than 300 characters** (long chat messages, article text, emoji, Indic): truncate to 300 code points without splitting a surrogate pair, so the request is never rejected. Pinned in Task 2.2.
3. **Pathological trees** (WebViews and long lists: a 10,000-deep chain, 20,000 nodes): no `StackOverflowError`, bounded work, and at most 60 elements returned. Pinned in Task 2.3.
4. **Late or duplicate responses** (a reply for an earlier `step_id` arriving after Stop, after a `cannot_see` retry, or after a new step started): ignore it rather than speak or highlight a stale step. Pinned in Task 2.5.
5. **Label spelling differences between the planner's `done_when` value and the live screen:** Kannada ZWNJ present or absent, a no-break space, a line break inside a label. These must still count as a match, or the user is stuck on a step they already completed. Pinned in Task 2.4.

## Decisions in this plan (approved 2026-12-27, with corrections C1 and C2)

- **C1 (user correction): every visible password field.** Every visible password-type node is detected, not only a focused one. Its content is never read, and its whole subtree is skipped.
  - Contract compatibility: the contract only carries `has_focused_password` and `focused_password_bounds`, and they keep their exact meaning.
  - "Some password field is visible" is returned to the phone as `ScreenRead.passwordFieldVisible`. It is never serialized and never sent. Phase 3 uses it, for example to block the screenshot fallback (spec 7.4).
- **C2 (user correction): editable fields include their descendants.** An editable node's typed content must never enter a snapshot, a label, a log or a backend request:
  - its subtree is never descended into;
  - its own `text` getter is never read;
  - a content description equal to the typed text is not used.
  - `:core` contains no logging at all.
- **D1: clickable parent label.** The spec says to "merge a clickable parent's child labels". This plan uses the **first** non-blank descendant text, in reading order, as the parent's label. The remaining descendant texts stay as separate `text` elements. Reason: the backend guard requires every quoted label to equal one element label exactly. A merged "Display Dark theme, font size" would make the planner's "⟦Display⟧" fail the guard on every Settings row. The contract example already shows `"label": "Display"` for such a row.
- **D2: editable fields.** An editable field's label is its hint or content description, **never** its typed text. Reason: OTP boxes are often ordinary (non-password) editable fields, and the anti-goals forbid reading or sending OTP fields. This also keeps chat drafts and search text private.
- **D3: no resting `VERIFYING` phase.** The phone-side machine has no resting `VERIFYING` phase. Verification is an instant decision taken on a screen event while `WAITING` (or `SPEAKING`), so the bubble only ever shows Listening, Thinking, Speaking or Waiting (spec 7.4).

---

### Task 2.1: Contract models and JSON

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/contract/Models.kt`
- Create: `android/core/src/main/kotlin/app/nativeguide/core/contract/ContractJson.kt`
- Modify: `android/core/build.gradle.kts`. Add `systemProperty("contract.dir", rootDir.resolve("../shared/contract").absolutePath)` inside `tasks.test { }`, so the tests read the real contract examples.
- Test: `android/core/src/test/kotlin/app/nativeguide/core/contract/ModelsTest.kt`

**Interfaces:**
- Produces (all `@Serializable`, each property `@SerialName` = the contract's snake_case name):
  - `enum class Language(val code: String, val tested: Boolean)`. Values: `KN("kn-IN", true)`, `HI("hi-IN", true)`, `EN("en-IN", true)`, `BN("bn-IN", false)`, `GU("gu-IN", false)`, `ML("ml-IN", false)`, `MR("mr-IN", false)`, `OD("od-IN", false)`, `PA("pa-IN", false)`, `TA("ta-IN", false)`, `TE("te-IN", false)`. Each is serialized as its `code`.
  - `data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)`.
    - `init` requires `left < right && top < bottom`.
    - Serialized by `BoundsSerializer` as a 4-int JSON array. Decoding anything else (wrong length, non-int, inverted) throws `SerializationException`.
  - `data class UiElement(val id: String, val role: String, val label: String, val state: String? = null, val bounds: Bounds, val clickable: Boolean)`
  - `data class ScreenSnapshot(val packageName: String /*"package"*/, val title: String? = null, val hasFocusedPassword: Boolean = false, val focusedPasswordBounds: Bounds? = null, val elements: List<UiElement>)`. `init` requires `elements.size <= MAX_ELEMENTS` (`const val MAX_ELEMENTS = 60`) and `!hasFocusedPassword || focusedPasswordBounds != null`.
  - Enums, serialized as the lowercase contract strings:
    - `enum class StepResult { DONE, NOT_DONE, SKIPPED }`, and `data class LastStep(val id: String, val result: StepResult)`;
    - `enum class DoneWhenKind { TEXT_VISIBLE, ELEMENT_GONE, SCREEN_CHANGED, TOGGLE_STATE }`, and `data class DoneWhen(val kind: DoneWhenKind, val value: String = "")`;
    - `enum class StepStatus { NEXT_STEP, TASK_DONE, NEED_USER, USER_INPUT, CANNOT_SEE, REFUSED }`;
    - `enum class Delivery { SPOKEN, TEXT_ONLY }`.
  - `data class StepRequest(val sessionId: String, val stepId: String, val language: Language, val screen: ScreenSnapshot, val lastStep: LastStep? = null)`
  - `data class StepResponse(...)`:
    - fields: `val status: StepStatus, val stepId: String, val elementId: String? = null, val bounds: Bounds? = null, val instruction: String, val doneWhen: DoneWhen? = null, val audioMp3B64: String? = null, val delivery: Delivery = Delivery.TEXT_ONLY, val transcript: String? = null`;
    - `val playable: Boolean get() = delivery == Delivery.SPOKEN && audioMp3B64 != null`.
  - `data class CreateSessionRequest(val language: Language, val goalText: String? = null)`, `data class CreateSessionResponse(val sessionId: String)`
  - `data class ExplainRequest(val sessionId: String, val language: Language, val screen: ScreenSnapshot)`, `data class ExplainResponse(val text: String, val audioMp3B64: String? = null, val delivery: Delivery = Delivery.TEXT_ONLY)`
  - `data class HealthResponse(val status: String, val sarvam: String)`, `data class ErrorBody(val error: String)`
  - `val ContractJson: Json`, configured with `ignoreUnknownKeys = true`, `explicitNulls = false` and `encodeDefaults = true`. Unknown fields are tolerated, nulls are omitted, and `has_focused_password` is always sent.

- [ ] **Step 1: Write the failing tests** in `ModelsTest.kt`:
  - `decodesContractStepRequestExample`: read `File(System.getProperty("contract.dir"), "examples/step-request.json")`, decode it to `StepRequest`, then assert `language == Language.KN`, `screen.packageName == "com.android.settings"`, `screen.elements[1].label == "Display"`, `screen.elements[1].bounds == Bounds(0, 450, 1080, 600)` and `lastStep == null`.
  - `decodesContractStepResponseExample`: decode `examples/step-response.json`. Assert `status == StepStatus.NEXT_STEP`, `doneWhen == DoneWhen(DoneWhenKind.TEXT_VISIBLE, "Font size")`, `delivery == Delivery.SPOKEN` and `playable`.
  - `roundTripsEveryModel`: for one fully populated instance of each model, `decode(encode(x)) == x`.
  - `encodesWireNames`: the encoded `StepRequest` JSON contains `"package"`, `"has_focused_password":false`, `"step_id"` and `"language":"kn-IN"`, and contains no `"null"` values.
  - `missingNullableFieldsDecodeAsNull`: `{"status":"task_done","step_id":"s","instruction":"ok"}` decodes, with `bounds == null` and `delivery == Delivery.TEXT_ONLY`. Separately, `"delivery":"text_only"` with no audio decodes, and `playable == false`.
  - `unknownFieldsAreIgnored`: a response with an extra `"future":1` field decodes.
  - `rejectsBadBounds` (parameterized): `[0,0,0,10]`, `[10,0,5,10]`, `[1,2,3]` and `["a",1,2,3]` each throw `SerializationException` when decoded inside a `UiElement`.
  - `snapshotInvariants`: 61 elements throws `IllegalArgumentException`, and `hasFocusedPassword = true` with null bounds throws `IllegalArgumentException`.
  - `languageCodes`: all 11 codes are as listed, and exactly `KN`, `HI` and `EN` are `tested`.
- [ ] **Step 2: Run** `android\gradlew.bat -p android :core:test --console=plain`. Expected: compilation FAIL (unresolved `StepRequest`, etc.).
- [ ] **Step 3: Implement** the models and `ContractJson` with the signatures above. `BoundsSerializer` uses `ListSerializer(Int.serializer())` and wraps the `require` failure in `SerializationException`.
- [ ] **Step 4: Run** the same command. Expected: PASS (all `ModelsTest` plus the existing `VersionTest`).
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): contract models and JSON matching step-api.md"`

### Task 2.2: Label normalisation and matching

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/text/Labels.kt`
- Test: `android/core/src/test/kotlin/app/nativeguide/core/text/LabelsTest.kt`

**Interfaces:**
- Produces `object Labels` with:
  - `const val MAX_LABEL_CODE_POINTS = 300`
  - `fun normalise(raw: String?): String`. Steps: NFC (`java.text.Normalizer`), every run of `Char.isWhitespace()` characters becomes one space, trim, then truncate to 300 code points. Null or blank input gives `""`.
  - `fun matches(a: String, b: String): Boolean`: `normalise` both, remove U+200C and U+200D from both, then compare for equality.

- [ ] **Step 1: Write the failing tests:**
  - `collapsesWhitespace`: `normalise("  Network\n&\u00A0internet \t") == "Network & internet"`.
  - `appliesNfc`: `normalise("e\u0301") == "\u00E9"`.
  - `nullAndBlank`: `normalise(null) == ""` and `normalise(" \n ") == ""`.
  - `truncatesTo300CodePoints`: `normalise("a".repeat(400)).length == 300`. A string of 299 `a` followed by `"😀😀"` gives exactly 300 code points, ends with one complete `😀`, and `Character.isHighSurrogate(result.last())` is false.
  - `truncatesIndic`: a 400-code-point Kannada string gives `codePointCount == 300`.
  - `matchesIgnoringJoiners`: `matches("ಪಾಸ್\u200Cವರ್ಡ್", "ಪಾಸ್ವರ್ಡ್")` and `matches("Font\nsize", "Font size")` are true; `matches("Display", "Displays")` is false.
- [ ] **Step 2: Run** the core test command. Expected: FAIL (unresolved `Labels`).
- [ ] **Step 3: Implement** `Labels`. Truncate with `offsetByCodePoints`.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): label normalisation and joiner-blind matching"`

### Task 2.3: Screen snapshot builder

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/screen/UiNode.kt`
- Create: `android/core/src/main/kotlin/app/nativeguide/core/screen/SnapshotBuilder.kt`
- Test: `android/core/src/test/kotlin/app/nativeguide/core/screen/SnapshotBuilderTest.kt`, plus a test-only `FakeNode` implementing `UiNode` in the same test folder.

**Interfaces:**
- Consumes: `ScreenSnapshot`, `UiElement`, `Bounds`, `MAX_ELEMENTS` (Task 2.1) and `Labels.normalise` (Task 2.2).
- Produces:
  - `data class RawRect(val left: Int, val top: Int, val right: Int, val bottom: Int) { fun toBoundsOrNull(): Bounds? }`, which returns null unless `left < right && top < bottom`.
  - `interface UiNode` with `val text: String?`, `val contentDescription: String?`, `val hintText: String?`, `val isPassword: Boolean`, `val isVisibleToUser: Boolean`, `val isClickable: Boolean`, `val isCheckable: Boolean`, `val isChecked: Boolean`, `val isSelected: Boolean`, `val isEditable: Boolean`, `val isFocused: Boolean`, `val isCollectionItem: Boolean`, `val contentDescriptionIsTypedText: Boolean`, `val rect: RawRect` and `fun children(): List<UiNode>`.
  - `data class ScreenRead(val snapshot: ScreenSnapshot, val passwordFieldVisible: Boolean)`. `passwordFieldVisible` is phone-side only and never serialized (C1).
  - `object SnapshotBuilder` with `const val MAX_DEPTH = 64`, `const val MAX_VISITED = 5000`, and `fun build(root: UiNode?, packageName: String, title: String?, secureWindow: Boolean = false): ScreenRead`.
  - `UiNode.isPassword` is documented as "any password-type field". Phase 3's adapter maps Android's password flag and password input types onto it.

Rules (binding):
- **Traversal.** Walk iteratively, not recursively. Stop descending beyond `MAX_DEPTH` and stop entirely after `MAX_VISITED` nodes.
- **Skipped nodes.** Skip a node, and its whole subtree, when it is invisible.
- **Password nodes (C1).** Every visible password node sets `passwordFieldVisible = true`. The node itself and its whole subtree are skipped: never emitted, never used as a label source, and the `text` of the node and of every node in its subtree is never read.
- **Editable nodes (C2).**
  - An editable node is emitted, but its subtree is never descended into. Its children are not visited, so they are not emitted and are not label sources.
  - Its `text` is never read.
- **What becomes an element.** A node becomes an element when it is clickable, checkable or editable, or when it is a non-blank text node. Labels are always `Labels.normalise(...)`:
  - **Ordinary node:** label = `text`, else `contentDescription`.
  - **Editable node:** label = `hintText`. If that is blank, label = `contentDescription`, used only when it is not the field's typed content. The builder cannot compare against `text` without reading it, so `UiNode` provides `val contentDescriptionIsTypedText: Boolean` (Phase 3 computes it on the device side, never in `:core`). Otherwise the label is `""` (D2, C2).
  - **Clickable or checkable node with a blank own label:** it takes the first non-blank label among its visible, non-password, non-editable, non-interactive descendants, in reading order. The search never enters a password or editable subtree. That descendant is consumed and not emitted (D1). Other descendants are processed normally.
- **Role.**
  - `edit` if editable;
  - else `switch` if checkable;
  - else `list_item` if clickable and a collection item;
  - else `button` if clickable;
  - else `text`.
- **State.** `"on"` or `"off"` when checkable; else `"selected"` when selected; else null. `clickable` is the node's `isClickable`.
- **Bounds.** Drop any node whose `rect.toBoundsOrNull()` is null.
- **Ordering and ids.** Sort by `(top, left)`; ties keep traversal order. Take the first 60, then assign ids `e1..eN`.
- **Focused password (unchanged contract fields).** The first visible password node with `isFocused` and valid bounds sets `hasFocusedPassword = true` and `focusedPasswordBounds`. A focused password node with invalid bounds leaves both unset; its text is still never read, and `passwordFieldVisible` is still true.
- **Empty snapshot.** When `root == null` or `secureWindow`, the result is `elements = emptyList()`, `hasFocusedPassword = false` and `passwordFieldVisible = false`. Nothing is read.
- `title` goes through `Labels.normalise` and is null if blank.

- [ ] **Step 1: Write the failing tests** using small `FakeNode` trees:
  - `settingsRowsUseTitleAsLabel`: a clickable collection item with children "Display" and "Dark theme, font size" gives an element `list_item` labelled "Display" and a `text` element "Dark theme, font size". There is no element labelled "Display Dark theme, font size".
  - **Read canary:** `FakeNode` takes `forbidTextRead: Boolean`. With it set, reading `text` throws `AssertionError("text read")`. Every password and editable node in the tests below uses `forbidTextRead = true`, and so does every node inside their subtrees, so any read fails the test.
  - `passwordNodeNeverAppears`: a clickable parent with a password child whose text is "hunter2" gives no element and no label containing "hunter2". The same holds when the password node is the parent's only child.
  - `unfocusedPasswordDetected` (C1): an unfocused visible password field gives `passwordFieldVisible == true`, `hasFocusedPassword == false`, and no element from it. An invisible password field gives `passwordFieldVisible == false`.
  - `passwordSubtreeSkipped` (C1): a password node with a child text node "hunter2" gives no element and no label containing it, and the canary does not fire.
  - `focusedPasswordReportsBoundsOnly`: a focused password node gives `hasFocusedPassword == true`, the right bounds and `passwordFieldVisible == true`. No element carries its text.
  - `focusedPasswordWithInvalidBounds`: gives `hasFocusedPassword == false` and `passwordFieldVisible == true`.
  - `editableUsesHintNeverTypedText`: an editable node with text "4821" and hint "Enter OTP" gives label "Enter OTP" and role `edit`. No label contains "4821", and the canary does not fire.
  - `editableSubtreeSkipped` (C2): an editable node whose child text node holds "draft message 4821" gives one `edit` element with the hint as its label. No element or label contains "draft" or "4821". The child's `children()` is never called (counted).
  - `editableContentDescriptionThatIsTypedTextIgnored` (C2): an editable with a blank hint, contentDescription "4821" and `contentDescriptionIsTypedText = true` gives label "". With `contentDescriptionIsTypedText = false` and contentDescription "Search", it gives label "Search".
  - `clickableRowNeverBorrowsFromEditableOrPassword` (C1, C2): a clickable row with no own label whose children are [an editable holding typed text, a password node, a text node "Wi-Fi name"] gets the label "Wi-Fi name".
  - `serializedSnapshotHasNoSecrets`: encode the snapshot from a tree containing every secret above with `ContractJson`. The JSON contains none of "hunter2", "4821" or "draft", and has no `passwordFieldVisible` key.
  - `invisibleSubtreeSkipped`: an invisible parent hides its visible clickable child.
  - `invalidBoundsDropped` (Review Focus 1): nodes with rects `(0,0,0,10)`, `(10,0,5,10)` and `(0,10,10,10)` are not emitted. Building the snapshot does not throw, and the result re-encodes with `ContractJson`.
  - `readingOrderIds`: three nodes at tops 300, 100 and 100 (lefts 0, 500, 0) get ids `e1` (100,0), `e2` (100,500) and `e3` (300,0).
  - `capsAt60`: 100 clickable nodes give exactly 60 elements, which are the top-most 60.
  - `deepChainNoStackOverflow` (Review Focus 3): a 10,000-deep single-child chain with a clickable leaf returns without throwing.
  - `hugeTreeBounded` (Review Focus 3): a root with 20,000 clickable children returns at most 60 elements and visits at most `MAX_VISITED` nodes (counted through `FakeNode.children()` calls).
  - `checkableState`: a checked switch gives role `switch` and state "on"; an unchecked one gives "off"; a selected tab gives "selected".
  - `secureWindowSendsNothing` and `nullRootSendsNothing`: both give empty elements and `hasFocusedPassword == false`.
  - `unlabelledIconButtonKept`: a clickable node with no text or descendant label is emitted with label "" and role `button`.
- [ ] **Step 2: Run** the core test command. Expected: FAIL (unresolved `SnapshotBuilder`).
- [ ] **Step 3: Implement** `UiNode`, `RawRect` and `SnapshotBuilder` per the rules above. Use an explicit stack of `(node, depth)`.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): screen snapshot builder that never reads secrets"`

### Task 2.4: Step verification

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/verify/DoneWhenEvaluator.kt`
- Create: `android/core/src/main/kotlin/app/nativeguide/core/verify/VerificationPolicy.kt`
- Test: `android/core/src/test/kotlin/app/nativeguide/core/verify/DoneWhenEvaluatorTest.kt` and `VerificationPolicyTest.kt`

**Interfaces:**
- Consumes: `ScreenSnapshot`, `DoneWhen`, `DoneWhenKind` (Task 2.1) and `Labels.matches` (Task 2.2).
- Produces:
  - `object DoneWhenEvaluator` with:
    - `fun signature(s: ScreenSnapshot): String`: package, title, and each element's `role` and `label` in order. Bounds and state are excluded.
    - `fun isDone(doneWhen: DoneWhen, stepSnapshot: ScreenSnapshot, targetElementId: String?, current: ScreenSnapshot): Boolean`
  - `enum class Verdict { DONE, NOT_DONE, KEEP_WAITING }`
  - `object VerificationPolicy` with `const val WAIT_LIMIT_MS = 45_000L` and `fun verdict(doneWhen: DoneWhen?, stepSnapshot: ScreenSnapshot, targetElementId: String?, current: ScreenSnapshot, elapsedMs: Long): Verdict`

Rules:
- **`TEXT_VISIBLE`:** some element in `current` has a label that `Labels.matches(value)`.
- **`ELEMENT_GONE`:** no such element in `current`.
- **`SCREEN_CHANGED`:** `signature(current) != signature(stepSnapshot)`.
- **`TOGGLE_STATE`:** find the target's label in `stepSnapshot` by `targetElementId`. Then some element in `current` matches that label and has `state == value`. A missing target gives false.
- **`verdict`:**
  - A null `doneWhen` is treated as `SCREEN_CHANGED`.
  - If done, the verdict is `DONE`.
  - Else, if the package changed and the kind is not `SCREEN_CHANGED`, it is `NOT_DONE` (an unexpected app switch).
  - Else, if `elapsedMs >= WAIT_LIMIT_MS`, it is `NOT_DONE`.
  - Else it is `KEEP_WAITING`.

- [ ] **Step 1: Write the failing tests:**
  - **`DoneWhenEvaluatorTest`:**
    - `textVisible`: true when "Font size" appears, false when it doesn't.
    - `elementGone`: true when "Connect" is gone.
    - `screenChanged`: a title change, a package change and an added element are each true; a change in bounds only, or in state only, is false.
    - `toggleState`: target `e2` "Wi-Fi" goes from "off" to "on" gives true; staying "off" gives false; an unknown target id gives false.
    - `joinerAndWhitespaceParity` (Review Focus 5): `value = "ಪಾಸ್\u200Cವರ್ಡ್"` matches a screen label "ಪಾಸ್ವರ್ಡ್"; `value = "Font size"` matches the label "Font\u00A0size". (Snapshot labels are built through `Labels.normalise`, as the builder does.)
  - **`VerificationPolicyTest`:**
    - done gives `DONE`;
    - not done at 10 s gives `KEEP_WAITING`;
    - not done at 45,000 ms gives `NOT_DONE`;
    - a `TEXT_VISIBLE` step where the package changed and the text is not visible gives `NOT_DONE`;
    - a `SCREEN_CHANGED` step where the package changed gives `DONE`;
    - a null `doneWhen` with an unchanged screen at 1 s gives `KEEP_WAITING`.
- [ ] **Step 2: Run** the core test command. Expected: FAIL (unresolved `DoneWhenEvaluator`).
- [ ] **Step 3: Implement** both objects.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): done_when evaluation and verification policy"`

### Task 2.5: Guidance session state machine

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/session/SessionMachine.kt`
- Test: `android/core/src/test/kotlin/app/nativeguide/core/session/SessionMachineTest.kt`

**Interfaces:**
- Consumes: `StepResponse`, `StepStatus`, `ScreenSnapshot`, `LastStep`, `StepResult` and `Bounds` (Task 2.1), and `VerificationPolicy` and `Verdict` (Task 2.4).
- Produces:
  - `enum class Phase { IDLE, LISTENING, THINKING, SPEAKING, WAITING, DONE, NEED_USER }` (D3).
  - `data class ActiveStep(val response: StepResponse, val snapshot: ScreenSnapshot, val waitingSinceMs: Long?)`
  - `data class SessionState(val phase: Phase = Phase.IDLE, val pendingStepId: String? = null, val active: ActiveStep? = null, val cannotSeeRetries: Int = 0)`
  - `sealed interface SessionEvent`:
    - `data object BubbleTapped`
    - `data class StepReceived(val response: StepResponse, val sentSnapshot: ScreenSnapshot, val nowMs: Long)`
    - `data class PlaybackEnded(val nowMs: Long)`, covering both finished and failed playback
    - `data class ScreenSettled(val current: ScreenSnapshot, val nowMs: Long)`
    - `data class Tick(val nowMs: Long)`
    - `data class RequestFailed(val stepId: String)`
    - `data object StopRequested`
  - `sealed interface Effect`:
    - `data object StartRecording`
    - `data class SendStep(val stepId: String, val lastStep: LastStep?, val withRecording: Boolean, val delayMs: Long = 0)`
    - `data class ShowInstruction(val text: String, val prominent: Boolean)`
    - `data class PlayAudio(val mp3B64: String)`
    - `data object StopAudio`
    - `data class Highlight(val bounds: Bounds)`
    - `data object ClearHighlight`
    - `data object ShowConnectionProblem`
    - `data object StartNewSession`
    - `data object EndSession`
  - `data class Transition(val state: SessionState, val effects: List<Effect>)`
  - `class SessionMachine(private val newStepId: () -> String)` with `const val MAX_CANNOT_SEE_RETRIES = 3`, `const val CANNOT_SEE_RETRY_DELAY_MS = 1_500L` and `fun reduce(state: SessionState, event: SessionEvent): Transition`

Transitions (binding). Any pair not listed returns the same state with no effects.

| From | Event | To | Effects (in order) |
| --- | --- | --- | --- |
| IDLE, DONE | BubbleTapped | LISTENING | `StartNewSession`, `StartRecording` |
| NEED_USER | BubbleTapped | LISTENING | `StartRecording` |
| LISTENING | BubbleTapped | THINKING, with `pendingStepId` = new id | `SendStep(id, null, withRecording = true)` |
| any phase | StepReceived whose `stepId != pendingStepId`, or any StepReceived outside THINKING | unchanged | none (Review Focus 4) |
| THINKING | StepReceived, `NEXT_STEP` or `USER_INPUT`, `playable` | SPEAKING, active set, `waitingSinceMs = null` | `ShowInstruction(text, false)`, `Highlight(bounds)` if bounds non-null, `PlayAudio` |
| THINKING | StepReceived, `NEXT_STEP` or `USER_INPUT`, not playable | WAITING, `waitingSinceMs = nowMs` | `ShowInstruction(text, true)`, `Highlight(bounds)` if non-null |
| THINKING | StepReceived, `TASK_DONE` or `REFUSED` | DONE, active cleared | `ClearHighlight`, `ShowInstruction(text, !playable)`, `PlayAudio` if playable, `EndSession` |
| THINKING | StepReceived, `NEED_USER` | NEED_USER, active cleared | `ClearHighlight`, `ShowInstruction(text, !playable)`, `PlayAudio` if playable |
| THINKING | StepReceived, `CANNOT_SEE`, retries < 3 | THINKING, retries + 1, `pendingStepId` = new id | `ShowInstruction(text, !playable)`, `PlayAudio` if playable, `SendStep(newId, null, false, delayMs = 1500)` |
| THINKING | StepReceived, `CANNOT_SEE`, retries ≥ 3 | NEED_USER | `ShowInstruction(text, !playable)`, `PlayAudio` if playable |
| THINKING | RequestFailed with `stepId == pendingStepId` | NEED_USER, `pendingStepId = null` | `ClearHighlight`, `ShowConnectionProblem` |
| any phase | RequestFailed for any other id, or outside THINKING | unchanged | none |
| SPEAKING | PlaybackEnded | WAITING, `waitingSinceMs = nowMs` | none |
| SPEAKING | ScreenSettled, verdict `DONE` | THINKING, new id | `StopAudio`, `ClearHighlight`, `SendStep(id, LastStep(prevId, DONE), false)` |
| SPEAKING | ScreenSettled, other verdict | unchanged | none |
| WAITING | ScreenSettled, verdict `DONE` or `NOT_DONE` | THINKING, new id | `ClearHighlight`, `SendStep(id, LastStep(prevId, DONE or NOT_DONE), false)` |
| WAITING | ScreenSettled, `KEEP_WAITING` | unchanged | none |
| WAITING | Tick, `nowMs - waitingSinceMs >= 45_000` | THINKING, new id | `ClearHighlight`, `SendStep(id, LastStep(prevId, NOT_DONE), false)` |
| any except IDLE | StopRequested | IDLE, everything cleared | `StopAudio`, `ClearHighlight`, `EndSession` |

Amended after final review (ruling R9-P2): IDLE never holds a live session, so tapping from IDLE starts one, as from DONE.

How the table's values are computed:
- The verdict is `VerificationPolicy.verdict(active.response.doneWhen, active.snapshot, active.response.elementId, current, elapsed)`.
- `elapsed` is `nowMs - waitingSinceMs`, or `0` while SPEAKING.
- `prevId` is `active.response.stepId`.
- Accepting a response sets `pendingStepId = null`, unless the same row sets a new one. This means a duplicate delivery of an already-accepted response is ignored.
- Retries reset to 0 on any non-`CANNOT_SEE` response.
- On `EndSession`, Phase 3 cancels any delayed `SendStep` that has not gone yet. Even if one slipped through, its response would be ignored by the stale-response rows.
- Every new `SendStep` takes a fresh id from `newStepId()`. Network retries that re-send the *same* id belong to the client (Task 2.6, used in Phase 3) and are never machine events.

- [ ] **Step 1: Write the failing tests.** Use a counter-based `newStepId`, so ids are `"s1"`, `"s2"`, and so on. Cover:
  - one test per table row, asserting the exact resulting `phase` and the exact effect list;
  - `fullHappyPath`: tap, tap, next_step (spoken), PlaybackEnded, ScreenSettled done, task_done. Assert the full effect sequence and that the second `SendStep` carries `LastStep("s1", DONE)`;
  - `textOnlyGoesStraightToWaiting`: a `text_only` `next_step` gives WAITING, a prominent instruction, and no `PlayAudio`;
  - `staleResponseIgnored` (Review Focus 4). Each of these returns the same state and **no effects** (in particular no `ShowInstruction`, `Highlight` or `PlayAudio`):
    - (a) a response for `"s1"` after a `cannot_see` retry moved `pendingStepId` to `"s2"`;
    - (b) any `StepReceived` after `StopRequested` (IDLE);
    - (c) the same accepted response delivered twice, where the second is a no-op;
    - (d) a matching-id `StepReceived` in each of LISTENING, SPEAKING, WAITING, NEED_USER and DONE, as a parameterized test;
    - (e) a `RequestFailed` for an old id while a newer step is pending.
  - `cannotSeeRetriesThenNeedUser`: three cannot_see responses each schedule a delayed `SendStep`, and the fourth gives NEED_USER;
  - `waitTimeoutSendsNotDone`: a Tick at 44,999 ms changes nothing; a Tick at 45,000 ms sends `NOT_DONE`;
  - `unlistedPairsAreNoOps`: PlaybackEnded in IDLE, Tick in THINKING and BubbleTapped in SPEAKING return the same state with no effects;
  - `newStepIdsAreFresh`: the ids of consecutive `SendStep`s are all distinct.
- [ ] **Step 2: Run** the core test command. Expected: FAIL (unresolved `SessionMachine`).
- [ ] **Step 3: Implement** `SessionMachine.reduce` as a `when` over (phase, event), following the table.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): guidance session state machine with effects"`

### Task 2.6: Network retry rules

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/net/RetryPolicy.kt`
- Test: `android/core/src/test/kotlin/app/nativeguide/core/net/RetryPolicyTest.kt`

**Interfaces:**
- Produces:
  - `enum class Outcome { SUCCESS, RETRY, NEW_SESSION, FATAL }`
  - `object RetryPolicy` with:
    - `const val MAX_ATTEMPTS = 3`
    - `fun classify(httpStatus: Int?): Outcome`. A null status means a network error or client timeout.
    - `fun delayBeforeAttemptMs(attempt: Int): Long?`. Attempt numbers start at 1. The values are 1 → 0, 2 → 1000 and 3 → 2000, and `null` for attempt > 3, which means give up.

Rules: `null`, 408 and 500–599 give `RETRY`; 200–299 gives `SUCCESS`; 404 gives `NEW_SESSION` (the session expired); every other status (400, 401, 413, 422, other 4xx) gives `FATAL`.

- [ ] **Step 1: Write the failing tests** (parameterized):
  - each listed status maps to its outcome, and so do the boundary values 199, 300, 499 and 600;
  - the delays are 0, 1000 and 2000, and attempt 4 gives null;
  - an attempt below 1 throws `IllegalArgumentException`.
- [ ] **Step 2: Run** the core test command. Expected: FAIL.
- [ ] **Step 3: Implement** `RetryPolicy`.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): network retry and error classification rules"`

### Task 2.7: WAV packaging

**Files:**
- Create: `android/core/src/main/kotlin/app/nativeguide/core/audio/WavEncoder.kt`
- Test: `android/core/src/test/kotlin/app/nativeguide/core/audio/WavEncoderTest.kt`

**Interfaces:**
- Produces `object WavEncoder` with:
  - `const val SAMPLE_RATE = 16_000`
  - `const val MAX_PCM_BYTES = 960_000` (30 s of 16 kHz mono 16-bit audio)
  - `const val HEADER_BYTES = 44`
  - `fun wrap(pcm16Mono: ByteArray): ByteArray`

Behaviour:
- Output is a canonical RIFF/WAVE header in little-endian, followed by the PCM data.
- Header fields: "RIFF", chunk size 36 + data length, "WAVE", "fmt ", 16, PCM format 1, channels 1, sample rate 16000, byte rate 32000, block align 2, bits 16, "data", data length.
- PCM longer than `MAX_PCM_BYTES` is truncated to `MAX_PCM_BYTES`.
- A PCM with an odd number of bytes drops its last byte.

- [ ] **Step 1: Write the failing tests:**
  - `headerFields`: wrap 3,200 bytes. The output is 3,244 bytes, starts with "RIFF", bytes 8–11 are "WAVE", and the little-endian ints at offset 24 = 16000, 28 = 32000 and 40 = 3200. The shorts at 20 = 1, 22 = 1, 32 = 2 and 34 = 16.
  - `capsAt30Seconds`: wrapping 2,000,000 bytes gives exactly 960,044 bytes, which matches the contract's limit.
  - `oddLengthTrimmed`: 3,201 bytes gives a data length of 3,200.
  - `emptyPcm`: gives a valid 44-byte header with data length 0.
- [ ] **Step 2: Run** the core test command. Expected: FAIL.
- [ ] **Step 3: Implement** with `ByteBuffer.order(ByteOrder.LITTLE_ENDIAN)`.
- [ ] **Step 4: Run** it again. Expected: PASS.
- [ ] **Step 5: Commit.** `git add android/core && git commit -m "feat(core): WAV packaging within the 30 s contract limit"`

---

## Phase exit checks

- [ ] `pwsh -NoProfile -File scripts/check-android.ps1` exits 0. It runs `:core:test`, `:app:testDebugUnitTest`, `assembleDebug`, `lintDebug`, the no-automation check and the secret scan.
- [ ] `pwsh -NoProfile -File scripts/tests/run-guard-tests.ps1` passes.
- [ ] `pwsh -NoProfile -File scripts/check-backend.ps1` still exits 0 (the contract was not changed by this phase).
- [ ] Demonstrate the phase: run `android\gradlew.bat -p android :core:test --console=plain` and show the per-class test counts from `android/core/build/reports/tests/test/index.html`. Phase 2 has no screen to show; Phase 3 wires these rules to the device.
