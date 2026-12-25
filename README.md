# PC Ultimate Controller

Control your Windows PC or Mac from your Android phone, over your home network.

- Touchpad (one finger moves, tap = left click, two-finger tap = right click, two fingers scroll)
- Floating touchpad that stays on top of any app
- Home-screen widget: YouTube, Netflix, Crunchyroll, Fortnite, media buttons, floating touchpad
- Media notification with what is playing on the PC (shows in the Now Bar / quick settings)
- Keyboard with two modes:
  - **Type**: what you type on the phone appears on the PC as you type (Arabic too), with Ctrl, Alt, Shift and Win/Command keys, arrows, Esc, Tab, F1-F12 and more
  - **Keys**: a full PC keyboard; hold keys as long as you like, hold several at once (hold Alt and tap Tab)
  - Modifier keys work like sticky keys: hold one, tap it once for the next key, or tap twice to lock it (the light on the key shows which)
  - One-tap shortcuts that match the PC's system (Copy, Paste, Switch app, Screenshot...), plus your own: tap **+ Add**, long-press one of yours to remove it
- Voice commands in Arabic (Iraqi too) and English: "افتح يوتيوب وبعدين كبّر الشاشة", "turn the volume up". Several in one sentence, your own phrases, and a question before anything that turns the PC off. Also in the web app on an iPhone.
  - Optional AI on the PC itself for free sentences (Whisper and Qwen3 8B through Ollama; needs an NVIDIA card with 8 GB). Set it up from the phone: Settings, Voice commands. It starts only when needed and gives the whole card back as soon as a game runs.
- **Play** the PC's games on a phone or tablet: one tap turns the PC on, links with Sunshine and shows the game, with a Bluetooth or USB controller, touch, or buttons on the screen
- The PC's **monitor** off and on by itself: the PC keeps running and moving the mouse doesn't wake it (monitors with DDC/CI)
- Layouts for tablets

## Download

The easy way: open **https://puc-relay.erenjeager078.workers.dev/get** on the computer. It offers the right installer:

- Windows: `PC-Controller-Setup.exe` (Python and everything it needs are inside; starts with Windows)
- Mac: `PC-Controller-mac-arm64.dmg` (Apple chip) or `PC-Controller-mac-intel.dmg`
- Any phone, iPhone included: scan the QR code the computer shows, then add the page to the home screen. Android can also use the full app below.

Installing from source instead:

- Phone app: [PC-Ultimate-Controller.apk](../../releases/latest/download/PC-Ultimate-Controller.apk)
- PC server: [PC-Server.zip](../../releases/latest/download/PC-Server.zip)

Every push to `main` builds a new release automatically.

## Setup

**PC (Windows 10/11, Python 3.9+)**
1. Download `PC-Server.zip` and extract it somewhere permanent (e.g. `Documents\PC-Ultimate-Controller`).
2. Run `setup.bat` and accept the administrator prompt. It installs what it needs, registers a startup task with administrator rights (so clicks also work on the taskbar and admin windows) and starts the server.
3. A window shows the PC address. If Windows Firewall asks, allow **Private and Public** networks.

**Mac (macOS 12 or later)**
1. Download `PC-Server.zip`, extract it somewhere permanent (e.g. `Documents/PC-Ultimate-Controller`).
2. Open Terminal in that folder and run `bash setup_mac.sh`. It installs what it needs and starts the server at every login.
3. Allow it under System Settings > Privacy & Security > Accessibility (the script prints the exact item to add and opens the page).
4. Pair the phone the same way as on Windows: a box on the Mac asks to allow it.

On a Mac the touchpad, keyboard, shortcuts, volume and media keys work. Screen streaming and PC sound are Windows only for now. `bash stop_mac.sh` stops it.

**Phone**
1. Open the APK link above in Chrome and install it (allow Chrome to install unknown apps the first time).
2. Open the app and tap **Find my PC**. A box appears on the PC asking to allow the phone: choose **Yes**. The phone is remembered from then on.
3. Long-press the home screen → Widgets → PC Ultimate Controller.

## Customize (pc/config.json)

- `chrome_profile`: Chrome profile name to open YouTube/Netflix in (default `Song`).
- `shortcuts`: each shortcut is one of
  - `{"type": "chrome", "url": "..."}` opens a page in Chrome
  - `{"type": "app", "name": "..."}` opens an installed Store app by name
  - `{"type": "uri", "uri": "..."}` opens a link such as an Epic Games launcher link
  - `{"type": "command", "command": "..."}` runs a command

Restart the server with `restart.bat` after editing (no admin prompt needed).

## Play games (Windows)

1. Install [Sunshine](https://github.com/LizardByte/Sunshine/releases/latest) on the PC and choose a user name and password on the page it opens.
2. In the phone app tap the controller icon, then **Play**. The first time, a box on the PC asks for that user name and password. They stay on the PC, encrypted for your Windows user.
3. While playing, go back once for the menu.

Away from home, install [Tailscale](https://tailscale.com/download) on both and sign in with the same account. The app finds the PC by itself, once it has been connected at home.

## Licence

GNU GPL v3 (`LICENSE`). The player in `stream/` is Moonlight for Android by Cameron Gutman and contributors; `stream/README.md` lists what was changed.

## Notes

- Add the signing key as the repository secret `KEYSTORE_B64` (base64 of a PKCS12 keystore, alias `pcultimate`, password `pcultimate`) so every build can update the installed app. Without it each build uses a temporary key and needs a reinstall.
- Phone and PC must be on the same network.

## How the home connection is protected

- Everything between the phone and the PC is encrypted (TLS, and AES-GCM for the pointer). The PC makes its own certificate on the first run, and the phone accepts only that one.
- A new phone and the PC both show a six digit code. Choose Yes only when they are the same.
- Phones with an app from before this still connect without encryption. Once all your phones are up to date, close that door: set `"allow_unencrypted": false` in `config.json` and restart the PC app.
- From another network the relay (`relay/`, a Cloudflare Worker) only introduces the phone to the PC. A paired phone signs its request instead of sending its key, and everything after that is encrypted between the two.
- The log on the PC holds the kind and length of what happened, never what you typed, said or opened.

## What the app's makers can see

Nothing about you. There are no accounts, no analytics and no crash reports.

- Settings, shortcuts, gestures, voice phrases, paired phones and the log stay on your own phone and PC.
- The relay keeps no request logs. For each PC it stores a random number, a hash of the PC's key and a counter; with a PC Waker also its network card address and hashes of the phones that may wake it. No names, no addresses, no content.
- The app and the PC load things straight from others, who see a normal web request: GitHub (updates), Google (the icon of a website shortcut), and when you set up voice commands, GitHub and Hugging Face.
