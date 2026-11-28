# Inkpad

A notebook and drawing app for Android tablets, built for the S Pen. Infinite canvas or real A4 pages,
fast ink, shape snapping, handwriting-to-text, and automatic backup.

## Features

- **Notebooks** with a library screen. Each notebook is infinite, A4 portrait or A4 landscape, with
  lined, grid, dotted, Cornell, to-do, music and isometric paper (white, cream or dark).
- **Real paper size:** at 100% zoom, A4 is true A4 on your screen's DPI. A4 notebooks export as real A4 PDFs.
- **Pen, marker, eraser, lasso.** The S Pen side button erases while held, with a ring showing the eraser.
  The eraser removes whole strokes or just the part under the circle.
- **Shape snapping:** hold the pen still at the end of a stroke; a faint preview of the clean shape appears.
  Lift to keep it, keep holding to cycle (square, circle, ...). Or lasso old drawings and convert them.
- **Handwriting to text:** lasso your writing and convert it to editable typed text (on-device, Google ML Kit).
  The English model downloads once on first use.
- **Export** a selection, a page, or a whole notebook as PNG or PDF.
- **Backup:** every save is mirrored to `Documents/Inkpad` on the device (survives uninstall and clear data),
  with restore, plus optional sync to a cloud folder (OneDrive, Google Drive, ...) as PDFs and restorable files.

## Permissions

- **All files access:** only to keep the backup copy in `Documents/Inkpad`. Inkpad touches nothing else.
- **Internet:** only to download the handwriting model once.

## Build

Requires JDK 21 and the Android SDK (platform 36).

```
./gradlew assembleDebug          # debug build
./gradlew testDebugUnitTest      # unit tests
./gradlew assembleRelease        # signed release build (see below)
```

### Signing a release

The signing key is kept **outside** the repository. Create a keystore and a properties file:

```
storeFile=C:/path/to/inkpad-release.jks
storePassword=...
keyAlias=inkpad
keyPassword=...
```

Save it as `~/.inkpad-signing/keystore.properties`, or point the `INKPAD_KEYSTORE_PROPS` environment variable at it.
Without it, `assembleRelease` produces an unsigned APK. Keep the keystore backed up: a different key
cannot update an app installed with this one.

## Install

Download the APK from the latest release and open it on the tablet (allow "install unknown apps" once).
Android 11 or newer.

A release-signed build uses a different key than debug builds, so it can't be installed over one.
Back up first (Backup & sync) and restore after reinstalling.
