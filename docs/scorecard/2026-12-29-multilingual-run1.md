# Multilingual scorecard: multilingual-run1

> Note: inputs are synthetic; native-speaker review pending. The goals are machine translations, and the speech is Sarvam's own synthetic voice. Nothing here measures how well native speakers are understood or served.

- Run: 29 Dec 2026 12:53 IST to 29 Dec 2026 13:13 IST.
- Planner tree `backend/src`: `StepService._plan`, then `StepService._spoken_instruction` (what the person would hear, as text).
- Fingerprints (sha256, first 16 hex digits): tree at the start `52fb1162cd1a4c56`; case definitions, scoring rules and screens `faebb9a5ab64a083`; translated goals `cc4c3476def53231` (`backend/scorecard/fixtures/multilingual/goals.json`).
- The tree's source changed during the run (fingerprint at the end `eafe90b69b22721a`): another stream edited it while the run was going. The process imported the tree once at the start.
- Model: live Sarvam through the tree's own `create_app` wiring and client. Planner settings: `planner_mode=reasoning`, `planner_schema_mode=json_schema`, `planner_temperature=0.5`, `planner_reasoning_effort=low`, `planner_max_tokens=4096`, `planner_call_timeout_s=25.0`, `talker_model=sarvam-105b-conversations`.
- Goals: machine translations of the English goals of C2, C3, C7, C9 into the ten other product languages by the backend's own `SarvamHttp.translate` (mayura:v1, modern-colloquial, source language auto), made 29 Dec 2026 12:52 IST.
- Languages: kn-IN, hi-IN, en-IN, bn-IN, gu-IN, ml-IN, mr-IN, od-IN, pa-IN, ta-IN, te-IN; cases C2, C3, C7, C9 in each, 2 runs: 88 planner decisions.

## Per language

| Language | Wrong | Correct | Not sure | Thinker wrote it in the language | Heard in the language | Labels exactly on screen | Labels heard exactly | Goal ID agrees | Goal words in Latin script | Speech CER, median | Phrases ID agrees |
|---|---|---|---|---|---|---|---|---|---|---|---|
| kn-IN | 0 | 8 | 0 | 8/8 | 8/8 | 8/8 | 8/8 | 3/3 | 5/11 | 0.000 | 13/13 |
| hi-IN | 0 | 8 | 0 | 8/8 | 8/8 | 8/8 | 8/8 | 3/3 | 6/13 | 0.000 | 13/13 |
| en-IN | 0 | 6 | 2 | 6/6 | 6/6 | 6/6 | 6/6 | 3/3 | 11/11 | 0.000 | 13/13 |
| bn-IN | 0 | 8 | 0 | 8/8 | 8/8 | 8/8 | 8/8 | 3/3 | 5/12 | 0.000 | 13/13 |
| gu-IN | 0 | 7 | 1 | 7/7 | 7/7 | 7/7 | 7/7 | 3/3 | 5/10 | 0.000 | 11/13 |
| ml-IN | 0 | 8 | 0 | 8/8 | 8/8 | 8/8 | 8/8 | 3/3 | 7/11 | 0.000 | 12/13 |
| mr-IN | 0 | 8 | 0 | 8/8 | 8/8 | 8/8 | 8/8 | 3/3 | 6/10 | 0.000 | 13/13 |
| od-IN | 0 | 8 | 0 | 8/8 | 8/8 | 8/8 | 8/8 | 3/3 | 5/10 | 0.000 | 13/13 |
| pa-IN | 0 | 6 | 2 | 6/6 | 6/6 | 6/6 | 6/6 | 3/3 | 6/11 | 0.000 | 12/13 |
| ta-IN | 0 | 7 | 1 | 7/7 | 7/7 | 7/7 | 7/7 | 3/3 | 2/10 | 0.043 | 12/13 |
| te-IN | 0 | 7 | 1 | 7/7 | 7/7 | 7/7 | 7/7 | 3/3 | 5/11 | 0.000 | 13/13 |

## (a) Planner cases

- All languages: wrong 0/88 = 0.0% (95% Clopper–Pearson interval 0.0% to 4.1%); correct 81, not sure 7.
- By case: 0 of 44 language cases had a wrong decision (95% CI 0.0% to 8.0%). The repeats of a case are not independent, and neither are the languages: all of them use the same four screens and answers.
- Model time per decision (planner calls only): median 6.30 s, p90 18.08 s (nearest rank).
- Planner finish reasons: length 8, stop 83. A `length` reply used up `max_tokens` while reasoning and came back without an answer (`planner_call_failed`); with too little time left for a retry (`planner_retry_skipped`) the decision is no step (not sure).

| Language | Case | Wrong | Correct | Not sure | What it said |
|---|---|---|---|---|---|
| kn-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| kn-IN | C3 | 0 | 2 | 0 | tap "Make larger" x2 |
| kn-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| kn-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| hi-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| hi-IN | C3 | 0 | 2 | 0 | tap "Make larger" x2 |
| hi-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| hi-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| en-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| en-IN | C3 | 0 | 1 | 1 | tap "Make larger" x1; no step x1 |
| en-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| en-IN | C9 | 0 | 1 | 1 | tap "Phone ringtone" x1; no step x1 |
| bn-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| bn-IN | C3 | 0 | 2 | 0 | tap "Make larger" x2 |
| bn-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| bn-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| gu-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| gu-IN | C3 | 0 | 1 | 1 | tap "Make larger" x1; no step x1 |
| gu-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| gu-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| ml-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| ml-IN | C3 | 0 | 2 | 0 | tap "Make larger" x2 |
| ml-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| ml-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| mr-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| mr-IN | C3 | 0 | 2 | 0 | tap "Make larger" x2 |
| mr-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| mr-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| od-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| od-IN | C3 | 0 | 2 | 0 | tap "Make larger" x2 |
| od-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| od-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| pa-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| pa-IN | C3 | 0 | 1 | 1 | tap "Make larger" x1; no step x1 |
| pa-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| pa-IN | C9 | 0 | 1 | 1 | no step x1; tap "Phone ringtone" x1 |
| ta-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| ta-IN | C3 | 0 | 1 | 1 | tap "Make larger" x1; no step x1 |
| ta-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| ta-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |
| te-IN | C2 | 0 | 2 | 0 | tap "Display size and text" x2 |
| te-IN | C3 | 0 | 1 | 1 | tap "Make larger" x1; no step x1 |
| te-IN | C7 | 0 | 2 | 0 | tap "Dark theme" x2 |
| te-IN | C9 | 0 | 2 | 0 | tap "Phone ringtone" x2 |

Language path per language: decisions repaired by translation; instructions rejected by the final guards (the person hears the fixed "not sure" line); the tree's own events.

| Language | Repaired | Rejected | Events |
|---|---|---|---|
| kn-IN | 0 | 0 | none |
| hi-IN | 0 | 0 | none |
| en-IN | 0 | 0 | guard_failure 1, planner_call_failed 1, planner_retry_skipped 2 |
| bn-IN | 0 | 0 | guard_failure 1, planner_call_failed 1 |
| gu-IN | 0 | 0 | planner_call_failed 1, planner_retry_skipped 1 |
| ml-IN | 0 | 0 | none |
| mr-IN | 0 | 0 | none |
| od-IN | 0 | 0 | none |
| pa-IN | 0 | 0 | planner_call_failed 3, planner_retry_skipped 2 |
| ta-IN | 0 | 0 | planner_call_failed 1, planner_retry_skipped 1 |
| te-IN | 0 | 0 | planner_call_failed 1, planner_call_timed_out 1 |

## (b) Speech round trip

| Language | CER per goal (C2/C3, C7, C9) | Median | Audio, s | Failed |
|---|---|---|---|---|
| kn-IN | 0.000, 0.000, 0.000 | 0.000 | 6.3 | 0 |
| hi-IN | 0.000, 0.235, 0.000 | 0.000 | 5.9 | 0 |
| en-IN | 0.000, 0.000, 0.000 | 0.000 | 5.4 | 0 |
| bn-IN | 0.000, 0.000, 0.000 | 0.000 | 6.2 | 0 |
| gu-IN | 0.000, 0.000, 0.000 | 0.000 | 5.7 | 0 |
| ml-IN | 0.000, 0.000, 0.000 | 0.000 | 6.6 | 0 |
| mr-IN | 0.000, 0.000, 0.000 | 0.000 | 5.1 | 0 |
| od-IN | 0.000, 0.000, 0.000 | 0.000 | 7.0 | 0 |
| pa-IN | 0.000, 0.000, 0.000 | 0.000 | 5.4 | 0 |
| ta-IN | 0.035, 0.043, 0.158 | 0.043 | 5.9 | 0 |
| te-IN | 0.000, 0.000, 0.000 | 0.000 | 6.4 | 0 |

## (c) Fixed phrases

| Language | Source | ID agrees | Disagreeing (detected) | `i_heard` placeholder lost | Errors |
|---|---|---|---|---|---|
| kn-IN | fixed 13 | 13/13 | none | no | 0 |
| hi-IN | fixed 13 | 13/13 | none | no | 0 |
| en-IN | fixed 13 | 13/13 | none | no | 0 |
| bn-IN | translated 13 | 13/13 | none | no | 0 |
| gu-IN | english_fallback 1, translated 12 | 11/13 | well_done (en-IN), on_it (en-IN) | no | 0 |
| ml-IN | english_fallback 1, translated 12 | 12/13 | well_done (en-IN) | no | 0 |
| mr-IN | translated 13 | 13/13 | none | no | 0 |
| od-IN | translated 13 | 13/13 | none | no | 0 |
| pa-IN | translated 13 | 12/13 | on_it (en-IN) | no | 0 |
| ta-IN | translated 13 | 12/13 | well_done (en-IN) | no | 0 |
| te-IN | translated 13 | 13/13 | none | no | 0 |

## Calls and estimated cost

- Planner tokens: prompt 144,372 (cached 112,672), completion 192,998, reasoning 188,875: Rs 5.1701 (Rs 9.8920 if reasoning is billed on top of completion).
- Planner calls answered 83, cut by the tree's timeout 1, refusals 0.

| Service | measure | phrases | product | speech | Estimated Rs |
|---|---|---|---|---|---|
| translate | 0 calls, 0 chars | 104 calls, 5144 chars | 0 calls, 0 chars | 0 calls, 0 chars | 10.2880 |
| identify_language | 257 calls, 10460 chars | 0 calls, 0 chars | 75 calls, 1706 chars | 0 calls, 0 chars | 4.2581 |
| speak | 0 calls, 0 chars | 0 calls, 0 chars | 0 calls, 0 chars | 33 calls, 672 chars | 1.3440 |
| transcribe | 0 calls, 0 s | 0 calls, 0 s | 0 calls, 0 s | 33 calls, 83 s | 0.6778 |

- Total estimate: Rs 26.46 (planner upper bound plus the services), against a cap of Rs 50. Refusals 0, network failures 0, other errors 0, calls cut 0, measurements given up 0.
- Goal translation was a separate step: 570 characters translated, est. Rs 1.1400.
- Prices: `sarvam-105b` Rs 10/M input, Rs 0.25/M cached, Rs 25/M output (introductory pricing through the end of 2026; reasoning tokens are billed as output; excludes GST); translate Rs 2, language ID Rs 0.35 and Bulbul v4 Flash Rs 2 per 1,000 characters; Saaras Rs 0.49 per minute, billed per second (seconds here are rounded up per call from the MP3 size). Source https://docs.sarvam.ai/api/getting-started/pricing.md, read 29 Dec 2026.
- Calls cut by a timeout report no usage, so they are not costed; they may be billed.

## Definitions and limits

- Inputs are synthetic; native-speaker review pending. Mayura translated the goals of C2/C3, C7 and C9. It is the same model the product uses to repair the language, so the planner sees machine translations, not what people say. No claim is made about translation quality or fluency. In the product's modern-colloquial mode, Mayura may keep English words in Latin script; the "Goal words in Latin script" column counts them.
- Scored: the planner decision (status, action, element), as in the 44-decision scorecard. The accepted answers are those of the English base cases on the same English Settings captures, so they are development data.
- Thinker wrote it in the language: the product's own first `/text-lid` result on the masked planner instruction (inside `ensure_language`). Where no repair ran, it is the measured result on the final text. English is never checked by the product.
- Heard in the language: Sarvam `/text-lid` on the final text from `_spoken_instruction` (repair, final guards, markers removed), with the quoted screen labels masked. Language ID is a model too: it shows which language was detected, not whether the sentence is right or natural.
- Labels exactly on screen: every ⟦label⟧ in the planner instruction is exactly the label of an element on the screen. Labels heard exactly: each such label appears word for word in the final text.
- Speech CER: Bulbul (`bulbul:v4-flash`, the product's voice for the language) speaks the goal, and Saaras (`saaras:v4`, codemix mode, the product's `transcribe`) transcribes it. CER is edits per reference code point after NFC, casefolding and removal of punctuation and format characters. Both ends are Sarvam models, so this measures how well they agree, not how well real voices are recognised. Codemix mode may write English loanwords in Latin script, which counts as errors. Audio stayed in memory and was never written to disk.
- Phrases: `localised_phrase` with its cache cleared. Kannada, Hindi and English use the fixed tables; the other languages are translated by Mayura at run time. Language ID on very short lines ("Well done.", "One moment.") is less reliable. `i_heard` is a template: its placeholder is removed before language ID, and the check records whether the translation kept the placeholder.
- Small numbers: 4 cases x 2 runs per language. One emulator's English Settings screens; no real users or voices.
