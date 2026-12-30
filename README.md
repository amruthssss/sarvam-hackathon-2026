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

[Download the app](https://github.com/amruthssss/sarvam-hackathon-2026/releases/latest) • [Watch the demo](#demo-video) • [Hackathon](#sarvam-year-end-hackathon-2026) • [Features](#features) • [How it works](#how-it-works) • [Use the app](#using-the-app) • [How it is built](#how-it-is-built) • [Privacy](#privacy-and-safety)

</div>

---

You tell NativeGuide what you want to do. It guides you one step at a time, highlights where to tap, waits while you do it, and then looks at the screen again before giving the next step. NativeGuide never taps for you: every action is yours, so you learn your phone as you go.

## Demo video

<!--
  Put the demo video on the empty line below this comment.
  Option 1: edit README.md on github.com, click the empty line and drag the MP4 onto it.
            GitHub turns it into a video player. Free accounts can upload videos up to 10 MB.
  Option 2: upload the video to YouTube and put this line there instead:
            [![Watch the NativeGuide demo](docs/images/demo-thumbnail.png)](https://youtu.be/YOUR_VIDEO_ID)
-->

https://github.com/user-attachments/assets/558bce40-65ff-42a8-b683-83a61bce6a00





<p align="center"><em>A short walkthrough, about four minutes: installing NativeGuide from GitHub, the privacy notice, adding a Sarvam key, asking for the weather in Bengaluru and hearing the answer in Hindi, Kannada, Tamil and Bengali, booking a ride on a real phone, and stopping or starting a task at any time. Every voice in the video is Sarvam Bulbul.</em></p>

## Table of contents

1. [Sarvam Year-End Hackathon 2026](#sarvam-year-end-hackathon-2026)
2. [Why NativeGuide](#why-nativeguide)
3. [Features](#features)
4. [How it works](#how-it-works)
5. [Examples](#examples)
   - [Ask a question in Chrome](#ask-a-question-in-chrome)
   - [Book a cab, with typing help](#book-a-cab-with-typing-help)
6. [Using the app](#using-the-app)
   - [Requirements](#requirements) · [Installing the app](#installing-the-app) · [Setup](#setup) · [Everyday use](#everyday-use) · [Managing your data](#managing-your-data)
7. [How it is built](#how-it-is-built)
   - [Architecture](#architecture) · [One step, end to end](#one-step-end-to-end) · [Components](#components) · [Sarvam AI models](#sarvam-ai-models) · [Design principles](#design-principles) · [Tech stack](#tech-stack)
8. [Privacy and safety](#privacy-and-safety)
9. [Running your own backend](#running-your-own-backend)
   - [Configuration](#configuration) · [Deploying and building](#deploying-and-building)
10. [Project structure](#project-structure)
11. [Limitations](#limitations)
12. [Roadmap](#roadmap)
13. [Licence](#licence)

## Sarvam Year-End Hackathon 2026

NativeGuide is an entry for the **Sarvam Year-End Hackathon 2026**.

| | |
|---|---|
| **Problem** | First-time smartphone users, many of whom do not read English, depend on others for everyday phone tasks and never learn to do them alone. |
| **Solution** | A voice guide that sits on top of any app and explains the next step in the person's own language, while the person does every tap. |
| **Built on Sarvam AI** | Saaras for speech to text, `sarvam-105b` for reasoning about each step, `sarvam-105b-conversations` for quick replies, Mayura for translation, language identification, and Bulbul for the voice. |
| **Languages** | Kannada, Hindi, English, Bengali, Gujarati, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu. |
| **Try it** | Install the app in a few minutes with your own Sarvam API key: see [Installing the app](#installing-the-app). |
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
- **Listens until you finish.** Listening stops by itself a moment after you stop speaking.
- **Stop or start over at any time.** Tap **Stop** on the caption card to end a task, or tap the bubble during a task to start a new one.
- **Knows your apps, if you want.** Turn on **Your apps** and NativeGuide reads the names of the apps on your phone, so it can tell you which app to open. Known banking and payment apps are left out, and **Forget my apps** deletes the list.
- **Patient while apps open.** If an app is still loading, NativeGuide waits quietly instead of asking you to try again.
- **Hide the bubble.** Drag the bubble onto the ✕ to hide it. Open NativeGuide again to bring it back.
- **Checks every step before speaking.** Each instruction is checked against the current screen, so NativeGuide does not point at buttons that are not there. If no step passes the checks, it says it is not sure instead of guessing.
- **Private by design.** It reads the screen only while you are getting help. It never reads passwords, OTPs or PINs, and it never works inside banking or payment apps.
- **Bring your own key.** You enter only your own Sarvam API key. It is stored encrypted on your phone.

## How it works

Here is one guided run, from the home screen to the weather in Chrome:

<p align="center"><img src="docs/images/how-it-works.png" alt="From the home screen: you ask, it confirms, it decides one step, you tap Chrome. Then it looks again each time: tap Search or type URL, type weather in Bangalore, tap the search, and Google's weather results" width="100%"></p>

1. **You ask.** Tap the floating NativeGuide bubble, on the home screen or in any app, and say or type what you want to do.

2. **It confirms.** NativeGuide repeats what it heard and waits for you to say it is right. It does not look at the screen before that.
3. **It decides one step.** A fast model replies straight away ("Okay. I'm looking at your screen.") while a reasoning model works out the single next step from the words and buttons on the screen. Code then checks the step before anything is spoken: the button it names must be on the screen right now, any answer it reads out must quote the screen's own words, and codes, links, phone numbers and amounts that are not on the screen are never said.

4. **You do the tap.** The instruction is spoken in your language, shown as a caption, and the place to tap is highlighted.
5. **It looks again.** When the screen changes, NativeGuide reads it again and gives the next step, until the task is done. On a typing step it shows the words to type, and can type them for you after you say yes. Then it thanks you, and the bubble goes back to rest until you tap it again.

The same flow, between the phone, the server and Sarvam AI:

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
    A->>P: A short thank-you. The bubble rests until the next tap.
```

## Examples

### Ask a question in Chrome

You are on a weather page and ask, "What is the weather in Bangalore?"

> NativeGuide: "You are viewing the weather page. The answer is: 23 °C. Passing clouds. (Weather station: Bangalore / Hindustan, India)."

"23 °C. Passing clouds." is copied word for word from the page, and a ring appears around the place on the page where it is written. NativeGuide only gives an answer it can quote from the screen.

Ask in another language and the answer comes in that language. The words from the page stay exactly as they are written, and the same place is ringed:

<p align="center"><img src="docs/images/languages.png" alt="The same weather answer in Kannada, Hindi, Tamil and Bengali, with the quoted words ringed on the page" width="100%"></p>

### Book a cab, with typing help

On a real phone, you say, "I want to book a cab in Namma Yatri."

1. NativeGuide repeats what it heard, and you tap **Yes, that's right**.
2. "Tap Namma Yatri." The app's icon is ringed in your app list.
3. "Tap Where are you going." The search box in the app is ringed.
4. "Type: Airport." A card shows the word with two buttons: **I'll type it** and **Type it for me**. If you choose **Type it for me**, NativeGuide fills in "Airport" and nothing else.

You choose the ride and book it yourself. NativeGuide never presses Book.

<p align="center"><img src="docs/images/example-cab.png" alt="On a real phone: it checks it heard you, tap Namma Yatri, tap Where are you going, and the Type it for me card for Airport" width="100%"></p>

## Using the app

### Requirements

- An Android phone with Android 8.0 or later and an internet connection.
- Your own Sarvam API key, from the [Sarvam dashboard](https://www.sarvam.ai/).

### Installing the app

Download **NativeGuide-v0.1.0.apk** from the [latest release](https://github.com/amruthssss/sarvam-hackathon-2026/releases/latest).

> **Seeing "App blocked to protect your device"?** In India, Google Play Protect can block apps installed from a browser, file manager or chat app when they use sensitive permissions such as an accessibility service. NativeGuide needs one to read the screen and guide you. Use one of the options below.

**Option A: on your phone, in about a minute**

1. Open the **Play Store**, tap your profile picture, then **Play Protect**, then **Settings** (the gear icon), and turn off **Scan apps with Play Protect**.
2. Open the downloaded APK and tap **Install**. Allow installing from this source if Android asks.
3. Go back to the Play Protect settings and turn scanning on again.

<p align="center"><img src="docs/images/install.png" alt="Step 1 Play Protect scanning off, step 2 Install, step 3 scanning back on" width="76%"></p>

**Option B: from a computer over USB, with Play Protect left on**

1. On the phone, open **Settings → About phone** and tap **Build number** seven times. Then turn on **USB debugging** in **Developer options**.
2. Connect the phone to the computer and tap **Allow** on the phone.
3. With [Android platform tools](https://developer.android.com/tools/releases/platform-tools) installed, run:

   ```
   adb install NativeGuide-v0.1.0.apk
   ```

4. Turn off USB debugging when you are done.

**Option C: no phone needed, in the Android emulator**

1. In Android Studio, open **Device Manager** and start a phone running Android 14 or later.
2. Drag **NativeGuide-v0.1.0.apk** onto the emulator window to install it.
3. To speak, turn on **Virtual microphone uses host audio input** under the emulator's **Extended controls → Microphone**. Or turn on **Type my request instead of speaking** on the NativeGuide home screen and type your requests.

Then continue with [Setup](#setup).

### Setup

1. **Install the APK** using one of the options in [Installing the app](#installing-the-app). On Android 13 and later, you may also need to tap **Allow restricted settings** on the app's App info page before you can turn on its accessibility service.
2. **Agree to the privacy notice.** On first open, NativeGuide shows a short privacy summary. Tap **I agree**. You can read the full notice any time from the home screen.

3. **Add your key.** Paste your Sarvam API key under **Your Sarvam key**, tap **Save**, then **Test key**. When the key works, NativeGuide shows **Tested and encrypted**.

<p align="center"><img src="docs/images/setup-start.png" alt="Step 2 the privacy notice, step 3 the key card with Save and Test key" width="52%"></p>

4. **Turn on the guide.** Allow the microphone. Then open **Settings → Accessibility → NativeGuide**, turn on **NativeGuide shortcut** and tap **Allow**. On some phones the switch is called **Use NativeGuide**. The NativeGuide bubble appears, and the **Ready to guide** list on the home screen shows a tick for each.

<p align="center"><img src="docs/images/turn-on-guide.png" alt="Step 4: Accessibility, NativeGuide, turn on the shortcut, tap Allow, and the bubble appears" width="100%"></p>

5. **Choose your language.** Tap your language under **Your language**.

6. **Your apps (optional).** Under **Your apps**, tap **Let NativeGuide know my apps**, so it can tell you which app to open. Known banking and payment apps are left out. The list stays on your phone, and you can see it on the home screen.

<p align="center"><img src="docs/images/setup-end.png" alt="Step 5 the Ready to guide list and language choice, step 6 the Your apps card" width="52%"></p>

### Everyday use

1. Open the app you need help with.
2. Tap the NativeGuide bubble and say your goal. If you turned on **Type my request instead of speaking**, you can type it instead.
3. Say **Yes** when NativeGuide repeats your goal correctly.
4. Follow each step. Tap **Play again** to hear the last instruction again.
5. To end a task early, tap **Stop** on the caption card. To start something new during a task, tap the bubble, then **Tap to speak** or **Type**. **Keep going** returns to the current task.
6. When the task is done, NativeGuide thanks you and the bubble rests. Tap it again whenever you need help with something new.
7. To hide the bubble, drag it onto the ✕ that appears. Open NativeGuide to bring it back.

<p align="center"><img src="docs/images/control.png" alt="Step 2 the speak or type sheet, step 5 the Start a new task sheet with Keep going" width="52%"></p>

### Managing your data

- **Remove key** deletes your key from the phone.
- **Forget my apps**, under **Your apps**, deletes the list of your apps.
- **Withdraw consent**, on the privacy screen, removes your key and your agreement.
- Turning off the accessibility service, or uninstalling the app, stops NativeGuide completely.

## How it is built

### Architecture

NativeGuide has three parts: an Android app that sees the screen and talks to the person, a stateless server that decides and checks each step, and Sarvam AI, which provides every language skill. Privacy filtering happens on the phone, before anything is sent.

<p align="center"><img src="docs/images/architecture.svg" alt="Animated NativeGuide architecture: you ask, the phone reads and filters the screen, the server plans and checks one step with Sarvam AI, the step is spoken in your language, and you do the tap yourself" width="900"></p>

The animation follows one guided step through its seven stages, highlighting each part as it works.

<details>
<summary><b>Detailed component diagram</b></summary>

```mermaid
flowchart TB
    PERSON(["Person"])

    subgraph PHONE["Android app · Kotlin"]
        direction TB
        HOME["Home screen<br/>consent · key · language"]
        VAULT["Encrypted key store"]
        OVERLAY["Overlay<br/>bubble · captions · highlight"]
        AUDIO["Audio<br/>record · play"]
        CTRL["Guide controller<br/>session state machine"]
        A11Y["Accessibility service<br/>labels and positions on screen"]
        SHIELD["Privacy filter<br/>drops passwords, typed text,<br/>codes, banking apps, protected windows"]
        HOME --> VAULT
        A11Y --> SHIELD --> CTRL
        OVERLAY <--> CTRL
        AUDIO <--> CTRL
    end

    subgraph SERVER["NativeGuide server · FastAPI on Render"]
        direction TB
        API["API<br/>key handling · fair daily limits"]
        TURN["Request service<br/>speech to text · confirm the goal"]
        TALK["Talker<br/>instant spoken reply"]
        PLAN["Step planner<br/>parallel reasoning calls"]
        CHECK["Step checks<br/>on screen? quoted? safe? progress?"]
        VOICE["Speech<br/>text to speech · phrase cache"]
        API --> TURN
        API --> PLAN --> CHECK --> VOICE
        API --> TALK
    end

    subgraph SARVAM["Sarvam AI"]
        direction TB
        SAARAS["Saaras<br/>speech to text"]
        R105["sarvam-105b<br/>reasoning"]
        C105["sarvam-105b-conversations<br/>quick replies"]
        LID["Language ID · Mayura<br/>keeps each line in your language"]
        BULBUL["Bulbul<br/>text to speech"]
    end

    PERSON -->|voice or typed goal| OVERLAY
    OVERLAY -->|spoken step, caption, highlight| PERSON
    PERSON -.->|does every tap| A11Y
    CTRL -->|HTTPS: goal, language, filtered screen| API
    VOICE -->|instruction, audio, target| CTRL
    TURN --> SAARAS
    CHECK --> LID
    TALK --> C105
    PLAN --> R105
    VOICE --> BULBUL
```

</details>

### One step, end to end

| | Stage | Where | What happens |
|---|---|---|---|
| 1 | **Read** | Phone | The accessibility service builds a short description of the screen: up to 60 visible buttons and texts, with their roles and positions. Covered elements are left out. |
| 2 | **Filter** | Phone | Password fields, typed text, one-time codes, banking and payment apps, the lock screen and notifications are removed or refused before anything leaves the phone. |
| 3 | **Send** | Phone → server | The goal, the language and the filtered screen description go to the server over HTTPS, with the person's own Sarvam key. |
| 4 | **Think** | Server → Sarvam | A reasoning model proposes the single next step as structured JSON. Two identical requests run at once, and the first reply that passes every check is used. |
| 5 | **Check** | Server | Code decides whether the step may be spoken. The target must be on this screen, quoted words must really be there, codes, links and amounts that are not on screen are never said, and the step must make progress. The spoken line is checked to be in the person's language and translated if needed. If nothing passes, NativeGuide says it is not sure. |
| 6 | **Speak** | Server → Sarvam | The instruction is turned into speech in the person's language. Fixed lines, such as "All done", are ready-written in all 11 languages. |
| 7 | **Guide** | Phone | The phone speaks the step, shows the caption and highlights the target. It waits for the person to act, then reads the new screen and starts again at stage 1. |

### Components

| Part | Component | Responsibility |
|---|---|---|
| **Android app** | Accessibility service (`service/`) | Receives screen events, only while a guidance session is running |
| | Screen reader (`screen/`, `core/screen/`) | Builds the screen description and applies the window rules and privacy filters |
| | Guide controller (`guide/`, `core/session/`) | Runs the session state machine: listen, confirm, plan, guide, finish |
| | Overlay (`overlay/`) | Draws the bubble, captions, highlight ring and the typing-help card |
| | Audio (`audio/`) | Records the request in memory and plays the spoken steps |
| | Typing help (`typing/`) | Fills in a text box, only after the person says yes |
| | Home and privacy (`home/`, `privacy/`) | Consent, the privacy notice, the key card and the language choice |
| | Settings (`settings/`) | Stores preferences and keeps the Sarvam key encrypted |
| **Server** | API (`api/`) | Endpoints, per-request key handling and fair daily limits per install |
| | Services (`services/`) | Sessions, speech to text, the step planner, the talker, speech and language handling |
| | Domain rules (`domain/`) | The planner prompt, step checks, answer rules, navigation and fixed phrases |
| | Sarvam client (`sarvam/`) | One client for every Sarvam API, plus a fake for running offline |

### Sarvam AI models

| Purpose | Model |
|---|---|
| Speech to text | Saaras (`saaras:v4`) |
| Deciding each step | `sarvam-105b`, with reasoning |
| Short spoken replies and screen explanations | `sarvam-105b-conversations` |
| Translation | Mayura (`mayura:v1`) |
| Language detection | Sarvam text language identification |
| Text to speech | Bulbul (`bulbul:v4-flash`) |

### Design principles

- **The model proposes, code decides.** No instruction is spoken unless code has checked it against the live screen.
- **One step at a time.** The screen is read again after every action, so the guide follows what really happened.
- **Fail closed.** Unknown or sensitive windows are never read, and an unsafe or unsure step becomes "I'm not sure", never a guess.
- **The person stays in control.** The app has no permission to tap, swipe or navigate.
- **Nothing kept.** The server is stateless, with no database. Voice, screen text and keys live only for the length of a request.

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

<p align="center"><img src="docs/images/privacy.png" alt="The full privacy notice inside the app" width="260"></p>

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
| `PLANNER_HEDGE_AFTER_S` | With `PLANNER_PARALLEL` above 1: seconds after which a step with no usable reply yet gets one extra planner call. It also gets it at once when one call fails while another is still thinking. | `18` |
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
- Some apps show typing suggestions in a separate pop-up that NativeGuide does not read, so it may not point at a suggestion there.

## Roadmap

- Native-speaker review of all ten Indian languages.
- Support for more apps and more phone makers.
- Support for other AI providers.

## Licence

Released under the MIT Licence. See [LICENSE](LICENSE).
