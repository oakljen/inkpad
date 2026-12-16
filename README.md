<p align="center"><img src="docs/hero.png" alt="Inkpad: notebooks for your S Pen" width="100%"></p>

<div align="center">

**A notebook and drawing app for Android tablets, built around the S Pen.**<br>
Real A4 pages or an infinite canvas, shape snapping, handwriting to text, and backup that survives anything.

[![Release](https://img.shields.io/github/v/release/oakljen/inkpad?style=flat-square&color=3f51b5)](https://github.com/oakljen/inkpad/releases/latest)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3ddc84?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?style=flat-square&logo=kotlin&logoColor=white)

</div>

<p align="center"><img src="docs/features.png" alt="Inkpad features" width="100%"></p>

## Take a look

<p align="center"><img src="docs/gallery.png" alt="Inkpad screens: library, paper styles, tools, dark paper" width="100%"></p>

<sub>The screens in this README are generated recreations of the app's interface with demo notes, not device captures.
See <a href="#how-the-art-is-made">How the art is made</a>.</sub>

## Get it

1. Download **`Inkpad-<version>.apk`** from the [latest release](https://github.com/oakljen/inkpad/releases/latest).
2. Open it on the tablet and allow *Install unknown apps* when asked.
3. Open Inkpad, tap **New notebook**, and start writing.

Requires Android 11 or newer. Built and tested on a Galaxy Tab S9 FE+ with the S Pen.

> **Upgrading from a debug build?** A release build is signed with a different key, so Android won't install it over a
> debug build. Use **Backup & sync** first, install the release, then restore.

---

## Tutorials

### Snap shapes with a pause

<p align="center"><img src="docs/tutorial-snap.png" alt="Hold the pen still to snap a shape" width="100%"></p>

Draw a rough square, circle, triangle or line with the **Pen** or **Marker**, then keep the pen still at the end of the stroke.
After a quarter of a second a faint blue preview of the clean shape appears, with a small buzz. Then:

- **Lift the pen** to replace your stroke with the clean shape.
- **Keep holding** (about half a second more) to switch to the next best match, for example square → circle.
- **Move the pen** to cancel and carry on drawing.

Already drew something? Lasso it with **Select**, then tap the shapes button in the bar that appears to convert it afterwards.
You can turn this off under **More (⋮) → Hold to snap shapes**.

### Erase with the S Pen button

<p align="center"><img src="docs/tutorial-erase.png" alt="Erase while holding the S Pen button" width="100%"></p>

Hold the side button of the S Pen and touch the screen: whatever tool you had selected becomes the eraser for that stroke, and a red ring
shows its size. Press the button partway through a stroke and it switches to erasing. Tap the **Eraser** tool again to choose between
**Whole stroke** and **Partial**, and to change its size.

### Handwriting to text

<p align="center"><img src="docs/tutorial-text.png" alt="Lasso, tap T, check the text, replace it" width="100%"></p>

Lasso your writing with **Select** (or use **More → Select all**), then tap the **T** button in the bar that appears.
Inkpad reads your handwriting line by line and shows what it found:

- fix any mistakes in the text box,
- **Replace writing** swaps your ink for typed text you can move, resize, edit and export, or
- **Copy** just copies the text.

Recognition runs on the tablet using Google ML Kit. The English model downloads once on first use (needs internet), then works offline.
Writing a little larger and clearer gives the best results.

### Backup and sync

<p align="center"><img src="docs/tutorial-backup.png" alt="Backup and cloud sync" width="100%"></p>

- **On the tablet.** After you allow *All files access* (one switch in Settings), every save is mirrored to `Documents/Inkpad`
  as a `.inkpad` file. That folder survives uninstalling the app and clearing its data. Deleted notebooks stay in the app's
  **Recently deleted** for 30 days, and their backup copies move to `Documents/Inkpad/Deleted` instead of vanishing.
  The Google Play build doesn't use *All files access*: tap **Choose folder** once and pick a folder such as
  `Documents/Inkpad` instead.
- **Restore.** After a reinstall, Inkpad finds the backup folder and offers to restore your notebooks. On the Google Play build,
  choose the same folder again first. **Backup & sync → Restore from a
  folder…** also restores from any other folder, such as a cloud copy.
- **In the cloud.** Pick a folder in OneDrive, Google Drive or any other storage app. Each notebook is saved there as a PDF you can
  read on your computer, plus a restorable copy in a `Backup` subfolder. It updates a few seconds after you stop writing.

### Sync with your own system

Inkpad can upload your notebooks to a server you run yourself, so they show up in your own tools. It is off until you set it up,
and it never replaces the on-tablet backup or the cloud copy above; all three can run together.

1. Open **Backup & sync**, find **Sync with system URL**, and enter your server's web address and a device token your server gave you.
2. Switch **Sync with system URL** on. The token is kept in the app's private storage on the tablet.
3. Choose notebooks one by one: the **New notebook** dialog has a **Sync with system** switch, and an open notebook has the same
   switch in its ⋮ menu. Nothing syncs unless that notebook's switch is on. **Turn on for new notebooks** makes the switch start on.

A notebook uploads a few seconds after you stop writing, when you leave it, and when the app starts. **Sync all now** re-sends every
switched-on notebook. The status line says what happened, for example *Offline, will retry* or *Token rejected: make a new one in your
system's settings*.

#### Upload contract (for building a receiver)

`PUT {url}/api/notebooks/{notebookId}` where `notebookId` matches `[A-Za-z0-9-]{1,64}`.

- Headers: `Authorization: Bearer <token>` and `Content-Type: multipart/form-data`. No `Origin` header is sent.
- Parts, in this order:

| Part | Content | Limit |
|---|---|---|
| `title` | text | 1 to 200 characters |
| `modifiedAt` | epoch milliseconds, as text | |
| `pageCount` | integer, as text | 1 to 100 (a longer notebook sends its first 100 pages) |
| `file` | the notebook's `.inkpad` file, `application/octet-stream` | 20 MB |
| `page-0` ... `page-{N-1}` | one PNG per page, `image/png`, cropped to its content with the paper background | 5 MB each |

- The whole request is at most 60 MB. The body is streamed, not buffered.

Responses (errors are JSON with a `message`):

| Status | Meaning | Inkpad does |
|---|---|---|
| `200` | `{"notebookId", "pageUrl", "status": "unchanged" \| "updated" \| "created", "pagesChanged": [indexes]}` | marks this version as sent |
| `400` | invalid request | shows the message, no retry |
| `401` | bad, revoked or expired token | shows *Token rejected*, stops until the token is changed |
| `403` | token not allowed to upload | shows the message, no retry |
| `409` | `stale`: the server already has a newer `modifiedAt` | treats it as done |
| `413` | too large | shows the message, no retry |
| `415` | unsupported type (a page is not a PNG) | shows the message, no retry |
| `429` | rate limited, optionally with `Retry-After` (seconds) | retries |
| `503` | try again later | retries |

Retries: `429`, `503` and network errors are retried up to four times with a doubling wait (2, 4, 8 seconds), or the `Retry-After`
value when given. If the server asks for more than a minute, Inkpad gives up for now and tries again on the next save or app start.
No other `4xx` is ever retried.

`unchanged` means the server already holds this exact `modifiedAt` for that notebook, so sending it again does nothing and costs
nothing. A good receiver compares `modifiedAt` (older is `409`, equal is `unchanged`) and may skip re-processing a page whose PNG hash
has not changed; `pagesChanged` lists the pages it did process. Inkpad also remembers the last `modifiedAt` it sent per notebook and
does not re-send an unchanged one.

---

## What's in the app

| | |
|---|---|
| **Notebooks** | A library of notebooks with patterned covers. Search, sort, pin, shelves, and Recently deleted. Hold a cover to preview its pages. Pages can be infinite, **A4 portrait** or **A4 landscape**. |
| **Paper** | Blank, lined, grid, dots, Cornell notes, to-do, music staff and isometric, on white, cream or dark paper. Set per page or for the whole notebook. |
| **Real size** | On A4 pages, 100% zoom is true paper size for your screen. The zoom chip toggles between *fit page* and *real size*. |
| **Tools** | Pen (pressure), marker, eraser (whole stroke or partial), lasso, undo and redo. Fingers pan and pinch-zoom, so a resting palm never draws. |
| **Select** | Lasso, then move, resize, duplicate, delete, convert to shapes, convert to text, or export just that selection. |
| **Export** | A selection, a page or a whole notebook, as PNG or PDF. A4 notebooks export as proper A4 PDFs. Share it or save to `Downloads/Inkpad`. |
| **Focus** | Hide every control for a clean page, and a pages drawer with thumbnails you can reorder. |

### Managing notebooks

- **Search and sort.** The search box matches names and shelves. Sort by recently edited, name, date created or most pages; the
  choice is remembered. Pinned notebooks (⋮ → **Pin to top**) always come first.
- **Shelves.** Tap **New shelf**, name it and tick the notebooks to put on it, or use ⋮ → **Move to shelf…**. The chips above
  the library filter by shelf. Tap the selected shelf's chip again to rename or remove it; removing a shelf keeps its notebooks.
- **Select several.** Tap **Select** (or ⋮ → **Select**), tap the covers, then pin, move or delete them together.
- **Hold to preview.** Press and hold a cover to see its pages without opening it. Swipe or tap the strip to flip through, then
  **Open** goes straight to that page.
- **Duplicate.** ⋮ → **Duplicate** makes a copy called “… copy”.
- **Recently deleted.** Deleting moves a notebook to **Recently deleted** (a chip at the end of the shelf row) for 30 days, where
  you can restore it or delete it for good. Delete, move and shelf changes show an **Undo** bar for a few seconds.

### Cover colours and patterns

Every notebook gets a colour and a pattern from its name, so covers tell themselves apart without any setup. There are 20 deep
colours, each readable under white text, and 16 patterns: contours, city map, ripstop, circuit, waves, scales, herringbone,
honeycomb, terrazzo, night sky, facets, plaid, halftone, ripples, zigzag and linen. A cover can also have an elastic band.

- ⋮ → **Cover style** shows a live preview. Keep **From the name** or pick a colour, and pick **Auto**, **Plain** or any
  pattern.
- **Settings → Cover colours from names** and **Patterns on covers** switch these off for every notebook, each with an
  **Undo**. A colour you picked yourself always stays. Notebooks made before 1.3.0 that still had the old default indigo
  count as not picked.
- Style, pin and shelf are stored in the notebook's `.inkpad` file (before the page dates, where older versions skip it), so
  backups and restores keep them.

### Cover icons

A notebook cover can show a symbol. Choose one in the **New notebook** dialog or from a cover's ⋮ menu → **Cover symbol**: a built-in
symbol, any single emoji or character you type, or **Import SVG…** for your own one-colour icon. The icon takes the cover's colour.

Inkpad reads only the shapes of an SVG (`path`, `rect`, `circle`, `ellipse`, `line`, `polyline`, `polygon`) and its `viewBox`. Gradients,
text, images, `<use>`, styles, transforms, scripts and external links are ignored, and nothing in the file is ever run or loaded. If no
drawable shape is found, or the file is over 200 KB, Inkpad says so and changes nothing. The choice is stored inside the notebook's
`.inkpad` file (after the pages, where older versions ignore it), so backups and restores keep it.

## Permissions

| Permission | Why |
|---|---|
| All files access | GitHub build only, to keep the backup in `Documents/Inkpad`. Inkpad doesn't read or change anything else. The Google Play build doesn't ask for it: you pick the backup folder instead. |
| Internet | To download the handwriting model, for **Sync with your system**, and in the GitHub build a once-a-day update check. |

The developer receives nothing. What leaves the tablet, and when, is in the [privacy policy](PRIVACY.md).

## Build from source

Needs JDK 21 and the Android SDK (platform 36).

```bash
./gradlew assembleGithubDebug       # debug APK  -> app/build/outputs/apk/github/debug
./gradlew testGithubDebugUnitTest   # unit tests (testPlayDebugUnitTest for the Play build)
./gradlew assembleGithubRelease     # signed APK for GitHub releases -> app/build/outputs/apk/github/release
./gradlew bundlePlayRelease         # signed bundle for Google Play  -> app/build/outputs/bundle/playRelease
```

There are two builds of the same app, with the same id, version and signing key. **github** is the APK on the releases page.
**play** is the Google Play bundle. It has no *All files access*, so backup goes to a folder the user picks, and no GitHub
update check. [docs/play](docs/play/README.md) has everything needed for the Play Console.

### Signing a release

The signing key stays **outside** the repository. Create a keystore and a properties file:

```properties
storeFile=C:/path/to/inkpad-release.jks
storePassword=...
keyAlias=inkpad
keyPassword=...
```

Save it as `~/.inkpad-signing/keystore.properties`, or point the `INKPAD_KEYSTORE_PROPS` environment variable at it.
Without it, release builds are unsigned. Keep the keystore backed up: a different key can't update an app installed
with this one.

## How it's put together

Kotlin with Jetpack Compose, one module, no database.

| File | Does |
|---|---|
| `Model.kt` | Strokes, pages, notebooks (immutable strokes, undo history per page). |
| `CanvasView.kt` | Pen, eraser and lasso input, S Pen button, hold-to-snap preview, pan and zoom. |
| `Shapes.kt` | Shape recogniser (line, circle/ellipse, rectangle/square, triangle, polygon). Pure Kotlin, unit-tested. |
| `Handwriting.kt` | Line grouping and the ML Kit handwriting call. |
| `Store.kt` | Compact binary notebook format, the on-disk library and Recently deleted. |
| `CoverArt.kt`, `CoverArtUi.kt` | Cover colours and patterns from a notebook's name (pure Kotlin, unit-tested), and drawing them. |
| `LibraryModel.kt` | Search, shelves, pins and sort order for the library. Pure Kotlin, unit-tested. |
| `Backup.kt`, `CloudSync.kt` | Backup to `Documents/Inkpad` (GitHub build) or a folder the user picks (Play build), and sync to a cloud folder. |
| `Export.kt`, `Draw.kt` | PNG/PDF export and paper rendering, shared with the on-screen canvas. |
| `MainActivity.kt`, `LibraryUi.kt`, `SyncUi.kt` | Screens and dialogs. |

## How the art is made

Everything in `docs/` is generated, and the sources are in the repo:

- `docs/src/*.html` are rendered to PNG with a headless browser. The tutorial strips are illustrations.
- `docs/src/screens.html` recreates the app's screens at the tablet's proportions, using the real layout, colours and icons.
  Those recreations are what the gallery, hero and handwriting tutorial use. They are **not** screenshots from a device.
- The demo notes come from `tools/demo/make_demo.py`, which writes real `.inkpad` notebooks and matching SVG pages from
  single-stroke handwriting fonts (`pip install Hershey-Fonts`, then `python tools/demo/make_demo.py out`).
