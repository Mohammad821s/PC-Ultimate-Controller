# Game streaming core

This folder is [Moonlight for Android](https://github.com/moonlight-stream/moonlight-android) 12.2 by Cameron Gutman and contributors, under the GNU General Public License v3 (`LICENSE.txt`), with [moonlight-common-c](https://github.com/moonlight-stream/moonlight-common-c), Opus and OpenSSL inside. It talks to [Sunshine](https://github.com/LizardByte/Sunshine) on the PC.

Changed for PC Ultimate Controller (December 2026):

- Built as a library: the PC list, app grid, settings screens, network discovery, TV channels, shortcuts and help pages are removed. The app has its own.
- `Game` lets a subclass show its own menu and network warning, and switch touch mode and on-screen buttons while playing.
- Statistics are also handed over as numbers, for the one-line display.
- The name sent while pairing can be set, so the PC app can recognise which device asks.
- No connection test against Moonlight's servers.
- NVIDIA Shield controller extension and root mouse capture removed.
