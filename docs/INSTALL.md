# Installing Ink on your BOOX

This guide takes you from the download to your first handwritten page. You don't need to be a developer. It takes about ten minutes, most of it spent getting an AI key if you want one.

Ink is made for the **BOOX Tab Ultra C Pro**. Other BOOX tablets may work, but they haven't been tested. Ink needs Android 8.0 or newer on a 64-bit ARM tablet.

**On this page**

1. [Download Ink](#1-download-ink)
2. [Put the file on your BOOX](#2-put-the-file-on-your-boox)
3. [Allow the install](#3-allow-the-install)
4. [First launch and AI setup](#4-first-launch-and-ai-setup)
5. [Keep Ink awake for reminders](#5-keep-ink-awake-for-reminders)
6. [A few display tips](#6-a-few-display-tips)
7. [Updating to a new version](#7-updating-to-a-new-version)
8. [Uninstalling](#8-uninstalling)
9. [Troubleshooting](#9-troubleshooting)

When you're set up, the [User guide](USER_GUIDE.md) shows you around.

---

## 1. Download Ink

Open the release page:

**https://github.com/rzkowskii/Ink-BOOX/releases/tag/v0.1**

Under **Assets**, download **`Ink-BOOX-v0.1.0.apk`**. An APK is the file Android uses to install an app.

## 2. Put the file on your BOOX

Pick whichever way suits you. You only need one.

### Option A: download it on the tablet

1. Open the browser on your BOOX.
2. Go to the release page above and tap **`Ink-BOOX-v0.1.0.apk`** under **Assets**.
3. When the download finishes, open it from the browser's downloads list, or find it in the **Download** folder with the BOOX file manager.

This is the simplest way. Go on to [step 3](#3-allow-the-install).

### Option B: copy it with a USB cable

1. Download the APK on your computer.
2. Connect the BOOX to the computer with a USB-C cable. If the tablet asks what the USB connection is for, choose file transfer.
3. Copy the APK into the tablet's **Download** folder. Windows and Linux show the tablet like a USB drive. A Mac needs an app that speaks Android's file transfer protocol (MTP).
4. On the tablet, open the BOOX file manager, go to **Download** and tap the APK.

### Option C: send it wirelessly with BOOX's own tools

BOOX tablets come with their own ways to send files from a computer or phone, such as **BooxDrop** (the transfer tool on the tablet) and **Send2Boox** (in a web browser). The names and menus change a little between firmware versions. Send the APK with whichever one you use, then find the file with the BOOX file manager and tap it.

### Option D: install with adb (for people who use developer tools)

If you have Android's `adb` tool on your computer:

1. On the BOOX, turn on **USB debugging** in the developer options. If you haven't used developer options before, check BOOX's help for where they live on your firmware.
2. Connect the tablet with a USB-C cable and accept the debugging prompt on the tablet.
3. On your computer, run:

```bash
adb devices                       # your tablet should be listed
adb install Ink-BOOX-v0.1.0.apk
```

That's it. You can skip step 3 below.

## 3. Allow the install

The first time you open an APK from a browser or file manager, Android asks whether that app may install other apps. This is normal for any app that isn't from an app store.

1. Tap the APK.
2. If Android says the app isn't allowed to install unknown apps, tap **Settings** and turn on **Allow from this source**.
3. Go back and tap **Install**.

If Google Play Protect is turned on, it may ask you to scan the app or warn that it doesn't know it. You can choose to install it anyway.

When the install finishes, tap **Open**, or find **Ink** in your BOOX app library.

## 4. First launch and AI setup

<img src="media/ai-setup.png" width="360" alt="AI setup: Free AI, My own API key, Both, Not now">

The first time you open Ink, it asks **"How should Ink think?"** You have four choices:

| Choice | What it means |
| --- | --- |
| **Free AI** | No card. A free service with daily limits. |
| **My own API key** | Claude, GPT, DeepSeek, Qwen or Gemini. You pay the provider. |
| **Both** | The free service for everyday pages, and your paid key for Coding and for photos the free one can't read. |
| **Not now** | Write offline. Notebooks, search and reminders still work. |

Pick one and tap **Next**.

**Free AI.** Choose a service. Each one shows its privacy terms and limits before you commit. Tap **get a free key** to open the service's sign-up page, create a key there, copy it, and paste it into the key box. Then tap **Save**.

- **Groq**, **OpenRouter (free models)** and **Google Gemini (free tier)** need only a key.
- **Cloudflare Workers AI** needs an API token with Workers AI access and your Cloudflare account id.
- **Ollama on your Mac (local)** needs no key. Install Ollama on your Mac, pull the model the screen names, let Ollama accept connections from your network (`OLLAMA_HOST=0.0.0.0`), and type your Mac's address in the box (it's pre-filled with an example, so change it to your Mac's name or IP address). Nothing leaves your home network.

**My own API key.** Choose your provider, tap **get a key** if you don't have one yet, paste the key and tap **Save**.

**Both.** Set up the free service first, tap **Next: paid key**, then add the paid key and tap **Save**.

**Not now.** You go straight to the Home screen. You can set up AI later from **Settings → AI setup**. Tapping **back** on the first page counts as "Not now", so the wizard won't keep popping up.

After you save, Ink checks the connection. Tap **Start writing** and you're in.

Your keys are kept in secure storage on the tablet. They are never put into backups.

**Two other things you may notice the first time:**

- The first time Ink reads your handwriting, it downloads Google's handwriting model for English. This happens once and needs an internet connection. After that, reading handwriting works offline.
- Ink asks for the microphone only when you first tap **voice**. On Android 13 and later, it asks to show notifications when you save a reminder.

## 5. Keep Ink awake for reminders

BOOX tablets save battery by freezing apps in the background. That's good for battery life, but a frozen app can't show your reminders on time. Two settings fix this:

- **Battery: Unrestricted.** Let Ink run in the background.
- **BOOX App Freeze: off for Ink.** Find Ink in the BOOX app management settings and make sure it isn't frozen. The exact menu names differ between firmware versions.

Ink helps you with this. Open **Settings** and look for **Reminders & battery**. It shows how many actions are needed. Tap it to open a card with three checks:

- **Notifications**: tap **Allow** so reminders can appear.
- **Exact alarms**: tap **Enable** so reminders arrive on the minute.
- **Battery: Unrestricted**: tap **App info** or **Battery** to jump to the right Android screen.

The same card also sits at the top of **Settings** and the **Planner** until everything is set or you dismiss it. When the row says **all set**, you're done.

Reminders still can't fire while the tablet is switched off, or after you force-stop Ink.

## 6. A few display tips

- **Ink manages the e-ink screen itself.** It uses a quick mode while you write and a cleaner mode on reading screens, and it does a full refresh when you leave a writing page. You can leave BOOX's own refresh settings alone.
- **Ghosting?** Tap **Refresh** in the dock under the page, or **refresh** at the top of other screens. One tap clears the screen with a full flash.
- **Paper colour.** In **Style → Paper colour**, *Pure white* is crisper on this colour screen, especially without the front light.
- **Your hand is safe on the glass.** Only the pen draws, so a resting hand leaves no marks. If you'd like to draw with a finger too, there's a switch for that in **Style**.

## 7. Updating to a new version

New versions are published on the [releases page](https://github.com/rzkowskii/Ink-BOOX/releases). Updating keeps your notebooks, as long as you install over the top.

1. **Make a backup first.** Open **Settings → Backup & sync → Export ZIP…** and save the file somewhere outside Ink, such as the **Documents** or **Download** folder. Copy it to your computer too if you like. It's a good habit.
2. Download the new APK and open it, the same way you did the first time.
3. Android asks whether you want to install an update to the existing app. Tap **Install**.

Every official Ink release is signed with the same key. That's what lets Android update the app in place and keep your notebooks, Diary pages, memories, reminders and settings.

> **Never uninstall Ink to update it.** Uninstalling deletes everything Ink keeps on the tablet. Just install the new version over the old one.

With adb, use `-r` to update and keep your data (replace the file name with the new version's):

```bash
adb install -r Ink-BOOX-vX.Y.Z.apk
```

Android won't install an older version over a newer one.

## 8. Uninstalling

Before you uninstall, **export a ZIP backup** (**Settings → Backup & sync → Export ZIP…**) and keep it somewhere outside Ink.

Uninstalling removes everything Ink keeps on the tablet: notebooks, Diary pages, memories, reminders, settings, your AI keys, and any backups saved inside Ink. Ink's data isn't part of Android's own backups, so the ZIP you export is your only copy.

To uninstall, press and hold the Ink icon in the BOOX app library, or use Android's app settings. With adb:

```bash
adb uninstall com.neonboox.ink
```

If you come back later, install Ink again and use **Settings → Backup & sync → Restore ZIP…** to bring back your notebooks, memories, reminders and kept Diary pages. You'll need to enter your AI keys and style choices again, because backups never contain them.

## 9. Troubleshooting

**"App not installed" when installing or updating**

- *A differently signed copy of Ink is already installed.* For example, one you built yourself with your own key. Android won't replace it. Open that copy, export a ZIP backup, uninstall it, install the release, then use **Restore ZIP…**.
- *You're installing an older version over a newer one.* Download the latest release instead.
- *The tablet doesn't meet the basics.* Ink needs Android 8.0 or newer on a 64-bit ARM tablet.
- *The download didn't finish.* Download the APK again.

If you build Ink yourself, the debug and perf builds install as separate apps (`com.neonboox.ink.debug` and `com.neonboox.ink.perf`), so they don't clash with the release.

**Reminders arrive late, or not at all**

Open **Settings → Reminders & battery** and fix anything that isn't ticked. Make sure BOOX App Freeze is off for Ink. See [step 5](#5-keep-ink-awake-for-reminders).

**The pen doesn't draw**

Ink pauses the pen while something covers the page: the **…** menu, the typing or voice bar, the replies opened to full page, the notification shade or a system dialog. Close it and write again. If the page still ignores the pen, go **Home** and open the page again.

Under the replies panel the page doesn't take ink. Tap **hide** on the panel to free the whole page.

If your finger doesn't draw, that's on purpose. Turn on **Draw with a finger too** in **Style** if you want it.

**Writing feels slow**

Open a page, write a few words, then look at **Settings → Pen & screen**. *fast pen (BOOX hardware ink)* means Ink is using the BOOX's fast pen path. *standard pen* means it's using ordinary Android pen input, which works but is slower. *fast pen ready* means the fast path is set up but hasn't drawn yet. If it still says that after you've written a few words, the fast path isn't working on this firmware and Ink is using ordinary pen input.

**"Recognition unavailable" or "Could not read handwriting"**

The first time, Ink needs the internet to download the handwriting model. Connect to Wi-Fi and try again. Ink reads English handwriting. You can always tap **type** and fix or type your question by hand.

**Ask Ink says "AI unavailable", or nothing comes back**

- Check that the tablet is online.
- Open **Settings → AI & models** and tap **Save and test connection**. The message next to the button tells you what's wrong, for example a missing or mistyped key.
- If you skipped AI setup, run it from **Settings → AI setup**.
- *"Blocked by Privacy settings"* means the page is marked private, or you're in the Inkwell with **Keep the Inkwell on this tablet** turned on. That's working as intended.
- *"Monthly AI budget cap … reached"* means Ink's spending estimate hit your limit. Raise it, or set it to *no limit*, in **Settings → AI & models** (the message calls this screen *AI & privacy*, which is its title).

**The Diary says "not sent: …"**

Your writing comes back on the page so nothing is lost. Fix the problem it names (often the AI setup or Wi-Fi), then tap **Send**.

**Voice says speech recognition is unavailable**

Voice input uses Android's speech recognition service, and some tablets don't have one. You can still write or type.

---

Ready to write? Head to the [User guide](USER_GUIDE.md).
