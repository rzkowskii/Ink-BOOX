<h1 align="center">Ink for BOOX</h1>

<p align="center">
  <b>A handwriting-first notebook that writes back.</b><br>
  Write with the pen on a BOOX Tab Ultra C Pro. Ink reads your handwriting and answers in ink.
</p>

<p align="center">
  <a href="https://github.com/rzkowskii/Ink-BOOX/releases/latest"><img src="https://img.shields.io/badge/release-v0.1.1-1B3B6F" alt="Release v0.1.1"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0%20with%20linking%20exception-1B3B6F" alt="License: GPL-3.0 with a linking exception"></a>
  <img src="https://img.shields.io/badge/device-BOOX%20Tab%20Ultra%20C%20Pro-1B3B6F" alt="Device: BOOX Tab Ultra C Pro">
  <img src="https://img.shields.io/badge/Android-8.0%2B-1B3B6F" alt="Android 8.0 or later">
</p>

<p align="center">
  <img src="docs/media/diary.gif" width="45%" alt="The Diary: a handwritten entry fades into the page and a handwritten reply appears, stroke by stroke">
  &nbsp;&nbsp;
  <img src="docs/media/notebook.gif" width="45%" alt="A notebook page: handwritten notes and a sketch, then an Ask Ink reply in handwriting">
</p>
<p align="center">
  <sub>Left: the Diary drinks your ink and writes back. Right: a notebook page and its Ask Ink reply. Both recordings are sped up.</sub>
</p>

<p align="center">
  <a href="https://github.com/rzkowskii/Ink-BOOX/releases/latest"><b>Download v0.1.1</b></a>
  &nbsp;·&nbsp;
  <a href="docs/media/ink-tour.mp4"><b>Watch the 51-second tour</b></a>
  &nbsp;·&nbsp;
  <a href="docs/INSTALL.md">Install guide</a>
  &nbsp;·&nbsp;
  <a href="docs/USER_GUIDE.md">User guide</a>
</p>

---

## What is Ink?

Ink is a notebook app for the BOOX Tab Ultra C Pro colour e-ink tablet. You write with the pen, as on paper. When you want help, tap **Ask Ink**: the tablet reads your handwriting, sends the text to the AI you chose, and the answer comes back in a handwriting style on the page.

It also has **the Diary**, a quiet page that answers you. Write an entry and rest your pen. Your ink sinks into the page, and a reply is written back, stroke by stroke.

Ink works without AI too. Notebooks, search, reminders and backups all work offline, and your pages are stored on the tablet. You decide what is sent, and pages you mark private are never sent to an AI.

Version 0.1.1 is the current release (0.1 was the first). It is built and tested on one tablet, the BOOX Tab Ultra C Pro.

## Features

### Writing and the pen

- **Fast hardware ink.** On BOOX, the ONYX pen SDK draws each stroke straight onto the e-ink panel while you write.
- **Pen and Pencil.** The Pen gives steady ink. The Pencil gives graphite that shades when you tilt it.
- **Four ink colours** (black, blue, red, green), saturated so they still read on the colour e-ink screen, and **three widths**.
- **Erase** with the back of the pen, by holding the side button, or with the Eraser tool.
- **Select** by drawing round some ink. Then move it, erase it, or ask about it.
- **Undo and Redo.** One erase gesture is one undo step.
- **Paper** in lined, blank, grid or dots, on warm cream or pure white.
- **Sketchbook** mode with zoom and move.
- **One-tap Refresh** clears e-ink ghosting.
- **Palm-friendly.** Only the pen draws, unless you turn on finger drawing.

### Ask Ink

- Write a question and tap **Ask Ink**. Your handwriting is read on the tablet, and the text it reads is what goes to your AI.
- **Switch AI model in one tap** from Home, a page's menu or the Diary's menu: every service with a saved key and every model on your Local Mac is listed, and each remembers its own model name.
- Replies appear in **cursive or neat print**, in blue or black ink, a sentence at a time so the screen stays calm. Code and tables stay exact.
- Each reply has quick actions: **explain**, **shorten**, **translate**, **save** to memory, **listen** (read aloud) and an **exact** text view.
- Tap **type** to check and correct what Ink read before you send it. You can also turn on "send by writing *send*".
- **Voice:** speak a note, then keep it or send it. The tablet's own speech service turns your words into text.
- **Attach** a PDF, a photo or a text file, then tap *Ask about this*.
- In the Sketchbook, **Interpret Sketch** sends a picture of the page. **Generate Art** asks OpenAI's image model to draw a picture from the words in the typing box and adds it to the page's replies; your sketch stays as it was. It needs an OpenAI key, on the tablet or on the Mac gateway.

### The Diary

- Write, then rest the pen (2.8 seconds by default, adjustable) or tap **Send**. Your ink sinks into the page, and the answer is written back in a flowing hand, on the lines if the paper is lined.
- **Choose who answers:** The Diary (calm and a little mysterious), a friend, a confidant, a pen pal, a mentor, a fantasy tale, science fiction, romance, a mystery, a gothic tale, or a voice you describe in your own words.
- **Paper:** blank, lined, grid or dots.
- **It remembers.** Ink keeps up to 400 diary pages on the tablet. Write *"what do you remember?"* for an index, or *"show me what I wrote about …"* to bring back an old page in your own handwriting.
- Draw a large **?** for the guide. Tap with five fingers to leave.
- **Your page comes back.** If a page cannot be sent, your writing returns with a short note saying why. If you leave before the answer, the page is waiting when you return, as long as Ink stays open.
- Every voice is asked to keep replies short and plain, and to step out of character and answer with care if an entry suggests real distress.

### Notebooks, the Inkwell, Planner, Research and Coding

- **Notebooks:** as many as you like, with pages, bookmarks and search. Search finds pages by title, by handwriting Ink has read, and by replies.
- **The Inkwell:** a journal that remembers. When something you send from the Inkwell says things like *"I prefer…"* or *"remember that…"*, Ink keeps it as a memory on the tablet, and the Inkwell draws on those memories when it replies. The Memory screen shows every one, and you can keep or forget each, or forget them all. (Notes from other notebooks also show on the Memory screen, but aren't used in replies yet.)
- **Planner:** your week at a glance, and reminders in plain words, such as *"Remind me to take the bins out every Wednesday at 7 pm"*. Reminders can be daily, weekly or one-off, can be snoozed, and are set again after a restart or a time zone change.
- **Research:** ask a question and get a short, structured answer from your AI model.
- **Coding:** a small code pad with **run**, **explain** and **review**. With the Mac gateway, the model can run Python in a locked-down sandbox. Without it, the model traces the code for you.

### Privacy

- **Private pages** are never sent to an AI, never used as conversation history and never recalled as memory.
- **Keep the Inkwell on this tablet** keeps your whole journal offline.
- **Ask before sending pictures** is on by default.
- A **monthly spending limit** (20 USD by default) stops notebook, Research and reply requests once Ink's estimate reaches it, and a short list shows those recent requests. Diary, Coding and Generate Art requests are not counted or listed yet.
- **Voice** is turned into text by the tablet's speech service, which may send the audio to its provider (often Google), even on a private page.
- **API keys** are stored encrypted on the tablet and never go into backups. Android's cloud backup is turned off for Ink.
- With no AI set up, Ink is still a complete offline notebook.

### Backup

- **Export** everything to one ZIP file, saved wherever you like: notebooks, strokes, replies, attachments, Inkwell memories, reminders and Diary pages, plus a readable Markdown copy.
- **Restore** adds what is missing and keeps your existing edits. A page marked private in either copy stays private.
- Keys are never in the ZIP. It does contain your private pages, so keep it somewhere safe.

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/media/home.png" width="100%" alt="Home screen with Continue, The Inkwell, The Diary and New page"><br>
      <sub><b>Home</b>: continue writing, or open the Inkwell or the Diary</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/media/notebook.png" width="100%" alt="A handwritten Weekend ideas page with a blue harbour sketch and an Ask Ink reply"><br>
      <sub><b>A notebook page</b> with its Ask Ink reply</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/media/style.png" width="100%" alt="Style and paper settings"><br>
      <sub><b>Style &amp; paper</b>: paper, reply handwriting, ink colour</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <img src="docs/media/diary-menu.png" width="100%" alt="The Diary menu with paper types and the list of voices"><br>
      <sub><b>Diary menu</b>: paper, and who answers</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/media/ai-setup.png" width="100%" alt="AI setup: Free AI, My own API key, Both, Not now"><br>
      <sub><b>AI setup</b>: free AI, your own key, both, or not now</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/media/pen-help.png" width="100%" alt="Pen help screen"><br>
      <sub><b>Pen help</b>: what the pen can do</sub>
    </td>
  </tr>
  <tr>
    <td align="center" colspan="3">
      <img src="docs/media/diary.png" width="90%" alt="Side by side: a handwritten Diary entry and the Diary's handwritten reply on lined paper"><br>
      <sub><b>The Diary</b>: an entry (left) and the reply it writes back on lined paper (right)</sub>
    </td>
  </tr>
</table>

## How it works

```mermaid
flowchart LR
  pen["Pen on the screen"] --> hw["ONYX hardware ink"]
  hw --> save["Stroke saved on the tablet"]
  save --> mlkit["ML Kit reads the handwriting, on the tablet"]
  mlkit --> ai{"Your AI"}
  ai -->|free tier| free["Groq, Cloudflare, OpenRouter, Gemini"]
  ai -->|your key| paid["Claude, GPT, DeepSeek, Qwen, Gemini"]
  ai -->|your Mac| mac["Ollama, LM Studio, llama.cpp, or the Ink gateway"]
  free --> reply["Reply written back as handwriting"]
  paid --> reply
  mac --> reply
```

**The pen.** On BOOX, Ink hands the pen to the ONYX SDK, so the firmware draws each stroke directly on the e-ink panel. When you lift the pen, Ink saves the stroke as vector points and draws it on its own page surface. That surface sits apart from the app's menus, so recognition, network calls and saving never hold up the pen. To reach the BOOX firmware, Ink lifts Android's hidden-API restriction when it starts. If that fails, Ink draws through standard Android pen input, which is slower. **Settings → Pen & screen** shows *fast pen (BOOX hardware ink)* once the fast path is really working.

**Handwriting recognition.** Google ML Kit Digital Ink Recognition runs on the tablet. Its English model downloads once, and recognition then works offline. On notebook pages, the text it reads is what goes to the AI. Pictures go only from the Sketchbook and from photo or PDF attachments (Ink asks first, unless you turn that off), and from the Diary, which sends a grey-scale picture of the page when your model can read images.

**AI providers.** The first time you open Ink, a short setup offers four paths:

- **Free AI:** Groq, Cloudflare Workers AI, OpenRouter's free models, Google Gemini's free tier, or Ollama on your Mac. No card needed. The wizard shows each service's limits and what it does with your data.
- **My own API key:** Claude, GPT, DeepSeek, Qwen or Gemini. Requests go straight from the tablet to the provider.
- **Both:** the free service for everyday pages, your paid key for Coding and for photos the free one cannot read.
- **Not now:** write offline, and set up AI later in **Settings → AI setup**.

You can also point Ink at a model on your own Mac (LM Studio, llama.cpp or Ollama), or at the optional Mac gateway below.

**Replies in handwriting.** On notebook pages, replies are set in a handwriting typeface (Dancing Script for cursive, Caveat for print) and appear a sentence at a time, which is easier on e-ink. The Diary goes further: it turns each sentence into pen strokes and writes them on the page one by one, as if by hand.

More detail: [ARCHITECTURE.md](ARCHITECTURE.md).

## Install in 3 steps

1. **Download** `Ink-BOOX-v0.1.1.apk` from the [latest release](https://github.com/rzkowskii/Ink-BOOX/releases/latest).
2. **Install it** on the tablet. Copy the file over and tap it (allow installs from that app when asked), or use `adb install Ink-BOOX-v0.1.1.apk`.
3. **Open Ink** and choose how it should think: Free AI, your own key, both, or not now.

For reminders that fire on time, set Ink's battery use to *Unrestricted* and keep it out of BOOX App Freeze. The full walkthrough, with free keys and updates, is in **[docs/INSTALL.md](docs/INSTALL.md)**.

## Using Ink

- **Home** has Continue, The Inkwell, The Diary and New page, with Today, Coding and Research below, and Notebooks, Style and Settings at the bottom.
- **On a page,** write and tap **Ask Ink**. The reply opens beside the page in landscape and below it in portrait. Tap *hide* to have the whole page back.
- **The page header** has *sketch*, *voice*, *attach* and *type*. The **•••** menu has paper, bookmark, *Mark page private* and Settings.
- **In the Diary,** write and rest the pen. Draw a big **?** any time for the guide.
- **Not sure what the pen can do?** Open **Settings → Pen help**.

The full guide is in **[docs/USER_GUIDE.md](docs/USER_GUIDE.md)**.

## Optional Mac gateway

You don't need it. Ink talks to AI services directly from the tablet. The gateway is for people who would rather keep their API keys on a Mac.

[`gateway/`](gateway) is a small Node.js server (Node 22 or later, no dependencies). It:

- keeps provider keys on the Mac, and pairs with the tablet using a secret you generate;
- streams replies, and keeps finished ones so the tablet can **recover a reply** after losing its connection;
- lets tool-using models such as Claude and GPT search the web and run Python in a macOS sandbox with no network and no file access, and, only if you allow it, read files in one folder (or, at the `mac_full` level, anywhere your Mac user can);
- supports optional TLS with a publicly trusted certificate.

To try it, copy `gateway/config.example.txt` to `gateway/gateway.conf` (git-ignored), set `INK_GATEWAY_TOKEN` (for example from `openssl rand -hex 32`) and at least one provider key, then run `cd gateway && npm start`.

As written, the template keeps the gateway on this Mac (127.0.0.1). The tablet reaches it over USB: run `adb reverse tcp:8787 tcp:8787` and use `http://127.0.0.1:8787` as the address. To reach it over Wi-Fi instead, uncomment `INK_GATEWAY_HOST=0.0.0.0`. Anything on that network can then connect, and without TLS the pairing code and your pages travel unencrypted, so do this only on a network you trust, or set up TLS. On the tablet, open **Settings → AI & models**, choose **Through my Mac**, and enter the address and pairing code (your `INK_GATEWAY_TOKEN`). A launchd file, `gateway/com.neonboox.ink.gateway.plist`, can keep it running; edit the paths inside it first.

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

## Known limitations

- **Pencil ink can shift slightly when you lift the pen,** and so can the fountain-style pen the Diary writes with. Ink redraws the stroke in its own style after the hardware ink. The default Pen matches exactly.
- **Restoring a backup reads the whole ZIP into memory,** so a very large backup needs a lot of free memory. Export does not have this limit.
- **Research asks your AI model once and does not browse the web,** so check any source it names. (With the Mac gateway, Claude and GPT can use its web search tool.)
- **Tested on the BOOX Tab Ultra C Pro only.** Other BOOX models are untested. On other Android tablets, Ink uses standard pen input.
- **Ink cannot delete a notebook yet.**
- **Handwriting recognition is English only.**
- **Reminders cannot fire while the tablet is off.**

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
