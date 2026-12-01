# Ink user guide

Ink is a paper notebook that can write back. You write with the pen, and when you want an answer, Ink reads your handwriting and replies in handwriting of its own. Everything you write stays on the tablet unless you choose to send it.

If you haven't installed Ink yet, start with the [Install guide](INSTALL.md).

**On this page**

1. [Home](#1-home)
2. [Notebooks and pages](#2-notebooks-and-pages)
3. [The dock](#3-the-dock)
4. [Asking Ink](#4-asking-ink)
5. [The Diary](#5-the-diary)
6. [The Inkwell and Memory](#6-the-inkwell-and-memory)
7. [Today: planner and reminders](#7-today-planner-and-reminders)
8. [Research and Coding](#8-research-and-coding)
9. [Style & paper](#9-style--paper)
10. [AI setup and models](#10-ai-setup-and-models)
11. [Privacy & locks](#11-privacy--locks)
12. [Backup & sync](#12-backup--sync)
13. [Good to know](#13-good-to-know)

---

## 1. Home

<img src="media/home.png" width="360" alt="Home screen with Continue, The Inkwell, The Diary and New page">

Home is where every session starts. It shows today's date and a short greeting (add your name in **Style** and Ink greets you by name).

- **Continue** takes you to your current page. The line underneath shows which notebook and page that is.
- **The Inkwell** opens your personal journal. See [section 6](#6-the-inkwell-and-memory).
- **The Diary** opens the page that writes back. See [section 5](#5-the-diary).
- **New page** adds a fresh page to your current notebook and opens it.
- **Today** opens the planner. Your next few reminders are listed underneath, with a box to tick when they're done.
- **Coding** and **Research** are two small extra tools. See [section 8](#8-research-and-coding).

Along the bottom you'll find **Notebooks**, a quiet status line (*all saved*, and how Ink is connected to AI, or *offline*), **refresh**, **Style** and **Settings**.

## 2. Notebooks and pages

<img src="media/notebook.png" width="360" alt="A handwritten Weekend ideas page with a blue harbour sketch and an Ask Ink reply">

Ink starts you off with three notebooks: **Notebook**, **The Inkwell** and **Sketchbook**.

**The page header** runs along the top of every page:

- The **house** icon takes you Home. Next to it is the notebook's name.
- **sketch** opens the Sketchbook. In the Sketchbook the same link says **notebook** and takes you back to the main Notebook.
- **voice**, **attach** and **type** are ways to ask Ink. See [section 4](#4-asking-ink).
- **‹ page 2 of 5 ›** turns the pages. Tap the arrows to go back and forward.
- **+ new page** adds a page at the end of the notebook and opens it.
- On the right: the **open book** icon opens the Diary, the **ink drop** icon switches to the Inkwell (tap it again to come back), the **notebook** icon opens all your notebooks, and **…** opens the page menu.

**The page menu (…)** has:

- **Paper**: lined, blank, grid or dot.
- **Bookmark page** / **Remove bookmark**.
- **Mark page private** / **Clear private flag**. A private page is never sent to any AI. A small *private* badge shows in the header while you're on it. See [section 11](#11-privacy--locks).
- **Settings**.

**Your notebooks.** Tap the notebook icon in the header, or **Notebooks** on Home. You'll see each notebook with its number of pages. Tap one to open its latest page.

- **New notebook:** tap **+ new notebook**, type a name and tap **Create**. Ink opens its first page.
- **Search:** type in the box at the top. Ink looks through the text it knows: what it read from your handwriting when you asked about it, its replies, and attached files.

**The Sketchbook and zoom.** In the Sketchbook a small bar sits at the bottom left of the page:

- **Move**: drag the page around with the pen or a finger.
- **Zoom out** and **zoom in**. The zoom-in button shows the current size, from 60% to 300%.
- **Fit**: appears once you've zoomed, and puts the page back to normal.

Pick **Pen** in the dock to go back to drawing after you move.

Everything you write is saved as you go. There's no save button for pages.

## 3. The dock

The dock is the row of tools under the page. Every tool has its name underneath, and the one in use is filled black.

**Tools**

- **Pen**: steady, even ink. This is the default.
- **Pencil**: graphite-like lines. Tilt the pen to shade.
- **Eraser**: rub out ink. You don't have to pick it, though. You can also turn the pen over and **rub with its back end**, or **hold the side button while you write**.
- **Select**: draw a loop around some ink to select it. While you're using the pen or pencil, you can also hold the pen's **second side button** and draw the loop. A bar appears with the number of strokes selected:
  - **ask** reads the selected ink so you can check it and send it.
  - **erase** removes it.
  - **dismiss** lets it go.
  - To move it, press inside the selection and drag (with **Select** on, or while holding the second side button).

**Colour and width**

Four ink colours, **black**, **blue**, **red** and **green**, and three widths, **fine**, **medium** and **bold**. The colours are fully saturated on purpose, because the colour screen mutes colour quite a lot. If you were erasing or selecting, picking a colour or width switches you back to the pen.

**Undo, Redo, Refresh**

- **Undo** and **Redo** step back and forward through your changes on this page. One erase gesture counts as one step. The history starts fresh each time you open a page.
- **Refresh** clears e-ink ghosting with one full flash. Use it whenever the page looks smudgy.

**Ask Ink**

The black **Ask Ink** button sends what you've written. See the next section.

You'll find a short version of all this in **Settings → Pen help**.

<img src="media/pen-help.png" width="360" alt="The Pen help screen: write, erase, select, undo, Ask Ink and the Diary">

## 4. Asking Ink

Ink needs an AI service for this part. If you skipped AI setup, see [section 10](#10-ai-setup-and-models).

### Ask Ink

1. Write your question or note with the pen.
2. Tap **Ask Ink**.

Ink reads your handwriting on the tablet, then sends the text. While you stay on a page, Ask Ink only sends ink you haven't sent yet, so you can keep adding to the page and ask again. If you leave the page and come back, it reads the whole page again, so draw round just the new part with **Select** first. If you've selected some ink with **Select**, only that part is sent. If there's nothing new on the page, Ink opens the typing box instead.

While Ink is writing its answer, the button says **Stop**. Tap it to stop the reply.

A thin bar at the top of the page tells you what's happening, like *Reading handwriting…*. It offers **cancel** while a request is running, and **dismiss** for messages. Messages clear themselves after a few seconds.

**Send by writing "send".** If you'd rather not reach for the button, turn on **Send by writing "send"** in **Style**. Finish a note with the word *send*, pause, and Ink sends it.

**In the Sketchbook**, Ask Ink sends a picture of the whole page along with the words it can read. If **Ask before sending pictures** is on (it is, at first), Ink checks with you first: tap **Confirm & Send**. If Ink can't find any words in a drawing, it opens the typing box, where **Interpret Sketch** sends the picture.

### type: check or type your question

Tap **type** in the header. Ink reads all the handwriting on the page (or just your selection) and puts the text in a box, so you can fix any misread words before you send. You can also type a question from scratch. Then tap **Send**.

In the Sketchbook this bar has two more buttons:

- **Interpret Sketch** sends a picture of your page with your question.
- **Generate Art** asks OpenAI's image model to draw a picture from the words in the box. The picture is added to the page's replies, and your own sketch stays as it was. It needs an OpenAI key, or the optional Mac gateway.

### voice

Tap **voice** and speak. The first time, Android asks for the microphone. You'll see your words as you talk. Tap **stop** when you're done, then:

- **send**: save the words with this page's replies and ask Ink about them.
- **keep**: save the words with the page without asking.
- **discard**: throw them away.

Voice uses the tablet's speech recognition service. It turns your speech into text, and it may send the audio to its provider (for example Google) to do so, even on private pages and even if you then tap **keep**. If the tablet doesn't have such a service, Ink tells you.

### attach

Tap **attach** to add a PDF, a picture or a text file. Ink adds up to the first 12 pages of a PDF, each as a picture, and uses up to the first 64 KB of a text file. Attachments appear in the replies panel.

Under an attachment, tap **Ask about this**. Type a question, or just tap **Send** for a summary.

### The replies panel

Replies appear in a panel at the bottom of the page in portrait, or down the right-hand side in landscape. They're written in Ink's handwriting style, which you can change in **Style**. Along the top of the panel:

- **latest** jumps to the newest reply.
- **full page** spreads the replies over the whole page. **smaller** puts them back.
- **hide** puts the panel away so the whole page is free for writing. A **show replies** tab stays at the bottom right. A new reply brings the panel back by itself.

You can't write under the panel, so hide it when you need the space.

**Reply options.** Tap **⋯** under a reply for:

- **explain**: ask Ink to explain the reply more clearly.
- **shorten**: ask for it in two crisp sentences.
- **translate**: into English, or into French if it's already English.
- **save**: keep the start of the reply in Memory. See [section 6](#6-the-inkwell-and-memory).
- **listen**: read it aloud with the tablet's text-to-speech. Tap **stop** to end.
- **exact**: show the reply in plain typed letters, handy for code or numbers. **ink** switches back.

You can also press and hold reply text to select and copy it.

### What Ink sends

When you ask, Ink sends your question plus a little context: recent questions and replies from the last few pages of the same notebook, so the AI knows what you've been talking about. Private pages are always left out. In the Inkwell, it also sends a few of your saved memories.

You can see a short list of recent notebook and Research requests in **Settings → AI & models**, under **Recently sent to an AI**.

## 5. The Diary

<img src="media/diary.png" width="700" alt="Side by side: a handwritten Diary entry and the Diary's handwritten reply on lined paper">

The Diary is a quieter place, with almost nothing to tap. You write, you rest the pen, and the page drinks your ink and answers in a flowing hand.

Open it from **Home → The Diary**, or with the open-book icon in any page header.

**Writing to the Diary**

1. Write anywhere on the page.
2. Rest the pen. After a short pause your ink fades into the paper, and the reply writes itself on the page. On lined paper it writes on the lines.
3. The reply stays for a few seconds and then fades. Touch the pen to the page to start again.

Don't want to wait for the pause? Tap **Send** at the bottom right.

Changed your mind while the ink is fading? Touch the pen to the page and your writing comes back.

The header shows what's happening: *ready*, *pause to send…*, *drinking ink…*, *thinking…*, *answering…*, *touch pen to write*.

You can change the length of the pause in **Style → The Diary → Pause before the page answers**, from 1.5 to 5 seconds. It starts at 2.8 seconds.

**In the header**

- The **house** icon takes you Home.
- The name of whoever is answering (at first, **the diary**) opens the Diary menu.
- **memories** writes a short list of past moments on the page.
- **clear** wipes the page so you can start again.
- On the right: **?** shows the guide, **refresh** clears ghosting, and **…** opens the menu.

**Pen tricks in the Diary**

- **Erase:** turn the pen over and use its back end.
- **Guide:** draw a big **?** on its own and rest the pen.
- **Leave:** tap the page with five fingers at once, quickly, to go Home.
- **Remember a page:** write *show me what I wrote about …* (for example, *show me what I wrote about the sea*). The Diary finds the closest page and writes it out again in your own handwriting, with its date and the reply it gave.
- **List memories:** write *what do you remember?*

These commands work when they start the page and are short.

<img src="media/diary-menu.png" width="360" alt="The Diary menu with paper types and the list of voices">

**The Diary menu (…)**

- **Paper**: blank, lined, grid or dot. The Diary has its own paper choice, separate from your notebooks. It starts blank.
- **Who answers**: choose a voice.
  - **The Diary**: an enchanted diary. Calm, timeless, a little enigmatic. This is the default.
  - **A friend**: warm, easy-going, on your side.
  - **A confidant**: a discreet listener who never judges.
  - **A pen pal**: a friend far away who writes back with news of their own.
  - **A mentor**: wise, practical, encouraging.
  - **Fantasy tale**: a sorcerer's grimoire, and you are the hero.
  - **Science fiction**: a starship's log answers from the far future.
  - **Romance**: a tender, old-fashioned love letter.
  - **Mystery**: a detective who treats your page as a clue.
  - **Gothic tale**: a candle-lit house with secrets.
  - **My own**: write who answers in your own words, then tap **Save my voice**. For example: *"You are my grandmother, writing from her kitchen in 1962…"*
- **Memories**, **Settings** and **Close**.

Whichever voice you choose, the Diary is asked to keep replies short (usually one to three sentences) and in plain prose. It is also asked to step gently out of character if you seem to be in real distress, and to encourage you to reach out to someone you trust or to local emergency help. These are instructions to the AI, not guarantees: a voice you write yourself, or a small or local model, may not always follow them.

**Diary memories.** With **Keep diary pages** on (in **Style**), Ink keeps up to 400 Diary pages on the tablet so the Diary can remember them. It also sends the last few kept pages along with a new one, so the Diary can follow the thread. You can delete all kept pages in **Style**. It asks you to tap twice.

**Nothing gets lost.** If you leave the Diary before it answers, your page is waiting when you come back, as long as Ink is still open. If a reply can't be sent, your writing comes back with a short note saying why. Fix the problem and tap **Send**.

The Diary needs an AI service to answer. The guide, **memories** and *show me what I wrote about…* work without one.

## 6. The Inkwell and Memory

The Inkwell is a notebook for personal writing, the kind of thing you'd put in a journal. When you ask Ink there, it answers as a calm correspondent and draws on what it has learned about you from earlier Inkwell entries. It's asked to always be honest that it's an AI.

Open it from **Home → The Inkwell**, or tap the ink-drop icon in a page header. Tap the icon again to go back to your Notebook.

**How Ink learns.** When you ask Ink about a page, it notes sentences that include phrases like *I prefer*, *I like*, *remember that*, *my goal*, *I am working on* or *I want to*. It never notes anything from a private page. You can also **save** part of any reply (see [Reply options](#the-replies-panel)). Only memories that come from Inkwell pages are used in Inkwell replies. Ones noted or saved in other notebooks are listed on the Memory screen but not used yet.

**The Memory screen** shows everything Ink has noted. Open it with **memory** in the Inkwell header, or **Settings → Memory**. It all stays on the tablet.

- **keep** marks a memory as important, so Ink brings it up first. It then shows *kept ✓*.
- **forget** deletes a memory. Tap it twice to be sure.
- **forget all** deletes every memory. It also asks for a second tap.
- **back up notebooks** saves a backup inside Ink. See [section 12](#12-backup--sync).

Want the Inkwell to stay entirely private? Turn on **Keep the Inkwell on this tablet** in **Settings → Privacy & locks**. Then nothing in the Inkwell is ever sent to an AI.

## 7. Today: planner and reminders

Tap **Today** on Home to open the planner. It shows the current week, with today marked.

**Add a reminder.** Type into the box, for example:

> Remind me to take the bins out every Wednesday at 7 pm

Ink shows what it understood underneath, such as *Repeats weekly • Next: …*. If it looks right, tap **Save**. In your list, each reminder then reads in plain words, such as *Once · Wed 2 Dec, 10:00 AM* or *Every Sunday · next Sun 6 Dec, 9:00 AM*.

Ink understands:

- **Times** like *7 pm*, *7:30pm* or *19:00*. With no time, it uses 9 am.
- **Days:** *tomorrow*, or a weekday such as *Friday*.
- **Repeats:** *every Monday* (or any weekday), *every day* or *daily*.

Without a day, the reminder is set for the next time that clock time comes round.

**From a page.** Start a note with *Remind me…* and tap **Ask Ink**. Ink gets the reminder ready. Open **Today** and tap **Save** to confirm it. (Your note still goes to the AI as usual.)

**Your list.** Under **Today & Lists**:

- Tick the box when it's done.
- **snooze** puts it off for 15 minutes.
- **remove** deletes it.

Reminders appear as notifications titled *Ink Reminder*. They're set again after the tablet restarts or the time zone changes.

**Keep reminders on time.** BOOX tablets freeze background apps to save battery. If reminders arrive late, open **Settings → Reminders & battery** and follow the card: allow notifications, allow exact alarms, set battery use to *Unrestricted* and turn off BOOX App Freeze for Ink. The [Install guide](INSTALL.md#5-keep-ink-awake-for-reminders) has more.

## 8. Research and Coding

Both are on the Home screen, next to **Today**.

**Research.** Type a question and tap the **tick** to send it, or the **cross** to clear it. Ink asks your AI model for a short, structured answer. It doesn't browse the web, so check any source it names before you rely on it. The answer appears under **So far**. It's also kept with the replies on the page you last had open.

**Coding.** A small code pad for quick experiments. It opens with two examples, `hello.py` and `linux.sh`. Tap a file name to switch, or **+** to add a new one. Type your code in the box, then:

- **run**: see what the code does. When you're connected straight from the tablet, the AI works out the output by reading the code (*traces via AI*). Through the optional Mac gateway, it can run Python in a sandbox (*runs in a remote sandbox*).
- **explain**: a short explanation of the code.
- **review**: suggestions and possible bugs.

If you set up **Both** in AI setup, Coding uses your paid key.

The code pad isn't saved when Ink closes, so copy anything you want to keep.

## 9. Style & paper

<img src="media/style.png" width="360" alt="Style and paper settings">

Open it from **Style** on Home, or **Settings → Style**. Make your changes, then tap **Save** at the bottom.

- **Paper**: lined, blank, grid or dots for your notebook pages.
- **Paper colour**: *Warm cream* or *Pure white*. Pure white is crisper on this colour screen, especially without the front light, and draws slightly bolder ink.
- **How Ink writes its replies**: *Cursive* or *Neat print*, in *Blue ink* or *Black ink*.
- **Reply text size**: from 16 to 32.
- **Send by writing "send"**: finish a note with the word *send* and Ink sends it. The Ask Ink button always works. Off at first.
- **Show replies word by word**: off at first, so replies appear a few words or a sentence at a time, which is calmer on e-ink.
- **Draw with a finger too**: off at first, so only the pen draws and a resting hand leaves no marks. This switch takes effect at once, and turns itself off again when Ink restarts.
- **The Diary**: the pause before the page answers, and **Keep diary pages**.
- **Your name**: used in the Home greeting. Optional.

## 10. AI setup and models

### AI setup

**Settings → AI setup** runs the same short wizard you saw on first launch. Choose **Free AI**, **My own API key**, **Both** or **Not now**. The [Install guide](INSTALL.md#4-first-launch-and-ai-setup) walks through each one.

The free services on offer:

| Service | What you need | Privacy, in short |
| --- | --- | --- |
| **Groq** | A free key | Says it doesn't train on what you send. May keep logs for up to 30 days for abuse checks. |
| **Cloudflare Workers AI** | A free Cloudflare account, an API token and your account id | Says it doesn't train on your prompts or keep them for normal requests. |
| **OpenRouter (free models)** | A free key | Free models are run by other companies, which may log or train on what you send. Not for personal pages. |
| **Google Gemini (free tier)** | A Google account and a free key | Google uses what you send to improve its products, and people may read it. Adults only, and not offered in the EU, Switzerland or the UK. |
| **Ollama on your Mac (local)** | Ollama on your Mac | Runs on your own Mac. Nothing leaves your network. |

The wizard shows each service's full privacy note and its daily limits before you choose.

The paid services are **Claude (Anthropic)**, **GPT (OpenAI)**, **DeepSeek**, **Qwen (Alibaba)** and **Gemini (paid)**. DeepSeek reads text only. The others can also read photos.

**Both** uses the free service for everyday pages. Your paid service takes over for Coding, and for photo pages the free one can't read.

### AI & models

**Settings → AI & models** is where you fine-tune things. The screen itself is titled **AI & privacy**, and **Settings → Privacy & locks** opens it too. Ink's messages call it *AI & privacy*.

**How Ink reaches the AI**

- **Straight from this tablet**: Ink talks to the AI service with your key, or to a model running on your own computer.
- **Through my Mac**: Ink sends requests to the optional Ink gateway on your Mac, which holds the keys. Enter the gateway's address and pairing code. If a reply fails on the way back, **recover reply** fetches it from the gateway without asking again. Setting up the gateway is covered in the [main README](../README.md#optional-mac-gateway).

**Model.** Pick **Claude**, **GPT**, **DeepSeek**, **Qwen**, **Gemini**, **Local Mac** or **Free AI**.

- For Claude, GPT, DeepSeek, Qwen and Gemini, paste your **API key**. It's kept encrypted on the tablet. **Model name** is optional. Leave it empty for the default. Each service remembers its own key and model name, so you only type them once.
- For **Free AI**, change the service or its key in **AI setup**. You can type a **model override** here if you want a different model from that service.
- For **Local Mac**, see below.

Tap **Save and test connection**. A tick and a short label mean it worked. Otherwise you'll see what went wrong.

### Switch AI model in one tap

Once a service has its key (or your Mac is set up), you never need to retype anything. Open the **AI model** list from any of these places, and tap the model you want:

- On Home, tap **AI: …** at the bottom of the screen.
- On a notebook page, open the **…** menu and tap **AI model**.
- In the Diary, open its **…** menu and tap **AI model**.

The list shows every service that has a key, and every model your Local Mac server offers (for example two local models and DeepSeek side by side). The tick marks the one in use. **Manage AI & keys…** opens AI & privacy, for adding a key or changing a server address.

### Local Mac: your own model on your network

Ink can use any OpenAI-compatible server on your home network, such as **LM Studio**, **llama.cpp**, **Ollama** or **oMLX**. It doesn't have to be a Mac. Any computer running one of these will do.

1. Start the server on your computer, and make sure it accepts connections from other devices on your network, not only from the computer itself. (For Ollama, that means setting `OLLAMA_HOST=0.0.0.0`.)
2. In **Settings → AI & models**, choose **Straight from this tablet**, then **Local Mac**.
3. Enter the server's address, for example `http://your-mac.local:1234/v1`. LM Studio usually uses port 1234, llama.cpp's server 8080 and Ollama 11434. If you leave off `/v1`, Ink adds it.
4. Enter the **model name** as your server shows it. Or leave it empty: when you tap **Save and test connection**, Ink picks the first model the server lists.

Whether a local model can read photos depends on the model.

### Monthly spending limit

Ink keeps an estimate of what you've spent on AI over the last 30 days. When it reaches your limit, Ink stops sending notebook, Research and reply requests (Ask Ink, **type**, voice **send**, attachments and the reply options). Use **−** and **+** to set it, in steps of $5 up to $200, or down to *no limit*. It starts at $20.

The estimate counts every notebook, Research and reply request the same way, including free and local ones. If you only use free or local AI, you may prefer *no limit*. The Diary, Coding and **Generate Art** are not counted toward the limit and don't appear in the **Recently sent to an AI** list, so they keep working after the limit is reached.

## 11. Privacy & locks

Ink is built to keep your writing on the tablet. None of it leaves until you ask (in the Diary, resting the pen counts as asking), and these settings give you more control. Find them in **Settings → Privacy & locks** (the **AI & privacy** screen), under **What the AI may read**. One exception: **voice** goes through the tablet's speech service, which may send your audio to its provider. See [voice](#voice).

- **Private pages.** Use **Mark page private** in the page menu (**…**). A private page is never sent to any AI, whatever other settings say. That covers Ask Ink, attachments and artwork. It's also left out of conversation context, and Ink never takes memories from it. A *private* badge shows in the header.
- **Keep the Inkwell on this tablet.** When this is on, nothing in the Inkwell is ever sent to an AI.
- **Ask before sending pictures.** On at first. Ink checks with you before a sketch, photo or PDF page leaves the tablet.
- **Recently sent to an AI.** A short list of your latest notebook and Research requests, with the time and the AI service that got each one. (With **Both**, a request your paid key answers is listed under the paid service.) The Diary, Coding and Generate Art don't appear here.

**About the Diary.** When you write in the Diary, Ink sends a picture of the page (if your AI model can read pictures) together with the text it read, and the last few kept Diary pages for context. *Ask before sending pictures* applies to your notebooks, not the Diary. Turn off **Keep diary pages** in **Style** if you don't want the Diary to keep or recall past pages.

**Your keys** are stored encrypted on the tablet. They're never put into backups.

**Backups contain your private pages.** Keep your backup files somewhere safe.

## 12. Backup & sync

Ink keeps everything on the tablet. There's no cloud sync. A ZIP backup is how you keep a copy, or move your notebooks to another tablet.

Open **Settings → Backup & sync**:

- **Export ZIP…** saves a full backup wherever you choose, such as the **Documents** folder. It holds your notebooks and pages with all their handwriting, replies, attachments, Inkwell memories, reminders and kept Diary pages, plus a readable summary of your notes. It doesn't include your AI keys or your settings.
- **Restore ZIP…** brings a backup back in. It adds anything that's missing and never overwrites pages you already have. A page that's private in either copy stays private. Your reminders are set again too.
- **Restore local** restores the newest backup saved inside Ink by the **back up notebooks** link (on the Memory screen and in AI & models).

Backups saved inside Ink are deleted if you uninstall the app. Use **Export ZIP…** to keep a copy somewhere else, especially before you update or uninstall.

## 13. Good to know

- **Refresh.** E-ink screens can leave faint traces. Tap **Refresh** in the dock, **refresh** at the top of other screens, or the refresh icon in the Diary.
- **Handwriting.** Ink reads English handwriting. The first time, it needs the internet to download the handwriting model. After that, reading works offline.
- **Offline.** Without a connection you can still write, erase, turn pages, search, look through your memories, and use reminders and backups. Only the AI parts wait for a connection.
- **Version 0.1.2** doesn't yet have a way to rename or delete notebooks and pages, or a list of bookmarked pages.
- **Help in the app.** **Settings → Pen help** has a one-screen summary of what the pen can do.

If something isn't working, the [Install guide's troubleshooting section](INSTALL.md#9-troubleshooting) covers the common problems.
