# Phase 1 report: backend

Date: 2026-12-27. Branch: local `main` (no branch, by your instruction). Nothing pushed; the repo has no remote.
Phase 1 range: `a35719e..fd7e0b7` (23 commits).

## 1. What was implemented

A FastAPI backend that turns one phone request into one safe, spoken step. The Sarvam key lives only here.

- **Domain layer (pure, no I/O).**
  - Request and response models: whitespace- and NFC-normalised labels, input limits.
  - Label masking, so on-screen labels survive translation.
  - Safety checks on every planner decision:
    - the target element must exist on screen;
    - quoted labels must match the screen exactly;
    - never ask for an OTP, PIN, password, CVV or code, in English, Hindi and Kannada;
    - at most 40 words.
  - Screen policy:
    - banking and payment apps are refused;
    - empty screens give "cannot see";
    - a focused password field gives "type it yourself".
  - Fixed phrases in English, Hindi and Kannada.
  - A step state machine.
  - The planner prompt and its strict JSON schema.
- **Sarvam adapter.**
  - One interface, with two implementations: a deterministic fake for tests, and an HTTP client.
  - Models: `saaras:v4` speech-to-text, `sarvam-105b` chat, text language ID, `mayura:v1` translate, `bulbul:v4-flash` text-to-speech.
  - Every failure becomes one error type. A separate timeout type was added.
- **Services.**
  - Language check and repair: a reply in the wrong language is translated, and labels are protected.
  - Text-to-speech with a cache.
  - In-memory sessions: per-session lock, 30-minute expiry.
  - The step loop:
    - replay of a repeated `step_id`;
    - one planner retry;
    - degrade instead of failing, never a 500;
    - a 28 s budget for hearing and planning;
    - answers to the planner's questions;
    - withholding of spoken secrets.
  - Per-stage timing logs, which record no content.
- **API.**
  - Endpoints: `GET /healthz`, `POST /v1/sessions`, `POST /v1/step` (multipart, optional WAV) and `POST /v1/explain`.
  - Every endpoint except health needs a demo token of at least 16 characters.
  - API docs routes are off.
  - Fixed phrases are pre-generated in the background at startup.
- **Fake mode.** It runs when no Sarvam key is set. Every step is `task_done`, explain returns a fixed sentence, and no audio is sent.
- **Contract.** `shared/contract/step-api.md` was updated to match all of the above.
- **Scripts.**
  - `scripts/run-backend.ps1` binds to loopback by default.
  - The backend check script now has a coverage gate.

## 2. Files created or modified

Created:
- `backend/src/nativeguide/domain/`: `models.py`, `labels.py`, `guards.py`, `policy.py`, `denylist.txt`, `phrases.py`, `state.py`, `prompt.py`
- `backend/src/nativeguide/sarvam/`: `port.py`, `fake.py`, `http.py`
- `backend/src/nativeguide/services/`: `language.py`, `speech.py`, `sessions.py`, `steps.py`, `timing.py`
- `backend/src/nativeguide/config.py`
- `backend/src/nativeguide/api/`: `app.py`, `auth.py`, `schemas.py`
- `backend/tests/` (domain, sarvam, services, api and live suites), 17 test files
- `scripts/run-backend.ps1`
- this report

Modified: `scripts/check-backend.ps1` (coverage gate), `shared/contract/step-api.md`, `backend/.env.example` (a placeholder comment only, no values).

## 3. Tests executed and actual results

Run on the final tree, `fd7e0b7`:

| Check | Result |
| --- | --- |
| `pwsh scripts/check-backend.ps1` | exit 0. ruff and format clean, mypy strict clean. **557 passed, 5 deselected**. Domain+services coverage **100%** (gate 85%). Secret scan OK (87 tracked files) |
| `uv run pytest -m live` | **5 skipped**: no Sarvam key is configured |
| `pwsh scripts/tests/run-guard-tests.ps1` | all guard tests passed |
| Server smoke test (fake mode, 127.0.0.1:8766, throwaway in-process token) | healthz 200 in about 1 s; no token: 401; session 200; step 200 `task_done`, `step_id` echoed, audio null; explain 200 with plain sentence, audio null; password focus without bounds: 422; server stopped |

Process: each of the 14 tasks was test-first, then had an independent review and a fix loop where needed. That was followed by a whole-branch review, one fix wave, and a scoped re-review of the fixes.

## 4. What works and what is untested

**Implemented and tested with fakes:** everything in section 1. All of it is verified with the deterministic fake Sarvam adapter and mocked HTTP.

**Untested (no real Sarvam call has ever been made):**
- Real speech-to-text, chat, language ID, translation and speech quality, and their latency.
- Whether the planner actually follows the schema.
- How keyterms are encoded on the wire (marked unverified).
- Real Kannada and Hindi output quality.

**Not reviewed:**
- The Kannada and Hindi fixed phrases have had no native-speaker review.
- The 8 banking and payment package IDs in the denylist have not been verified. The Kotak and new HDFC app IDs are still TODOs.

**Not built yet:** the Android side (Phase 2 onward). The backend has never been called by a phone.

## 5. Blockers and decisions for you

**Decisions that need your approval** (parked, not fixed):

1. **R32: step time ceiling.** Hearing and planning are capped at 28 s. Speech for the instruction runs after that, so on a slow day a step can take about 43–58 s. The phone's 35 s timeout then retries with the same `step_id` and gets the finished answer, so nothing is lost or repeated, but the contract's "about 30 s" line is optimistic. Options:
   - a) cap speech too, and send that instruction as text only (my recommendation);
   - b) keep it, and change the contract wording.
2. **R33 + R34: two small security follow-ups.**
   - a) The first spoken goal is not checked for secrets. "My OTP is 1234" would be echoed and sent to the planner. Answers to the planner's questions are already withheld.
   - b) The "explain this screen" safety check can be bypassed with special marker characters.

   The proposed fix is small, test-first, and applies the same withholding and an unmasked check. It needs your OK because it is a change after review.

**Needs you, not code:**
- Create `backend/.env` from `backend/.env.example` and fill in the Sarvam key and a demo token of 16 or more characters **yourself**. Never paste them into chat. Set Sarvam data retention to 0 days in the Sarvam dashboard if your plan allows it.
- Verify the denylist package IDs.
- Arrange a native-speaker review of the Kannada and Hindi phrases.

**Security-relevant choices I made** (high level):
- The backend listens only on this machine by default.
- The demo token must be at least 16 characters.
- API docs routes are off.
- Spoken answers that look like codes are not stored.
- Logs carry timings, never content.

## 6. How to run and demonstrate Phase 1

From the repo root, in PowerShell 7:

```powershell
# 1. All checks (lint, types, tests, coverage, secret scan)
pwsh -NoProfile -File scripts/check-backend.ps1

# 2. Live Sarvam tests (skip unless backend/.env has a key)
cd backend; uv run pytest -m live -q; cd ..

# 3. Start the server (fake mode without a key; live mode with one)
#    Needs DEMO_TOKEN (16+ chars) in backend/.env or the environment.
pwsh -NoProfile -File scripts/run-backend.ps1            # 127.0.0.1:8000
pwsh -NoProfile -File scripts/run-backend.ps1 -BindHost 0.0.0.0   # phone on the same Wi-Fi
```

Demo:
1. Open `http://127.0.0.1:8000/healthz`. It shows `fake` or `live`.
2. Call `POST /v1/sessions` with the `X-Demo-Token` header. You get a `session_id`.
3. Call `POST /v1/step` with a screen snapshot (format in `shared/contract/step-api.md`). You get one step.
4. Send the same `step_id` again. The response is identical, with no new work.

## 7. Rulings I made (Phase 1, in order, with cost if wrong)

Phase 0 rulings were in the Phase 0 report.

- **R1:** The secret-word check skips quoted on-screen labels. Cost: a planner line quoting a sensitive label passes, but the password field is still never read.
- **R2:** The step state machine transitions are as designed. Illegal transitions are logged, never raised. Cost: internal only.
- **R3:** The fake language ID detects by script (Kannada, Devanagari, else English). Cost: test-only.
- **R4:** The fake gets a default chat reply, for demo mode. Cost: none.
- **R5:** The planner schema comes from the Sarvam-only build plan, strict at every level.
- **R6:** The speech cache is keyed on the speaker too. Cost: none.
- **R7:** The wire format for structured output lives in the HTTP adapter. Cost: one constructor argument moves.
- **R8:** "Explain" follows the screen policy: refused for banking, "cannot see" for empty screens. Cost: explain is less useful on those screens.
- **R9:** Coverage gate of at least 85% on domain+services.
- **R10:** The demo token is always required, with no default. Cost: one extra setting.
- **Task 1.1:** Implementer commits name their own model. Cost: cosmetic.
- **R11:** If translation loses or changes a label, the original text is kept. Cost: an untranslated line now and then.
- **R12:** Finished, need-user and cannot-see decisions need no target element. Cost: none.
- **R13:** Stray marker characters are removed from instructions. Cost: none.
- **R14:** Native-script OTP and CVV spellings are blocked. Cost: a rare over-block, which falls back to asking the user.
- **R15:** Finished, need-user and cannot-see responses carry no element or bounds. Cost: none.
- **R16:** Every Sarvam failure becomes one error type, with no key or body in the message. Cost: none.
- **R17:** Errors degrade the step instead of returning a 500. Cost: outages show only in the timing logs.
- **R18:** Only `<` and `>` are escaped in the screen text. Cost: a harmless ambiguity for a label containing a literal "&lt;".
- **R19:** Labels are whitespace-normalised, and the phone must do the same. Cost: a Phase 2 requirement.
- **R20:** Instructions are normalised before going into history. Cost: none.
- **R21:** The speaker setting goes to both the client and the cache. Cost: none.
- **R22:** A per-session lock, so a retry waits and replays. Cost: none, for a single-process server.
- **R23:** Expired sessions are purged on each new session. Cost: none.
- **R24:** A skipped step counts as done. Cost: internal only.
- **R25:** The planner's question is spoken, and the user's answer is added to the goal. Cost: the goal grows within a session.
- **R26:** Speech timing logs only real calls. Cost: none.
- **R27:** One retry only on 429/5xx. Language-ID input is cut to 1000 characters. Keyterms are unverified. Cost: one encoding change after the live test.
- **Task 1.13:** The step service wraps timing itself, to avoid double logs. Cost: none.
- **Task 1.13:** Docs routes are off, and a blank token is rejected. Cost: none.
- **R28:** Answers are accepted only when a question is pending. Answers with secret words or 4+ digits are neither stored nor echoed. Cost: a rare legitimate numeric answer is refused.
- **R29:** 28 s budget for hearing and planning. Cost: more "please repeat" on slow days.
- **R30:** Default bind is loopback, and the token must be at least 16 characters. Cost: a Wi-Fi demo needs `-BindHost 0.0.0.0`.
- **R31:** NFC labels, and joiners are ignored when comparing. Cost: none.
- **Final:** Two items stay deferred. "go back" may highlight a related element, and the request body is parsed before the auth check. Cost: clients without a token can make the server buffer uploads.
- **R32, R33, R34:** parked for you (section 5).

## 8. Deferred minors (Phase 1)

Items marked *resolved* were fixed by the final fix wave.

- 1.1: duplicate element IDs are accepted; bounds coercion is lax; the response bounds order is not checked.
- 1.2: a literal `[[Ln]]` already in the input breaks masking (translation now falls back safely); the word-count test is weak.
- 1.3: the Hindi "पिन कोड" (postal PIN) is over-blocked, which fails safe. English plurals: *resolved*. "Tell me your ⟦Password⟧" passes under R1 (an accepted limit).
- 1.4: the denylist test checks only 3 of the 8 IDs; banking IDs must be verified.
- 1.5: redundant phrase tests; Hindi wording nits.
- 1.6: only 7 of the 69 undefined state transitions are tested.
- 1.7: the adapter docstring doesn't state that it raises an error on failure.
- 1.8: title, role and goal are not whitespace-normalised; the secret feedback wording is vague.
- 1.9: on a language-ID error, the original text is returned instead of the repaired one. Invented placeholder: *resolved*.
- 1.10: the default expiry is not pinned by a test; one test name overclaims.
- 1.11:
  - Open: spurious transition logs after need-user; a finished session still re-plans (Phase 2 should start a new session after `task_done`); `steps.py` is about 400 lines.
  - *Resolved*: step-level missing-field tests; speech treated as an answer with no question asked; an empty explain reply.
- 1.12:
  - Open: 429 is retried without delay; the retry test doesn't compare the second request body; the transcribe safety test lacks a marker.
  - Per-call deadline: partly *resolved* by R29; speech is still outside it (R32).
- 1.13:
  - Open: request body parsed before auth; a bad `LOG_LEVEL` gives a bare error; test env isolation is incomplete; duplicated base64 helper.
  - *Resolved*: fake explain JSON, startup stall from pre-generation, and shutdown cleanup.
- 1.14: the live test passes the key as a constructor argument (a crash traceback could show it); the run-script hint appears on every error.
- Final:
  - "Explain" over-blocks ordinary login-screen explanations.
  - After two failures, the phrase invites speech that is then ignored.
  - Silent audio triggers a second transcription call.
  - A step cancelled from outside drops a pending answer (fails safe).
  - The token length counts surrounding spaces.
  - Digit groups like "5, 6, 7, 8" are not caught.
  - The label limit is checked before normalisation.
  - Phrase translations for untested languages are not checked.
  - Explain has no time budget.
  - The old plan doc still shows `0.0.0.0`.

## 9. Follow-up: R32, R33, R34 (approved 2026-12-27)

Commits `774f67a`, `471d90d`, `13960f9`, `b3e9b2f`.

- **R32: speech time limit.**
  - Speech for each step and each explanation is capped at 5 s, and at whatever remains of a 32 s response deadline.
  - When speech is too slow, fails, or has no time left, the same verified instruction comes back as text only.
  - Every response now carries `delivery: "spoken" | "text_only"`, so the phone can tell them apart.
  - Status, element, bounds, `done_when`, session state and `step_id` replay are unchanged.
  - Slow speech never triggers a step retry or extra planner work.
- **R33: secrets in the first spoken goal.**
  - The first spoken goal is checked before it is kept, echoed or planned.
  - A goal that appears to give a secret is dropped and the user is asked to say only the task. Examples: "my OTP is 1234", "मेरा पासवर्ड abc है", "ನನ್ನ ಪಿನ್ ೧೨೩೪".
  - Goals that only mention such a word or contain plain numbers still work: "change my password", "scan a QR code", "set an alarm for 1030".
  - The text matcher now also ignores invisible characters and full-width letters, for every check.
- **R34: explain safety check.**
  - The explain check now reads the plain text with no masking, before and after the language repair.
  - Screen text is treated as untrusted. Marker characters and placeholder strings from the screen are neutralised in the prompt; the snapshot itself is unchanged.
- **Tests:** 203 tests added (557 → 760). They cover timeout, speech failure, successful audio and replay; secret goals in English, Hindi, Kannada, native digits, mixed language and disguised text; and adversarial explain replies and screen labels.
- **Review:** an independent review approved the work. One finding, the goal check withholding normal requests, was fixed and passed a scoped re-review.

Known limits added by the follow-up:
- A normal Hindi request that names a password or OTP ("मुझे पासवर्ड बदलना है") is still withheld, because the sentence ends in "है". This fails safe.
- Letters spelled out ("O T P", "O.T.P"), and look-alike letters from other alphabets, are not caught.
- Hostile on-screen labels quoted word for word by the planner on the step path are still spoken. This is the R1 limit; banking apps stay refused.
- In untested languages, a fixed phrase translated after the step budget can push a response past 32 s.
- A typed goal at session creation is not checked for secrets (out of scope).
