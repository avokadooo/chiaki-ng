# APK downloads

Latest (always): https://github.com/avokadooo/chiaki-ng/raw/apk/chiaki-he.apk

Every version stays downloadable from its own commit:

| Version | What changed | Code commit (branch `subtitles`) | Direct download |
| --- | --- | --- | --- |
| v20 | Claude mode: a garbled line is skipped instead of showing Claude's English note ("The OCR text … is garbled"); a mission objective that stays on screen is shown once instead of blinking | ed212cbc | https://github.com/avokadooo/chiaki-ng/raw/b436a7b9/chiaki-he.apk |
| v19 | Claude API key: no typing with the remote – Settings › "📱 הדבקת המפתח מהטלפון (ברקוד)", scan, paste on the phone, sent to the TV, checked and Claude selected | 862f055b | https://github.com/avokadooo/chiaki-ng/raw/d273314a/chiaki-he.apk |
| v18 | Sentences stay whole around curses (a curse is replaced only when it stands alone, e.g. "Oh shit, …") | e416a4c3 | https://github.com/avokadooo/chiaki-ng/raw/89598af8/chiaki-he.apk |
| v17 | Subtitles that fade in are no longer missed or late; better street translation (מה קורה, לוזרים, תירגע, עוף מפה...), no more "ללא שם:" | c1c22368 | https://github.com/avokadooo/chiaki-ng/raw/24e26c63/chiaki-he.apk |
| v16 | Reads only centred subtitle lines: text at the bottom left / right (HUD, signs) is ignored | a36a5691 | https://github.com/avokadooo/chiaki-ng/raw/85b257d7/chiaki-he.apk |
| v15 | Licence plates ignored better ("6 EEK 572", "SAN ANDREAS"); subtitle position: 5 presets in the console menu and settings, default lower (6 %) | 60b10dfe | https://github.com/avokadooo/chiaki-ng/raw/cccf5290/chiaki-he.apk |
| v14 | A subtitle typed out letter by letter is translated in full (no half sentences left on screen) | c1c000d4 | https://github.com/avokadooo/chiaki-ng/raw/438337ee/chiaki-he.apk |
| v13 | Curses and Spanish words in Israeli Hebrew (שיט, מה לעזאזל, בן זונה, סניוריטה) instead of literal translations | 9268f043 | https://github.com/avokadooo/chiaki-ng/raw/4216815d/chiaki-he.apk |
| v12 | Console pairing: "Get Account ID" button: QR code to a page on the phone (Sony sign-in there, paste the final address) or type the code on the TV; the Account ID is saved right away and refilled | f5e1d4a5 | https://github.com/avokadooo/chiaki-ng/raw/398cda56/chiaki-he.apk |
| v11 | AT-gaming: new name, icon and dark TV home screen (quick-start tiles, console cards, "subtitles running" chip), Hebrew right-to-left everywhere, faster subtitle start | d33b1af7 | https://github.com/avokadooo/chiaki-ng/raw/452d4db8/chiaki-he.apk |
| v10 | New mode: subtitles from a USB HDMI capture card with loop-out (no Remote Play); Remote Play mode unchanged | a8f14cff | https://github.com/avokadooo/chiaki-ng/raw/d01033f3/chiaki-he.apk |
| v9 | Claude only (falls back to on-device after 2.5 s / 3 failures), slang dictionary switch + ~140 expressions, settings save verified | 75e92cc9 | https://github.com/avokadooo/chiaki-ng/raw/4e861eee/chiaki-he.apk |
| v8 | Translation engine: on-device + slang dictionary, or Claude (API key in settings); fix settings not saving the subtitle size | c382c779 | https://github.com/avokadooo/chiaki-ng/raw/b8d19917/chiaki-he.apk |
| v7 | Sentence-by-sentence translation (old lines stay, new line added) | 1729d819 | https://github.com/avokadooo/chiaki-ng/raw/c38ead0/chiaki-he.apk |
| v6 | Ignore licence plates / long-lived text | 596a460a | https://github.com/avokadooo/chiaki-ng/raw/dd64749/chiaki-he.apk |
| v5 | Subtitle size saved, medium default | fc8ada75 | https://github.com/avokadooo/chiaki-ng/raw/6a3a5c6/chiaki-he.apk |
| v4 | Console action menu, subtitle size, short lines, diagnostics off | 9a71fbe7 | https://github.com/avokadooo/chiaki-ng/raw/20e6fb6/chiaki-he.apk |
| v3 | ImageReader frames, diagnostics line, decoder freeze fix | f396b82f | https://github.com/avokadooo/chiaki-ng/raw/df6f56f/chiaki-he.apk |

To go back: install the older APK over the current one. If Android refuses (downgrade), uninstall first;
that removes the console pairing and the translation model (both come back after setup).

## AT-gaming (new, separate system: Xbox + PlayStation, Samsung + Android TV)

Separate from the app above (different package, installs side by side). Code: branch `at-gaming-phone`, folder `atgaming/` (commit c066c871, phone app 1.4).

| File | What | Download |
| --- | --- | --- |
| Phone app | AT-gaming phone: setup wizard, installs the TV app on Samsung from the phone (no PC), guides the Android TV install, Xbox and PlayStation (PS5/PS4) Remote Play, OCR + translation (curses and Spanish words in Israeli Hebrew: שיט, מה לעזאזל, סניוריטה), subtitles to the TV over Wi-Fi | https://github.com/avokadooo/chiaki-ng/raw/apk/at-gaming-phone.apk |
| TV app | AT-gaming Samsung TV (Tizen): HDMI picture + subtitles. Normally installed from the phone app; this zip is only for installing from a Windows PC | https://github.com/avokadooo/chiaki-ng/raw/apk/at-gaming-samsung-tv.zip |
| Android TV app | AT-gaming TV for Android TV / Google TV (Sony, TCL, Hisense, Philips…): HDMI picture + subtitles, or subtitles over the TV's own player. Normally installed on the TV with Downloader from `<phone-ip>:47820/tv` | https://github.com/avokadooo/chiaki-ng/raw/apk/at-gaming-android-tv.apk |
