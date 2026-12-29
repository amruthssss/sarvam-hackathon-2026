<div align="center">

<img src="docs/images/logo.png" alt="NativeGuide logo" width="110">

# NativeGuide

**A voice guide that helps first-time smartphone users do everyday tasks on their own phone, in their own language.**

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF)
![Python](https://img.shields.io/badge/Python-3.12-3776AB)
![FastAPI](https://img.shields.io/badge/FastAPI-backend-009688)
![Sarvam AI](https://img.shields.io/badge/AI-Sarvam-F59E0B)
![Languages](https://img.shields.io/badge/languages-11-0F766E)
![Licence](https://img.shields.io/badge/licence-MIT-blue)

[Screenshots](#screenshots) • [Hackathon](#sarvam-year-end-hackathon-2026) • [Features](#features) • [How it works](#how-it-works) • [Use the app](#using-the-app) • [How it is built](#how-it-is-built) • [Privacy](#privacy-and-safety)

</div>

---

You tell NativeGuide what you want to do. It guides you one step at a time, highlights where to tap, waits while you do it, and then looks at the screen again before giving the next step. NativeGuide never taps for you: every action is yours, so you learn your phone as you go.

## Screenshots

**Getting help**

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/listening.png" alt="NativeGuide listening to a spoken request in Chrome" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/thinking.png" alt="NativeGuide thinking about the next step" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/answer-tamil.png" alt="The answer quoted in Tamil and highlighted on the page" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/answer-bengali.png" alt="The answer quoted in Bengali and highlighted on the page" width="200"></td>
  </tr>
</table>

**Setup and privacy**

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/consent.png" alt="Privacy summary with an I agree button on first open" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/key.png" alt="Sarvam key card with the encrypted-storage note" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/languages.png" alt="Home screen with all 11 languages" width="200"></td>
    <td align="center" width="25%"><img src="docs/images/privacy-notice.png" alt="Full privacy notice inside the app" width="200"></td>
  </tr>
</table>

*Screenshots from the Android emulator. Top row: asking "What is the temperature now?" on a weather page in Chrome.*

## Table of contents

1. [Screenshots](#screenshots)
2. [Sarvam Year-End Hackathon 2026](#sarvam-year-end-hackathon-2026)
3. [Why NativeGuide](#why-nativeguide)
4. [Features](#features)
5. [How it works](#how-it-works)
6. [Examples](#examples)
   - [Ask a question in Chrome](#ask-a-question-in-chrome)
   - [Search on YouTube, with typing help](#search-on-youtube-with-typing-help)
7. [Using the app](#using-the-app)
   - [Requirements](#requirements) · [Setup](#setup) · [Everyday use](#everyday-use) · [Managing your data](#managing-your-data)
8. [How it is built](#how-it-is-built)
   - [Architecture](#architecture) · [Tech stack](#tech-stack)
9. [Privacy and safety](#privacy-and-safety)
10. [Running your own backend](#running-your-own-backend)
    - [Configuration](#configuration) · [Deploying and building](#deploying-and-building)
11. [Project structure](#project-structure)
12. [Limitations](#limitations)
13. [Roadmap](#roadmap)
14. [Licence](#licence)

## Sarvam Year-End Hackathon 2026

NativeGuide is an entry for the **Sarvam Year-End Hackathon 2026**.

| | |
|---|---|
| **Problem** | First-time smartphone users, many of whom do not read English, depend on others for everyday phone tasks and never learn to do them alone. |
| **Solution** | A voice guide that sits on top of any app and explains the next step in the person's own language, while the person does every tap. |
| **Built on Sarvam AI** | Saaras for speech to text, `sarvam-105b` for reasoning about each step, `sarvam-105b-conversations` for quick replies, Mayura for translation, language identification, and Bulbul for the voice. |
| **Languages** | Kannada, Hindi, English, Bengali, Gujarati, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu. |
| **Built by** | [amruthssss](https://github.com/amruthssss) |

**What makes it different**

- **It teaches, not takes over.** NativeGuide never taps for you, so you learn the phone yourself.
- **It does not make things up.** Every step is checked against what is really on the screen before it is spoken.
- **It speaks your language.** The same guide, voice and words in all 11 languages.
- **It respects your privacy.** Consent first, your key encrypted on your phone, and nothing kept after your request.

## Why NativeGuide

Millions of people in India are using a smartphone for the first time. Many of them can't read English menus, and they often depend on someone else for simple tasks like changing a setting, searching for a video or booking a ride. Apps that take over the phone do the task for them, so they never learn how. NativeGuide works like a patient friend sitting beside them: it explains the next step in their language and lets them do it themselves.

## Features

- **Speak or type your goal** in any of 11 languages: Kannada, Hindi, English, Bengali, Gujarati, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu.
- **One step at a time.** A spoken instruction, a caption and a highlight around the exact place to tap.
- **Works across apps.** Phone Settings, YouTube, Chrome, cab apps and other apps that label their buttons.
- **Reads answers from the screen.** Ask "What is the temperature now?" on a weather page, and it quotes the answer's own words and highlights where they are.
- **Typing help.** On a typing step it shows the words to type. If typing is hard, choose **Type it for me** and it fills in only those words, after you say yes. You press Search or Send yourself.
- **Checks every step before speaking.** Each instruction is checked against the current screen, so NativeGuide does not point at buttons that are not there. If no step passes the checks, it says it is not sure instead of guessing.
- **Private by design.** It reads the screen only while you are getting help. It never reads passwords, OTPs or PINs, and it never works inside banking or payment apps.
- **Bring your own key.** You enter only your own Sarvam API key. It is stored encrypted on your phone.

## How it works

```mermaid
sequenceDiagram
    actor P as Person
    participant A as NativeGuide app
    participant B as NativeGuide server
    participant S as Sarvam AI
    P->>A: Taps the bubble, says or types the goal
    A->>B: Voice or typed request
    B->>S: Speech to text
    B-->>A: "I heard: … Is that right?"
    P->>A: Yes
    loop Until the task is done
        A->>B: Labels and positions of what is on screen
        B->>S: Reason about the single next step
        B->>B: Check the step against the screen
        B->>S: Text to speech, in the person's language
        B-->>A: Instruction, caption and where to highlight
        A->>P: Speaks, shows the caption, highlights the target
        P->>A: Does the step themselves
    end
    A->>P: "All done." The bubble rests until the next tap.
```

1. **You ask.** Open the app you need help with, tap the floating NativeGuide bubble, and say or type what you want to do.
2. **It confirms.** NativeGuide repeats what it heard and waits for you to say it is right. It does not look at the screen before that.
3. **It decides one step.** A fast model replies straight away ("Okay. I'm looking at your screen.") while a reasoning model works out the single next step from the words and buttons on the screen.
4. **It checks the step.** Code checks the step before anything is spoken. The button it names must be on the screen right now. Any answer it reads out must quote the screen's own words. Codes, links, phone numbers and amounts that are not on the screen are never said.
5. **You act.** The instruction is spoken in your language, shown as a caption, and the target is highlighted. You do the tap.
6. **It looks again.** When the screen changes, NativeGuide reads it again and gives the next step, until the task is done. Then the bubble goes back to rest until you tap it again.

## Examples

### Ask a question in Chrome

You are on a weather page and ask, "What is the temperature now?"

> NativeGuide: "The current temperature is 24 °C. Passing clouds."

"24 °C. Passing clouds." is copied word for word from the page, and a ring appears around the place on the page where it is written. NativeGuide only gives an answer it can quote from the screen.

### Search on YouTube, with typing help

You say, "Search cooking videos on YouTube."

1. "Tap the search icon." The search icon is highlighted.
2. "Type: cooking videos." A card shows the words with two buttons: **I'll type it** and **Type it for me**.
3. If you choose **Type it for me**, NativeGuide fills in "cooking videos" and nothing else.
4. "Tap Search on the keyboard." You press Search yourself.

## Using the app

### Requirements

- An Android phone with Android 8.0 or later and an internet connection.
- Your own Sarvam API key, from the [Sarvam dashboard](https://www.sarvam.ai/).

### Setup

1. **Install the APK.** Copy it to the phone and open it. Allow installing from this source if Android asks. On Android 13 and later, you may also need to tap **Allow restricted settings** on the app's App info page before you can turn on its accessibility service.
2. **Agree to the privacy notice.** On first open, NativeGuide shows a short privacy summary. Tap **I agree**. You can read the full notice any time from the home screen.
3. **Add your key.** Paste your Sarvam API key under **Your Sarvam key**, tap **Save**, then **Check key**.
4. **Turn on the guide.** Allow the microphone and turn on the NativeGuide accessibility service. The **Ready to guide** list on the home screen shows a tick for each.
5. **Choose your language.** Tap your language under **Your language**.

### Everyday use

1. Open the app you need help with.
2. Tap the NativeGuide bubble and say your goal. If you turned on **Type my request instead of speaking**, you can type it instead.
3. Say **Yes** when NativeGuide repeats your goal correctly.
4. Follow each step. Tap **Play again** to hear the last instruction again.
5. When the task is done, the bubble rests. Tap it again whenever you need help with something new.

### Managing your data

- **Remove key** deletes your key from the phone.
- **Withdraw consent**, on the privacy screen, removes your key and your agreement.
- Turning off the accessibility service, or uninstalling the app, stops NativeGuide completely.

## How it is built

### Architecture

```mermaid
flowchart LR
    subgraph Phone["Android app (Kotlin)"]
        AS[Accessibility service<br/>reads screen labels]
        OV[Overlay<br/>bubble, captions, highlight]
        AU[Audio<br/>record and play]
        HS[Home screen<br/>consent, key, language]
    end
    subgraph Server["NativeGuide server (FastAPI)"]
        SE[Sessions]
        PL[Step planner]
        CK[Step checks]
        SP[Speech]
    end
    subgraph Sarvam["Sarvam AI"]
        STT[Saaras<br/>speech to text]
        LLM[sarvam-105b<br/>reasoning]
        TTS[Bulbul<br/>text to speech]
    end
    Phone -- HTTPS --> Server
    Server --> Sarvam
```

**Android app.** An accessibility service reads the labels and positions of buttons on the current screen, only during a guidance session. Password fields, typed text and protected windows are filtered out before anything leaves the phone. An overlay draws the bubble, the captions and the highlight. A small shared Kotlin module holds the session state machine and the screen rules. The app has no permission to perform gestures. Its only action is filling in a text box after the person says yes.

**Server.** A stateless FastAPI service. For each step it:

1. sends the screen description and the goal to a reasoning model, which proposes one step as structured JSON;
2. checks the proposal in code: the target exists on this screen, the quoted words are really there, no unsafe text is spoken, and the step makes progress;
3. turns the instruction into speech in the person's language.

To cut waiting time, the server can ask the same question twice at once and use the first reply that passes every check (`PLANNER_PARALLEL`).

**Sarvam AI** powers every language feature.

| Purpose | Model |
|---|---|
| Speech to text | Saaras (`saaras:v4`) |
| Deciding each step | `sarvam-105b`, with reasoning |
| Short spoken replies and screen explanations | `sarvam-105b-conversations` |
| Translation | Mayura (`mayura:v1`) |
| Language detection | Sarvam text language identification |
| Text to speech | Bulbul (`bulbul:v4-flash`) |

### Tech stack

| Layer | Technology |
|---|---|
| Android app | Kotlin 2.2, Jetpack Compose, Android accessibility service, OkHttp, kotlinx.serialization, minSdk 26, targetSdk 35 |
| Server | Python 3.12, FastAPI, httpx, Pydantic, uv |
| AI | Sarvam AI APIs |
| Hosting | Render (Docker web service) |
| API contract | [shared/contract/step-api.md](shared/contract/step-api.md) |

## Privacy and safety

The full privacy notice, written to follow the GDPR and India's Digital Personal Data Protection Act, 2023, is in [docs/PRIVACY.md](docs/PRIVACY.md). In short:

- NativeGuide asks for your agreement before it does anything. It reads no screen until you agree.
- It uses your voice or typed request, and the labels on the screen of the app you are getting help with, only while you are getting help. Nothing is kept after the request ends. Your voice is never saved.
- Your Sarvam key is stored encrypted on your phone and sent over a secure connection only to reach Sarvam. It is never saved on the server or written to any log.
- There are no accounts, no database, no ads, no analytics and no tracking. A random install number is used only for a fair daily limit.
- It takes no screenshots and makes no screen recordings.

**NativeGuide never:**

- taps, swipes, scrolls or navigates for you;
- presses Search, Send, Book, Pay or Submit;
- reads or types passwords, OTPs, PINs, payment, banking or identity details;
- offers to type codes, long numbers, phone numbers, email addresses, web addresses or money amounts;
- guides inside banking or payment apps, or reads the lock screen or notifications.

## Running your own backend

The app is built with the hosted NativeGuide server, so most people don't need this. To run your own:

**Requirements:** Python 3.12, [uv](https://docs.astral.sh/uv/) and PowerShell 7.

```powershell
cd backend
uv sync
copy .env.example .env     # .env is git-ignored; never commit it
pwsh ../scripts/run-backend.ps1   # serves http://127.0.0.1:8000
```

### Configuration

| Variable | Purpose | Default |
|---|---|---|
| `KEY_MODE` | `user`: each person sends their own Sarvam key from the app. `server`: the server uses `SARVAM_API_KEY`. | `server` |
| `SARVAM_API_KEY` | The server's own Sarvam key (`server` mode only). Without it, the server runs in a fake mode with scripted replies. | none |
| `DEMO_TOKEN` | Shared token the app sends in `server` mode, at least 16 characters. Leave it empty in `user` mode. | none |
| `ADMIN_TOKEN` | Protects the owner's status endpoint. | none |
| `PLANNER_PARALLEL` | Identical planner calls per step, 1 to 3. The first reply that passes every check is used. | `2` |
| `LOG_LEVEL` | Logging level. Logs never contain transcripts, screen text, goals or keys. | `INFO` |

### Deploying and building

- **Deploy to Render:** follow [docs/deploy-render.md](docs/deploy-render.md). It also shows how to build your server's address into the app.
- **Build the app** (JDK 17 or later, Android SDK platform 35):

  ```powershell
  cd android
  ./gradlew :app:assembleDebug    # APK in app/build/outputs/apk/debug/
  ```

## Project structure

```
android/
  app/        Android app: accessibility service, overlay, audio, home screen, privacy
  core/       Shared Kotlin rules: session state machine, screen snapshot and policy
backend/
  src/        FastAPI server: API, step planner and checks, speech, Sarvam client
shared/
  contract/   API contract between the app and the server
scripts/      Run and check scripts
docs/         Privacy notice and deployment guide
```

## Limitations

- NativeGuide is a hackathon prototype. It can be unsure, and it works best in apps that label their buttons.
- It needs an internet connection, and each step takes a few seconds while the model reasons. Busy web pages can take longer.
- The text in languages other than English is machine-translated and still needs review by native speakers.
- A short yes-or-no answer that quotes nothing from the screen is not checked against the screen.

## Roadmap

- Native-speaker review of all ten Indian languages.
- Support for more apps and more phone makers.
- Support for other AI providers.

## Licence

Released under the MIT Licence. See [LICENSE](LICENSE).
