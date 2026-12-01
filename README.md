<h1 align="center">Ink for BOOX</h1>

<p align="center">
  <b>A handwriting-first AI notebook for BOOX.</b><br>
  Write with the pen, ask with the pen, and get answers back in ink.
</p>

<p align="center">
  <a href="https://github.com/rzkowskii/Ink-BOOX/releases/latest"><img src="https://img.shields.io/badge/release-v0.1.2-1B3B6F" alt="Release v0.1.2"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0%20with%20linking%20exception-1B3B6F" alt="License: GPL-3.0 with a linking exception"></a>
  <img src="https://img.shields.io/badge/device-BOOX%20Tab%20Ultra%20C%20Pro-1B3B6F" alt="Device: BOOX Tab Ultra C Pro">
  <img src="https://img.shields.io/badge/Android-8.0%2B-1B3B6F" alt="Android 8.0 or later">
</p>

<p align="center">
  <img src="docs/media/conversation.gif" width="70%" alt="A handwritten page titled Dinner tonight asks what to cook with leeks, cheese and eggs. A reply appears in the panel below, then a handwritten follow-up asks for something under twenty minutes and the second reply builds on the first">
</p>
<p align="center">
  <sub>Ask with the pen, then keep the conversation going on the same page. Recorded on the tablet and sped up.</sub>
</p>

<p align="center">
  <a href="https://github.com/rzkowskii/Ink-BOOX/releases/latest"><b>Download v0.1.2</b></a>
  &nbsp;·&nbsp;
  <a href="docs/media/ink-tour.mp4"><b>Watch a 51-second demo (a notebook page and the Diary)</b></a>
  &nbsp;·&nbsp;
  <a href="docs/INSTALL.md">Install guide</a>
  &nbsp;·&nbsp;
  <a href="docs/USER_GUIDE.md">User guide</a>
</p>

---

## What is Ink?

Ink is a complete paper-like notebook for the BOOX Tab Ultra C Pro, with the tablet's own fast hardware ink, a pencil that shades when you tilt it, and e-ink refresh handled for you. When you want help, you ask with the pen: Ink reads your handwriting on the tablet and the answer comes back in handwriting beside your notes. Around that sit a journal that remembers you, a magic Diary that writes back stroke by stroke, a planner that turns plain words into real reminders, and Research and Coding screens. You choose which AI answers, or none at all: without AI, Ink is still a full offline notebook.

### At a glance

| Capability | In one line |
| --- | --- |
| **Write like paper** | BOOX hardware ink, Pen and tilt-shading Pencil, four colours, lasso, undo, zoom. |
| **Ask with your pen** | Ask about a whole page, only your new lines, or just the ink you circle. |
| **Sketch, attach, speak** | Ask about a drawing, a PDF, a photo or a voice note. |
| **The Diary** | Rest the pen and the page drinks your ink, then writes back in a flowing hand. |
| **The Inkwell and Memory** | A journal that remembers you, with every memory visible and forgettable. |
| **Plan and remind** | Write *"Remind me…"* and get an exact-time alarm. |
| **Research and Coding** | Structured answers, and a code pad that can really run Python. |
| **Your AI, your choice** | Free services, your own key, a model on your own computer, or your Mac. One tap to switch. |
| **Private by design** | Private pages, a locked Inkwell, a check before notebook pictures leave, a spending cap. |
| **No lock-in** | One ZIP with vector ink, replies, memories and reminders, plus readable Markdown. |

**New in 0.1.2:** reminders read in plain words (*Once · Wed 2 Dec, 10:00 AM*, *Every Sunday · next Sun 6 Dec, 9:00 AM*), and text read from a private page no longer stays behind in the typing box. Version 0.1.1 added the one-tap AI model list.

## Write like paper

<p align="center">
  <img src="docs/media/notebook.png" width="40%" alt="A Weekend ideas page with handwritten notes, a blue harbour sketch and a reply in the side panel">
  <img src="docs/media/lasso-ask.png" width="40%" alt="Meeting notes with one line circled by the lasso and the typing box showing only that line">
</p>

- **Real BOOX hardware ink.** The ONYX pen SDK draws each stroke straight onto the e-ink panel while you write. If the fast path can't start, Ink falls back to standard Android pen input, and **Settings → Pen & screen** tells you which one is active.
- **Pen and Pencil.** The Pen gives steady ink that matches the live stroke exactly. The Pencil follows pressure, and broadens into soft shading when you tilt the stylus on its side.
- **Four colours tuned for the colour screen** (black, blue, red, green) and three widths.
- **Erase three ways:** the back of the pen, the side button, or the Eraser. A dashed ring shows what will go before you touch the glass.
- **Lasso** some ink to **ask** about it, **erase** it or drag it. Holding the pen's second side button lassos without changing tool.
- **Undo and Redo**, lined, blank, grid or dot paper in warm cream or pure white, a **Sketchbook** that zooms from 60 to 300%, and a one-tap **Refresh**. Ink also clears ghosting by itself once the pen rests. Only the pen draws, so a resting hand leaves no marks.

Every stroke is saved the moment you lift the pen, as vector points with pressure and tilt.

## Ask with your pen

<p align="center">
  <img src="docs/media/conversation.png" width="40%" alt="A Dinner tonight page with two handwritten questions and the second reply, which builds on the first, in the panel below">
  <img src="docs/media/reply-actions.png" width="40%" alt="A reply with its action strip open: explain, shorten, translate, save, listen, exact">
</p>
<p align="center">
  <sub>A running conversation · quick actions on any reply</sub>
</p>

- **Write a question and tap Ask Ink.** Google ML Kit reads your handwriting on the tablet. On notebook pages, only the text it read goes to your AI (in the Sketchbook, a picture of the page goes too).
- **Keep the conversation going.** On the same page, Ask Ink sends only the ink you haven't sent yet, so you can write a follow-up under the reply. Recent questions from this page and the last few pages of the notebook go along as context.
- **Ask about part of a page** by circling it with the lasso.
- **Check before you send:** **type** shows what Ink read so you can fix a word. Or turn on *send by writing "send"* and never lift a finger.
- **Replies in handwriting,** cursive or neat print, in blue or black, arriving a few words or a sentence at a time rather than token by token, which is calmer on e-ink. Code and tables stay exact in monospace boxes.
- **Reply actions:** **explain**, **shorten**, **translate**, **save** to Memory, **listen** (read aloud with an offline voice) and **exact** typed text.

## Sketch, attach and speak

<p align="center">
  <img src="docs/media/sketch.gif" width="32%" alt="A cottage is drawn in black, blue and green ink with the caption my cottage, someday, then Ink checks before sending the sketch as a picture">
  <img src="docs/media/sketch.png" width="32%" alt="A cottage sketch captioned my cottage, someday, with a reply that describes the drawing">
  <img src="docs/media/attach.png" width="32%" alt="An attachment in the replies panel with Ask about this, a handwritten question about the longest run, and the answer">
</p>

- **Interpret Sketch.** In the Sketchbook, Ask Ink sends a picture of the page with any words it reads, and **Interpret Sketch** asks about the drawing itself.
- **Generate Art** turns the words in the typing box into a picture with OpenAI's image model, using a key on the tablet or on the Mac gateway. It is added to the replies, and your sketch stays as it was.
- **Attach** a PDF (the first 12 pages), a photo, or a text, Markdown, CSV or JSON file (the first 64 KB), then tap **Ask about this**.
- **Voice:** speak a note, then **send**, **keep** or **discard** it. Ink never listens in the background.

By default Ink asks before a sketch, photo or PDF page leaves a notebook page (the Diary sends a picture of its page when your model can read one). A model that can't read images gets the text and a note says the picture was not sent.

## The Diary

<p align="center">
  <img src="docs/media/diary.gif" width="32%" alt="The Diary: a handwritten entry fades into the page and a handwritten reply is written back, stroke by stroke">
  <img src="docs/media/diary.png" width="64%" alt="Side by side: a handwritten Diary entry, and the Diary's handwritten reply on lined paper">
</p>

One of Ink's quieter rooms, inspired by Maxime Rivest's [Riddle](https://github.com/MaximeRivest/riddle). There are no buttons to press: write, rest the pen, and your ink sinks into the page. The answer is then written back as real pen strokes, sentence by sentence, on the lines.

- **Choose who answers:** the Diary itself, a friend, a confidant, a pen pal, a mentor, or an interactive fantasy, science-fiction, romance, mystery or gothic tale. Or describe a voice in your own words.
- **It remembers.** Up to 400 pages stay on the tablet, and recent ones carry the story from page to page. Write *"what do you remember?"* for an index, or *"show me what I wrote about …"* to bring an old page back in your own handwriting.
- **Blank, lined, grid or dot paper.** Draw a big **?** for the guide. Tap with five fingers to leave.
- **Your page comes back** if it can't be sent, with a short note saying why.
- Every voice keeps replies short, and steps out of character to answer with care if an entry suggests real distress.

## The Inkwell and Memory

<p align="center">
  <img src="docs/media/memory.png" width="32%" alt="The Memory screen with one memory marked kept">
</p>

- **The Inkwell** is a journal that writes back in a calm, reflective voice, and is always open about being an AI.
- When you send a sentence like *"I prefer…"*, *"my goal…"* or *"remember that…"* from any page that isn't private, Ink keeps it as a memory on the tablet.
- Inkwell replies draw on up to eight memories from your Inkwell entries, the ones you **keep** first. Memories noted on other pages are listed but not used in replies yet.
- **The Memory screen** shows every memory with its date. Keep it, forget it, or forget them all.
- **Keep the Inkwell on this tablet** makes the whole journal offline.

## Plan and remind

<p align="center">
  <img src="docs/media/planner.png" width="32%" alt="The Planner with the week strip and two reminders: Once on Wednesday 2 December, and every Sunday">
  <img src="docs/media/home.png" width="32%" alt="Home with Continue, The Inkwell, The Diary, New page and today's reminders">
</p>

- **Reminders in plain words:** *"Remind me to take the bins out every Wednesday at 7 pm"*. Ink shows what it understood before you save.
- **From any page:** write *"Remind me…"*, tap **Ask Ink**, then confirm it under **Today**.
- **Daily, weekly or one-off.** Tick, **snooze** for 15 minutes or **remove**.
- **Exact-time alarms** that keep their clock time through daylight-saving changes, and are set again after a restart or a time-zone change.
- **Home is a calm start page:** today's date, the page you were on, the Inkwell, the Diary and up to four reminders you can tick off.
- A **Reminders & battery** card checks notifications, exact alarms and battery use, the settings BOOX needs for reminders to arrive on time.

## Research and Coding

<p align="center">
  <img src="docs/media/research.png" width="32%" alt="The Research screen with a question about why cats purr and a structured answer">
  <img src="docs/media/coding.png" width="32%" alt="The Coding screen with a prime-number script, its output and a handwritten explanation">
</p>

- **Research:** ask a question and get a short, structured answer, kept with the page you last had open. On its own it doesn't browse the web; through the Mac gateway the model can search.
- **Coding:** a small code pad with **run**, **explain** and **review**. Through the Mac gateway, **run** really executes Python in a sandbox. Straight from the tablet, the AI traces the output, as in the screenshot.

## Your AI, your choice

<p align="center">
  <img src="docs/media/switcher.png" width="32%" alt="The AI model list opened from Home, listing several local models with one ticked">
  <img src="docs/media/ai-setup.png" width="32%" alt="AI setup: Free AI, My own API key, Both, Not now">
</p>

- **Free AI, no card:** Groq, Cloudflare Workers AI, OpenRouter's free models, Google Gemini's free tier, or Ollama on your Mac. Each is labelled with its limits and what it does with what you send.
- **Your own key:** Claude, GPT, DeepSeek, Qwen or Gemini. Requests go straight from the tablet to the provider.
- **A model on your own computer:** any OpenAI-compatible server on your network, such as LM Studio, llama.cpp, Ollama or oMLX.
- **Both:** a free service for everyday pages, and your paid key for Coding and for photos the free one can't read.
- **Switch in one tap** from Home, a page's menu or the Diary's menu. The list shows every service with a key and every model your local server offers (or, through the Mac gateway, each provider the Mac holds keys for). Each service remembers its own model name.
- **Never a silent fallback.** If the service you picked can't answer, Ink tells you; it never sends your page somewhere else.

## Private by design

<p align="center">
  <img src="docs/media/private.png" width="32%" alt="A page marked private, with the message Blocked by Privacy settings after Ask Ink">
</p>

- **Private pages** are never sent to an AI, never used as context for other pages, never searched and never turned into memories.
- **Keep the Inkwell on this tablet** keeps your whole journal offline.
- **Ask before sending pictures** is on by default for notebook sketches, photos and PDF pages. The Diary sends a picture of its page when your model can read one.
- **A monthly spending limit** (20 USD by default) and a **Recently sent to an AI** list naming the service that got each page.
- **API keys are encrypted** on the tablet, never put in backups, and Android cloud backup is off for Ink.
- **Voice** goes through the tablet's speech service, which may send the audio to its provider, even on a private page.

## Backup, no lock-in

- **Export** everything to one ZIP, saved wherever you like: notebooks, every stroke as vectors with pressure and tilt, replies, attachments, memories, reminders and Diary pages.
- **A readable copy** (`readable-export.md`) inside every ZIP turns your handwriting into plain text you can open anywhere. Private pages are marked.
- **Restore merges:** it adds what is missing and keeps your existing edits. A page private in either copy stays private.
- Keys are never in the ZIP. It does contain your private pages, so keep it somewhere safe.

## Optional Mac gateway

You don't need it: Ink talks to AI services directly from the tablet. The gateway is for people who would rather keep their API keys on a Mac, or want the AI to use tools.

[`gateway/`](gateway) is a small Node.js server (Node 22 or later, no dependencies). It:

- keeps provider keys on the Mac, and pairs with the tablet using a secret you generate;
- lets tool-using models (Claude, GPT, DeepSeek, Qwen and local servers that support tools, but not Gemini or Ollama) **search the web** and **run Python** in a macOS sandbox with no network and no file access. Only if you allow it can they read files in one folder (or, at the `mac_full` level, anywhere your Mac user can); credential files are refused at every level;
- shows each tool on the page as it runs, and **Stop** cancels the work on the Mac too;
- keeps finished replies, so the tablet can **recover a reply** after losing its connection without asking again;
- supports optional TLS with a publicly trusted certificate.

To try it, copy `gateway/config.example.txt` to `gateway/gateway.conf` (git-ignored), set `INK_GATEWAY_TOKEN` (for example from `openssl rand -hex 32`) and at least one provider key, then run `cd gateway && npm start`.

As written, the template keeps the gateway on this Mac (127.0.0.1). The tablet reaches it over USB: run `adb reverse tcp:8787 tcp:8787` and use `http://127.0.0.1:8787` as the address. To reach it over Wi-Fi instead, uncomment `INK_GATEWAY_HOST=0.0.0.0`. Anything on that network can then connect, and without TLS the pairing code and your pages travel unencrypted, so do this only on a network you trust, or set up TLS. On the tablet, open **Settings → AI & models**, choose **Through my Mac**, and enter the address and pairing code (your `INK_GATEWAY_TOKEN`). A launchd file, `gateway/com.neonboox.ink.gateway.plist`, can keep it running; edit the paths inside it first.

## Install in 3 steps

1. **Download** `Ink-BOOX-v0.1.2.apk` from the [latest release](https://github.com/rzkowskii/Ink-BOOX/releases/latest).
2. **Install it** on the tablet. Copy the file over and tap it (allow installs from that app when asked), or use `adb install Ink-BOOX-v0.1.2.apk`. The older `Ink-v1.x` APK files in the repository root are earlier builds, superseded by the latest release.
3. **Open Ink** and choose how it should think: Free AI, your own key, both, or not now.

For reminders that fire on time, set Ink's battery use to *Unrestricted* and keep it out of BOOX App Freeze. The full walkthrough, with free keys and updates, is in **[docs/INSTALL.md](docs/INSTALL.md)**.

## Using Ink

- **Home** has Continue, The Inkwell, The Diary and New page, with Today, Coding and Research below, and Notebooks, Style and Settings at the bottom.
- **On a page,** write and tap **Ask Ink**. The reply opens beside the page in landscape and below it in portrait. Tap *hide* to have the whole page back.
- **The page header** has *sketch*, *voice*, *attach* and *type*. The **•••** menu has paper, bookmark, the AI model, *Mark page private* and Settings.
- **In the Diary,** write and rest the pen. Draw a big **?** any time for the guide.
- **Not sure what the pen can do?** Open **Settings → Pen help**.

The full guide is in **[docs/USER_GUIDE.md](docs/USER_GUIDE.md)**.

## Build from source

You need **JDK 21**, the **Android SDK** (platform 34) and **Gradle 8.10**. The repo has no Gradle wrapper.

```bash
git clone https://github.com/rzkowskii/Ink-BOOX.git
cd Ink-BOOX

export JAVA_HOME=/path/to/jdk-21                       # or let the script find JDK 21 itself
export ANDROID_HOME=/path/to/android-sdk                # with platform 34
export GRADLE=/path/to/gradle-8.10.2/bin/gradle         # or put `gradle` on your PATH

./scripts/build-and-install.sh debug     # com.neonboox.ink.debug: a test build with its own data
./scripts/build-and-install.sh perf      # com.neonboox.ink.perf: release code (R8), debug-signed, for checking pen speed
./scripts/build-and-install.sh release   # com.neonboox.ink: the real app, signed with your own key
```

You only need the exports the script can't work out. Without them it looks for JDK 21 with `/usr/libexec/java_home` or Homebrew's `openjdk@21`, for the SDK in `ANDROID_SDK_ROOT`, `~/Library/Android/sdk` or `~/Android/Sdk`, and for `gradle` on your PATH. To keep these paths out of your shell, copy `scripts/toolchain.local.sh.example` to `scripts/toolchain.local.sh` (git-ignored).

Every build also runs the unit tests. Nothing is installed unless you add `install`, for example `./scripts/build-and-install.sh debug install`, which installs over USB debugging (adb) and opens the app.

**Release signing.** A release build needs your own key, described in `android/keystore.properties` (git-ignored). Run `./scripts/generate-signing-key.sh` once: it creates a private keystore outside the repo and writes that file. Back up both. Sign every update with the same key. Android only updates an app signed with the same key, and uninstalling an app deletes its notebooks. An APK you sign yourself cannot update the official release, so export a backup before you switch.

**Gateway tests:** `cd gateway && npm test`.

| Folder | What is in it |
| --- | --- |
| `android/` | The app: Kotlin and Jetpack Compose, package `com.neonboox.ink` |
| `gateway/` | The optional Mac gateway (Node.js) |
| `scripts/` | Build, signing-key and benchmark scripts |
| `docs/` | Install guide, user guide, screenshots and recordings |

## How it works

```mermaid
flowchart LR
  pen["Pen on the screen"] --> hw["BOOX hardware ink"]
  hw --> save["Stroke saved on the tablet as vector ink"]
  ask["You tap Ask Ink or type, or write send"] --> mlkit["ML Kit reads the new ink, on the tablet"]
  save -.-> mlkit
  mlkit --> check{"Privacy and spending checks"}
  check -->|straight from the tablet| direct["Free service, your own key, or a model on your computer"]
  check -->|through my Mac| gw["Ink gateway: keys, web search, sandboxed Python"]
  direct --> reply["Reply shown in handwriting beside the page"]
  gw --> reply
```

Handwriting is only read when you ask: by tapping **Ask Ink**, by **type**, or by writing *send*. The Diary takes its own path: it sends the text it read, plus a grey-scale picture of the page when your model can read images, and draws the reply as pen strokes on the page.

More detail, including the pen and e-ink refresh path and the provider matrix: [ARCHITECTURE.md](ARCHITECTURE.md).

## Known limitations

- **Tested on the BOOX Tab Ultra C Pro only.** Other BOOX models are untested. On other Android tablets, Ink should fall back to standard pen input, but that is untested too.
- **Handwriting recognition is English only.**
- **Notebooks and pages can't be renamed or deleted yet,** and bookmarked pages can't be listed yet (a page can be bookmarked from its menu).
- **Search only finds handwriting you have asked Ink about.** Ink you never sent can't be found, and private pages are never indexed.
- **The pen tool, colour and width, and "Draw with a finger too", reset when Ink restarts.**
- **The spending limit is an estimate.** It prices every notebook, Research and reply request at the same rate, free and local ones included, so free-only users may prefer *no limit*. The Diary, Coding and Generate Art are not counted yet.
- **Research doesn't browse the web** unless you use the Mac gateway, so check any source it names.
- **The Coding pad isn't saved** when Ink closes.
- **Pencil ink can shift slightly when you lift the pen,** and so can the fountain-style pen the Diary writes with. The default Pen matches exactly.
- **Restoring a backup reads the whole ZIP into memory,** so a very large backup needs a lot of free memory.
- **Reminders can't fire while the tablet is off.**

## Credits

- **The Diary** is inspired by and adapted from [Riddle](https://github.com/MaximeRivest/riddle) by Maxime Rivest (MIT License).
- **ONYX BOOX SDK** (pen and device libraries) by ONYX International, for hardware ink and e-ink screen modes.
- **Google ML Kit Digital Ink Recognition** for on-device handwriting recognition.
- **Caveat** and **Dancing Script** fonts, under the SIL Open Font License 1.1.
- **AndroidHiddenApiBypass** (hiddenapibypass) by LSPosed, which lets the ONYX SDK reach the BOOX firmware.
- AndroidX, Jetpack Compose, Room, OkHttp and Kotlin coroutines.

Full list and licences: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## License

Ink is free software under the **GNU General Public License v3.0**, with an additional permission (a linking exception) that allows it to be combined with the proprietary ONYX SDK and Google ML Kit. See [LICENSE](LICENSE).

BOOX and ONYX are trademarks of their owners. Ink is an independent project and is not affiliated with or endorsed by ONYX International.
