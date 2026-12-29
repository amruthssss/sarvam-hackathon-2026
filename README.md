# NativeGuide

**A voice guide that helps a first-time smartphone user do everyday things on their own phone, in their own language.**

You say what you want to do. NativeGuide tells you one step at a time, highlights where to tap, waits while you do it, and looks at the screen again before the next step. You stay in control: every tap is yours.

Built for the Sarvam Year-End Hackathon 2026. It is a hackathon prototype, not a published app.

## What you can ask for

| Say or type something like | What NativeGuide does | Status |
|---|---|---|
| "Make the text bigger", "Turn on dark theme", "Turn on Bluetooth" | Walks you through phone Settings. | measured by the scorecard on real Android 14 screens (see [Accuracy](#accuracy)) |
| "Search cooking videos on YouTube" | Guides you to the search box and the results, with typing help. | tried on the Android emulator |
| "Search today's weather in Chrome" | Guides you to the search box, with typing help. | tried on the Android emulator |
| "What is the weather in Bengaluru?" (with the answer on screen) | Reads the answer's own words from the screen, says them and highlights where they are. It may only quote words that are really on the screen. | tried on the Android emulator (Chrome, a Google weather answer) |
| "I can't type this" | On a typing step it shows and says the words and offers **I'll type it** or **Type it for me**. It types only if you choose the second, and never presses Search or Send. | tried on the Android emulator (YouTube) |
| "Book a cab to the railway station" | Guides you through the cab app you already use. You press Book and you pay. | not tested on a cab app |

"Tried on the Android emulator" means we ran it by hand on an Android 15 emulator. It is not measured, and real phones may differ.

## How it works

1. **You ask.** Open the app you need help with and tap the NativeGuide bubble. Say your goal, or, if you turned on **Type my request instead of speaking**, type it. NativeGuide supports 11 languages: Kannada, Hindi, English, Bengali, Gujarati, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu. All 11 work the same way: the same guide, its own fixed lines and voice in each language. After the change that gave every language its own fixed lines, the multilingual scorecard ran all 11 on the same Settings screens: 44 correct steps out of 44, 0 wrong, each reply written in the right language and its spoken audio recognised as that language ([report](docs/scorecard/2026-12-29-final-lang.md); an earlier run gave 0 wrong out of 88, [report](docs/scorecard/2026-12-29-multilingual-run1.md)). Its goals were machine translations and its speech was synthetic. Kannada, Hindi and English were also tried by hand on the Android emulator.
2. **It checks what it heard.** "I heard: *your words*. Is that right?" It does not read the screen for planning until you say yes.
3. **It says it is on it.** A fast model gives a short line while the next step is worked out.
4. **A careful model decides one step.** A reasoning model reads the words and labels on the screen. Code checks the step before it is spoken: every label it quotes must be on the screen, and every number in a spoken answer must be quoted from the screen or come from your own words. If no safe step passes the checks, it says it is not sure instead of guessing.
5. **You do the tap.** A highlight shows where. NativeGuide then looks again and gives the next step. When the task is done it goes quiet until you tap the bubble again.

To cut the waiting without changing the answers, the backend asks the same model the same question twice at the same time and uses the first reply that passes every check. This roughly doubles the planner's token use. A server owner can turn it off with `PLANNER_PARALLEL=1`.

NativeGuide pauses on passwords, OTPs, PINs, banking and payment screens.

### Sarvam models used

| Purpose | Model |
|---|---|
| Speech to text | Saaras (`saaras:v4`) |
| Deciding each step | `sarvam-105b`, with reasoning |
| Short spoken lines and screen explanations | `sarvam-105b-conversations` |
| Translation | Mayura (`mayura:v1`) |
| Language detection | Sarvam text language identification |
| Text to speech | Bulbul (`bulbul:v4-flash`) |

## Accuracy

A wrong instruction is worse than no instruction, because a new user cannot tell them apart. So we count them separately:

- **Wrong:** it told the person to do something outside the accepted answers.
- **Not sure:** it gave no step.
- **Correct:** an accepted step.

**Before** (the old planner, three runs of 44 decisions each): **12 to 14 wrong out of 44**, 25 to 29 correct, 2 to 5 not sure. Most wrong steps sent the person into the wrong menu when the item they needed was not on the screen.

**After** (29 Dec, the final planner, 44 decisions per run):

| Planner calls per step | Wrong | Correct | Not sure | Wait per step: median | Wait per step: 90th percentile |
|---|---|---|---|---|---|
| 2 at once (default) | **0** | 44 | 0 | 7.4 s | 14.8 s |
| 1 | **0** | 44 | 0 | 8.8 s | 22.8 s |

The wait is the wall time of the step decision, measured by the scorecard. Full reports: [docs/scorecard/2026-12-29-final-par2.md](docs/scorecard/2026-12-29-final-par2.md) and [docs/scorecard/2026-12-29-final-par1.md](docs/scorecard/2026-12-29-final-par1.md). (Their "model s" figure adds up the time of every call, so for two calls at once it is not the wait.)

**Limits of these numbers**

- 11 test cases, all on Android 14 (API 34) emulator screens from the stock Settings app. They say nothing measured about YouTube, Chrome, cab apps or other phone makers. Web pages make the model think longer than Settings screens: on the emulator, some Chrome steps took 20 to 30 s.
- Each case is run 4 times. Repeats of a case are not independent, so read the results per case as well as in total (n = 4 per case).
- These cases were used while building the planner. They are a development set, not an unseen test.
- Zero wrong in a small set does not mean zero wrong everywhere. The 95% interval for the wrong rate is 0% to 8%.
- The two runs ran at the same time, on one day, against the live Sarvam API.

### Run the scorecard yourself

This calls the real Sarvam API and uses your credits. Put `SARVAM_API_KEY` and `DEMO_TOKEN` in `backend/.env` first.

```powershell
cd backend
uv run python -m scorecard --adapter current --runs 4 --label my-run
```

It prints wrong, correct and not-sure counts per case and in total, and writes a dated report. It never overwrites an earlier result, so use a new `--label` each time. Set `SCORECARD_PLANNER_PARALLEL=2` to measure two calls at once. `uv run python -m scorecard --help` lists the other options.

## Getting started

You need an Android phone (Android 8.0 or later) and your own [Sarvam API key](https://www.sarvam.ai/).

### 1. Install the app

No ready-made APK is published yet: build it from source (see [step 3](#3-run-your-own-backend-optional), last part) and install it on your phone. Then open NativeGuide, allow the microphone and turn on the NativeGuide accessibility service. On Android 13 and later, an app installed from an APK may first need **Allow restricted settings** on its App info page.

### 2. Add your Sarvam key

The app is built to use the hosted NativeGuide backend; you do not enter a server address.

1. Read the privacy summary and tap **I agree**.
2. Paste your Sarvam key under **Your Sarvam key** and save it.
3. Tap **Check key**.

The key is the only thing you set up. It stays on your phone, stored encrypted, and is sent over a secure connection with your requests only so the server can talk to Sarvam. It is encrypted, not hashed: a hashed key could not be used to call Sarvam. The server never saves or logs it. **Remove key** deletes it from the phone.

The hosted server runs on a free plan and sleeps when idle, so the first request after a pause can take about a minute.

### 3. Run your own backend (optional)

You need Python 3.12, [uv](https://docs.astral.sh/uv/) and PowerShell 7.

```powershell
cd backend
uv sync
copy .env.example .env     # .env is git-ignored; never commit it
```

`KEY_MODE` chooses whose Sarvam key is used:

| `KEY_MODE` | Sarvam key | `DEMO_TOKEN` |
|---|---|---|
| `server` (default) | yours, from `SARVAM_API_KEY=<your-sarvam-key>` in `.env` | required, at least 16 characters |
| `user` | each person's own, typed into the app | leave empty |

With no `SARVAM_API_KEY` in `server` mode, the backend runs in a fake mode with scripted replies.

```powershell
pwsh scripts/run-backend.ps1       # serves http://127.0.0.1:8000
```

To host it on Render, follow [docs/deploy-render.md](docs/deploy-render.md). That guide also shows how to build your server's `https` address into the app.

To build the app yourself (JDK 17 or later and the Android SDK, platform 35):

```powershell
cd android
./gradlew :app:assembleDebug       # APK in app/build/outputs/apk/debug/
```

## Privacy

The full notice, written to follow the GDPR and India's DPDP Act, is in [docs/PRIVACY.md](docs/PRIVACY.md). The app shows a short summary on first open and asks you to tap **I agree** before anything else works, and NativeGuide reads no screen until you have agreed. The full notice is always available in the app, and **Withdraw consent** removes your key and your agreement.

- To guide you, the app sends your recorded voice or typed request, and the words and labels on the current screen, to the backend, which sends what is needed to Sarvam.
- No screenshots are taken.
- Password fields and what you type into other apps are kept out of what is sent. A typed request that looks like a code is refused. These filters are not complete, so do not use NativeGuide on screens with sensitive information.
- Your voice is not saved to disk, and logs hold no transcripts, typed words, screen text, goals or keys.
- There are no accounts and no database. The app sends a random install ID, used for rate limits and daily counts.

## What it never does

- It never taps, swipes, scrolls or navigates for you.
- It types into a text box only after you tap **Type it for me**, and never into password, OTP, PIN, payment, banking or identity fields. It never offers to type codes, numbers of four or more digits, phone numbers, email addresses, web addresses or money amounts; you type those yourself.
- It never presses Search, Send, Book, Pay or Submit.
- It does not guide inside banking or payment apps.

## Limits

- A prototype: it can be wrong or unsure, and it depends on apps labelling their buttons.
- It needs an internet connection, and each step takes several seconds while the model reasons; up to about 30 s on busy web pages.
- Only Kannada, Hindi and English were tried by hand; the other eight were measured by the scorecard only, with machine-translated goals and synthetic speech.
- The fixed phrases in languages other than English are machine translations that no native speaker has reviewed yet.
- A short yes-or-no answer that quotes nothing from the screen and points at nothing (for example "Yes, the store is open today") is not checked against the screen.

## Next steps

- Support any LLM provider.
- Test and measure more apps and more phones.
- Native-speaker review of the text in all ten Indian languages.

## Project structure

```
backend/src/       FastAPI service: sessions, step planning and checks, speech, Sarvam client
backend/tests/     Backend tests
backend/scorecard/ Accuracy scorecard: cases, captured screens, scoring
android/core/      Kotlin rules: session state, step checks, screen policy
android/app/       Android app: accessibility service, overlay, audio, home screen
shared/contract/   API contract and JSON examples
scripts/           Run and check scripts
docs/              Guides, including Render deployment, and scorecard results
```

The API is described in [shared/contract/step-api.md](shared/contract/step-api.md).

## Tests

```powershell
pwsh scripts/check-backend.ps1     # ruff, mypy --strict, pytest with coverage, secret scan
pwsh scripts/check-android.ps1     # unit tests, build, lint, no-automation check, secret scan
```

These run without a Sarvam key. Passing unit tests is not the same as verification on a device.

## Licence

MIT. See [LICENSE](LICENSE).
