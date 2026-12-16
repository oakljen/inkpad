# Publishing Inkpad on Google Play

Everything needed for the Play Console, in the order the Console asks for it. The Play build differs from the GitHub
APK in two ways, both to meet Play policy:

- **Backup:** there's no "All files access". Backup copies go to a folder the user picks once, such as
  Documents/Inkpad.
- **Updates:** there's no GitHub update check, because Play handles updates.

Both builds have the same app id (`com.oakljen.inkpad`), the same version numbers and the same signing key, so they
can update over each other.

## 1. Build the bundle

```sh
./gradlew bundlePlayRelease
# → app/build/outputs/bundle/playRelease/app-play-release.aab
```

Every upload to Play needs a higher `versionCode` than the last one (`app/build.gradle.kts`). The GitHub releases use
the same numbers, so bump it once for each release and build both:

```sh
./gradlew assembleGithubRelease bundlePlayRelease
```

## 2. Signing: use the existing key

Play App Signing normally makes a new key. Upload the existing release key instead, so a tablet that has the GitHub
build can take Play updates without uninstalling.

1. When the Console asks how to sign (on the first release, or **Test and release → App integrity → App signing**),
   choose **Use a different key**, then **Export and upload a key from Java keystore**.
2. Download the **PEPK tool** (`pepk.jar`) and the **encryption public key** it offers.
3. In a terminal, run the command the Console shows. Prefer its exact wording, since it may have changed. It looks
   like this, and asks for the keystore and key passwords:

   ```sh
   java -jar pepk.jar --keystore=<path to inkpad-release.jks> --alias=<keyAlias> \
     --output=inkpad-signing-key.zip --include-cert --rsa-aes-encryption \
     --encryption-key-path=<path to encryption_public_key.pem>
   ```

   `keyAlias` and the keystore path are in your `keystore.properties`.
4. Upload `inkpad-signing-key.zip`, then delete it.

Bundles are then uploaded signed with the same key. Google suggests a separate upload key, but that's optional.

## 3. Personal accounts: closed test first

Personal developer accounts made after 13 November 2023 must run a **closed test with at least 12 testers, opted in
for 14 days in a row**, before production can be unlocked.

1. **Test and release → Testing → Closed testing:** create a track and add testers. Use an email list of their Google
   accounts, or a Google Group.
2. Create a release, upload `app-play-release.aab` and add release notes (see below).
3. Finish the store listing and **App content** (sections 4 and 5). Review won't start until they're done.
4. Send the release for review. Once it's approved, share the opt-in link. Testers must opt in, install the app and
   stay opted in.
5. After 14 days with at least 12 testers, go to **Dashboard → Apply for production** and answer the questions about
   the test.

## 4. Store listing

**App name** (max 30): `Inkpad: Handwritten Notes`

> Another notes app on Play is already called "Inkpad Notepad" (by WorkPail). The suffix helps tell them apart. Change
> the name before submitting if you'd rather avoid the overlap altogether.

**Short description** (max 80):

```
Handwrite on real A4 pages or an infinite canvas with your stylus.
```

**Full description** (max 4000):

```
Inkpad is a notebook for your tablet and stylus. Write and draw on real A4 pages, or on an infinite canvas, and keep every notebook organised.

WRITE AND DRAW
• A pressure-sensitive pen, a marker, and an eraser for whole strokes or just part of one
• Fingers pan and zoom, so a resting palm never draws
• Shapes snap clean: lines, circles, rectangles, triangles and polygons
• Lasso to move, resize, duplicate or delete part of a page, or turn it into clean shapes
• Turn handwriting into typed text, recognised on your tablet
• Pages that are A4 portrait, A4 landscape, your tablet's screen, or infinite
• Ruling: blank, lined, grid, dots, Cornell, to-do, music or isometric, on white, cream or dark paper
• Put the date on each page, and start a fresh page each new day

ORGANISE
• Every notebook gets its own colour and pattern from its name: contours, city map, plaid, terrazzo, night sky and more
• Pick a cover style yourself, or add a cover symbol
• Search, sort, pin your favourites and group notebooks into shelves
• Hold a cover to flip through its pages without opening it
• Deleted notebooks stay in Recently deleted for 30 days

KEEP IT SAFE
• Automatic backup copies in a folder you choose on your tablet, which survive reinstalling the app
• Optional cloud copy to a folder in OneDrive, Google Drive or another storage app, as PDFs plus restorable copies
• Optional sync to your own server
• Export a selection, a page or a whole notebook as PDF or PNG

No account, no ads, and no tracking by the developer. Your notebooks stay on your tablet unless you choose to send them somewhere.
```

**Category:** Productivity. **Tags:** Note taking, Productivity.

**Contact details:** Play needs a public email address. Use one you're happy to show on the listing.

**Privacy policy:** `https://github.com/oakljen/inkpad/blob/main/PRIVACY.md`

**Graphics:**

| Asset | File |
| --- | --- |
| App icon, 512 × 512 | `docs/icon.png` |
| Feature graphic, 1024 × 500 | `docs/play/feature-graphic.png` (source `docs/src/play-feature.html`) |
| Screenshots: phone at least 2, 7-inch and 10-inch tablet for tablet featuring | Take on the tablet, then frame them (below) |

Screenshots must show the app as it really is. The drawings in `docs/screenshots` are older mock-ups, so take real
ones on the tablet with notebooks you're happy to show. Then turn each one into a 9:16 store image with a caption:

```sh
python docs/play/frame_screenshot.py screenshot.png "Every notebook gets its own cover" store-1.png
```

Suggested shots: the library with covers, a page of handwriting, shape snapping, handwriting to text, page styles,
and dark paper.

## 5. App content

| Question | Answer |
| --- | --- |
| Privacy policy | The link above |
| App access | All functionality is available without special access |
| Ads | No, the app has no ads |
| Content rating | Category **Utility, Productivity, Communication, or Other**. Answer No to violence, sexual content, language, controlled substances, gambling, users interacting or sharing content with each other, sharing location, and digital purchases. Expect Everyone, PEGI 3. |
| Target audience | 13 and over. Not designed for children. |
| News app | No |
| Advertising ID | No. The app doesn't declare `AD_ID`. |
| Government, financial or health features | None |

### Data safety

The developer receives nothing. Two things do leave the tablet, and they set the answers:

- **Google's ML Kit** (handwriting to text) sends Google diagnostics: device and app details, an identifier for each
  install, performance and error information, and the handwriting languages set up. It is encrypted, and Google says
  it isn't shared with third parties ([ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure)).
- **Sync with your system** (optional) uploads notebooks to a server address the user enters. It must use https.

| Question | Answer |
| --- | --- |
| Does the app collect or share any required user data types? | Yes |
| Is all collected data encrypted in transit? | Yes |
| Can users request that their data is deleted? | No. The developer holds no user data; notebooks are on the user's own tablet, folders and server. |
| **App info and performance → Diagnostics** | Collected, not shared, not optional, purpose **Analytics** (ML Kit) |
| **Device or other IDs** | Collected, not shared, not optional, purpose **Analytics** (ML Kit's per-install identifier) |
| **Files and docs** | Collected, not shared, **optional**, purpose **App functionality** (only when Sync with your system is turned on) |

The cloud copy isn't listed. Inkpad hands the files to a storage app on the tablet, and that app does the uploading.
Exports are shares the user starts. Android's own device backup is Android's, not the app's.

## 6. Release notes for 1.3.0

```
• Every notebook gets its own colour and pattern from its name, or pick a cover style yourself
• Search, sort, pin and group notebooks into shelves
• Hold a cover to preview its pages
• Recently deleted keeps deleted notebooks for 30 days
```
