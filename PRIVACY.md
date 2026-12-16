# Inkpad privacy policy

*Last updated: 16 December 2026*

Inkpad is a handwriting notebook app for Android tablets, made by one independent developer. It has no accounts, no
ads and no analytics of its own. The developer receives none of your notebooks or any other data from the app.

This policy covers both builds of Inkpad: the one on Google Play and the one on the
[GitHub releases page](https://github.com/oakljen/inkpad/releases). Where they differ, it says so.

## What stays on your tablet

Your notebooks, including pages, typed text, cover style, shelves and settings, are saved in Inkpad's own storage on
your tablet. Nothing leaves the tablet unless you turn on one of the features below, or Android's own backup does it
for you (see [Android backup](#android-backup)).

**Backup copies.** Inkpad keeps a copy of every notebook in a folder on your tablet, so the copies survive
uninstalling the app:

- **Google Play build:** a folder you choose, such as Documents/Inkpad.
- **GitHub build:** Documents/Inkpad. This build asks for Android's "All files access" permission to write there.

These copies stay on your tablet, unless another app you use syncs that folder somewhere.

## Features that send data off your tablet

Each of these only works if you set it up yourself, and you can turn it off at any time.

**Cloud copy.** You choose a folder through Android's file picker. Inkpad saves each notebook there as a PDF, plus a
restorable copy. If that folder belongs to a cloud storage app, such as OneDrive or Google Drive, that app uploads the
files under its own privacy policy. Inkpad also checks whether the OneDrive app is installed, so it can suggest it in
the setup text.

**Sync with your system.** You enter the address of a server, which must use `https://`, and an access token. Inkpad
uploads each notebook to that server: its title, last-changed time, page count, the notebook file and an image of
each page. The token is sent with each upload so the server can check it. The server belongs to you or your
organisation, not to the developer.

**Export and share.** When you export a page or notebook as a PDF or image and share it, it goes to the app you pick.

## Handwriting recognition (Google ML Kit)

"Handwriting to text" uses Google's ML Kit Digital Ink Recognition.

- **Recognition runs on your tablet.** Your handwriting is not sent anywhere to be read.
- **The language model is downloaded once.** The first time you use a language, Inkpad downloads its model from
  Google.
- **ML Kit sends Google some usage details.** These cover the device (manufacturer, model, Android version), the app
  (package name and version), an identifier for each install, performance and error information, and which
  handwriting languages are set up. Google uses this for diagnostics and usage analytics. It is encrypted in transit,
  Google says it doesn't pass it on to third parties, and the developer can't see it. See
  [ML Kit's data disclosure](https://developers.google.com/ml-kit/android-data-disclosure) and
  [Google's privacy policy](https://policies.google.com/privacy).

## Update check (GitHub build only)

Once a day, the GitHub build asks GitHub's public API (`api.github.com`) for the latest Inkpad version, so it can tell
you when an update is out. GitHub sees your IP address and the request, under the
[GitHub privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement). The
Google Play build doesn't do this, because Google Play handles its updates.

## Android backup

Inkpad allows Android's built-in backup. If backup is switched on for your Google account in Android's settings,
Android can include Inkpad's notebooks and settings in that backup, under Google's privacy policy. You control this
from Android's settings, not from Inkpad.

## Permissions

| Permission | Why |
| --- | --- |
| Internet and network state | Downloading the handwriting model, Sync with your system and, in the GitHub build, the update check. |
| Run at startup, keep awake, background work | Added by Google's ML Kit library (handwriting recognition) for its own scheduled work, such as model downloads and sending its diagnostics. Inkpad's own code doesn't use them. |
| All files access (GitHub build only) | Writing backup copies to Documents/Inkpad. |

## Deleting your data

- **Inside Inkpad:** deleting a notebook moves it to **Recently deleted**. There you can delete it for good, and items
  are removed automatically after 30 days.
- **On your tablet:** uninstalling Inkpad removes its own storage. Backup copies, cloud copies and anything on your
  own server stay until you delete them there.

## Children

Inkpad isn't directed at children under 13.

## Changes

If this policy changes, the new version will be posted here with a new date. The
[history of this file](https://github.com/oakljen/inkpad/commits/main/PRIVACY.md) shows every change.

## Contact

Questions about privacy: [open an issue on GitHub](https://github.com/oakljen/inkpad/issues).
