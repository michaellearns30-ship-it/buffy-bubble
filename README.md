# Buffy Bubble

A small floating chat bubble for Mike. It sits over any app, like a Messenger chat head.
Tap it and a small dark chat panel opens over what Mike is doing. Messages go to the
shared Supabase row, and Buffy's replies show up without a manual refresh. A **Wake**
button in the chat (or sending `check bubble`) wakes Buffy with a high-priority ntfy ping.
You can also send pictures, videos and files: they upload to Supabase Storage and the row
message holds the public link and the file facts. Pictures in messages show inside the
chat: a picture link in Buffy's text, or Mike's own picture file, shows a thumbnail under
the message. Tap it to open the picture full screen with zoom. Screen share is
shutter-only: one picture per tap on the Shutter button, no timer. Pictures and small
videos shared with Buffy are kept in one `Buffy` folder on the phone, and files older
than 30 days are deleted automatically.

- Package: `com.buffy.bubble`
- Version: `0.7.2` (versionCode 10)
- Min Android: 8.0 (API 26). Built against Android 16 (API 36). Target Android 16 (API 36).
- Cost: none. No paid services, no AI model or API key inside the app.

## What it does

1. **Floating bubble** - a small blue chat head drawn with `SYSTEM_ALERT_WINDOW`
   ("Display over other apps"). When the chat panel is closed, the bubble rests as a small
   tab docked on the right edge (like Facebook Chat Heads). Tap the tab and the bubble
   slides out and the chat opens. Drag the tab or the bubble anywhere: it snaps to the
   nearest side edge (left or right), docks as a tab again and remembers its spot. The
   default resting spot is high on the right, away from the bottom game buttons. The
   overlay window is small and not focusable, so taps behind it still reach the app under it.
   A small red dot on the tab or bubble shows unread messages (see item 9).
2. **Chat panel** - tap the tab to open a dark panel at once with the cached messages.
   Newest messages are at the bottom. The header has **★** (starred list), **Shot**
   (screenshot), **-** (minimize) and **X** (close):
   - **Minimize** hides the panel back to the side tab and keeps the text in the text box
     as a draft for next time. Nothing is closed and the bubble stays.
   - **Close** (or Back) hides the panel back to the side tab and drops the unsent text.
     The bubble and the service stay. Only **Stop** in the app turns the bubble off.
   - **Home or Recents**: when Mike presses Home or opens the app switcher, the open panel
     loses window focus and hides back to the side tab (same as Minimize: the draft is
     kept). The bubble service keeps running and the tab stays on screen.
   - When the keyboard opens, the panel reads the keyboard (IME) inset and lifts the chat
     card above the keyboard, so the text box stays visible.
   - The panel also reads the system bar insets (3-button navigation bar or gesture bar)
     and the display cutout. The bottom of the chat card sits above the navigation bar
     area, with the keyboard closed and open. It lifts by the largest bottom inset
     (keyboard, navigation bar or cutout), not their sum. Android 11+ uses
     `WindowInsets.Type.systemBars() | ime() | displayCutout()`.
   - **Opacity**: tap the Opacity chip above the text box to show a slider from 40% to 100%
     for the panel background. Lower values let Mike see the game or app behind the panel.
     The choice is remembered. Message bubbles, chips and the text box never go below 90%
     solid, and text on the panel has a dark shadow, so text stays readable at 40%.
3. **Shared thread** - reads and writes one Supabase row:

   - URL: `https://tlkvwteyhlplrnszjhqv.supabase.co`
   - Key: publishable key (in `SupabaseClient.java`; it is a public client key)
   - Table: `workshop_ledger`, row id `buffy-bubble`
   - Data: `{"messages":[{"from":"mike"|"buffy","text":"...","at":"ISO time"}]}`
   - File messages add optional fields: `url`, `name`, `size`, `type`, `kind`
     (`picture`, `video`, `file` or `screen`).
   - Read: `GET /rest/v1/workshop_ledger?id=eq.buffy-bubble&select=data`
   - Save: `POST /rest/v1/workshop_ledger?on_conflict=id` with
     `Prefer: resolution=merge-duplicates,return=minimal`
   - Poll: every 7 seconds while the panel is open, every 45 seconds while the bubble is
     closed. A poll only reads the one small row.
4. **Sending and states** - each message from Mike shows one of three honest states:
   - **Sending...** (or **Uploading... N%** for a file) - the save or upload is in flight.
   - **Delivered** - the app saved the row, read it back, and the message is really in it.
     "Delivered" means the message reached the shared vault row. It does not mean Buffy
     has answered. Buffy's reply is a separate row entry that comes later from the vault.
   - **Failed · Tap to retry** - the save failed, the read-back failed, or the message was
     missing from the row after the write. Tap it to send again. Retry is safe because
     merge removes duplicates by key. A failed file keeps its local copy for retry.

   The app reads the row, adds the new message, saves the merged list, reads the row back
   to confirm it, then posts `Bubble: <text>` to `https://ntfy.sh/bloodxcode-vault-9482`.
   ntfy is a wake-up ping only; its result does not change the delivered state. A message
   that was still Sending when the app stopped loads as Failed on the next start.
   **Wake Buffy**: tap the **Wake** button beside Send, or send a message that is exactly
   `check bubble` (ignoring case and extra spaces). It does the same thing: it sends
   `check bubble` as a normal message (Sending, Delivered or Failed, with retry), then
   after the row read-back sends the wake ping. The wake ping goes to the same ntfy topic
   with the same `Bubble: check bubble` body, plus the title `Wake Buffy` and priority
   `high`, so a Tasker profile can tell it apart. A short toast says `Wake ping sent` or
   `Wake ping failed`; the message still shows Delivered when only the ping fails.
5. **File, picture and video messages** - buttons above the text box:
   - **Attach** - system file picker for any file, image or video.
   - **Camera** - takes a picture with the phone camera and sends it straight. The picture
     goes to the app cache only; it is not saved to Photos or the gallery.
   - **Video** - records a short clip (up to 15 seconds) and sends it straight. The clip
     goes to the app cache only; it is not saved to Photos or the gallery.
   - **Screen** - asks Android for screen capture (fresh Allow prompt every time), then
     shows a small bar with "Sharing screen · Buffy is not watching live", a **Shutter**
     button and a **Stop** button. There is no timer: each tap on **Shutter** takes exactly
     one picture from the shared screen and sends it. Only the first picture of a session
     sends the ntfy ping; the rest only add messages to the row.
   - **Drive** - opens the same system file picker. On the phone the picker lists Drive as
     a source. There is no Google sign-in or Google Cloud setup inside the app; a full
     Drive API flow is left for a later pass.

   Limits, shown in the app: **50 MB per file**, about **1 GB total** (Supabase Storage
   free tier). Bigger files are rejected before any upload.

6. **Storage bucket** - uploads go to the public Supabase Storage bucket `buffy-bubble`:
   - Upload: `POST /storage/v1/object/buffy-bubble/{path}` with the publishable key,
     `Content-Type` of the file and `x-upsert: true`.
   - Public link: `/storage/v1/object/public/buffy-bubble/{path}`.
   - A **public** bucket is the route that works with only the publishable key. Buffy can
     fetch the link with no signed link and no service key. The bucket has no auto-delete.
   - The bucket `buffy-bubble` now exists and works with the publishable key (Buffy tested
     upload and public read).

7. **Screenshot button** - the **Shot** button in the panel header takes a picture of what
   is behind the bubble:
   - The panel and the bubble are removed from the screen completely (not just made
     transparent). Then Android shows the fresh screen-capture Allow prompt, and only after
     Allow does one frame get captured. So neither Buffy nor the prompt is in the picture.
   - The bubble comes back as its side tab and a small card shows the picture with **Send**,
     **Retake** and **Cancel**. Send adds it to the message (with any draft text as the
     caption) and uploads it like any other picture, kind `picture`. Retake hides
     the bubble again and asks Android again. Cancel deletes the picture.
   - The picture lives in the app cache only and is deleted after send or cancel. It is
     never saved to Photos or the gallery.
   - Screenshot is refused with a short note while timed screen sharing is running (stop
     the share first).
8. **Buffy's replies** - messages with `"from":"buffy"` in the same row. The app only
   renders them.
9. **Red dot for messages** - a small red dot with a count shows on the side tab (and the
   bubble) while the panel is closed and: a reply from Buffy is in the vault row and Mike
   has not opened it yet, or a message from Mike is sending or waiting for a retry. The
   dot clears when the panel opens; replies seen while the panel is open stay seen.
10. **Message menu** - long-press any message bubble (from Mike or from Buffy) to open a
    small menu:
    - **Copy** - copies the message text to the clipboard and shows a short "Copied" toast.
    - **Share** - opens the Android share sheet with the message text.
    - **Star / Unstar** - marks the message with a star. Starred messages are kept on the
      phone and show a "★ Starred" mark under the bubble. The ★ button in the panel header
      opens the list of starred messages (with Unstar on each row).
    - **Info** - shows the message time and the delivery state from the message data
      (Delivered, Sending, Failed, or From Buffy in the vault row).
    - **Reactions** - a row of six emoji (thumbs up, thumbs down, heart, laugh, surprise,
      sad). Tap one to set it, tap the same one again to remove it. The reaction shows
      under the bubble.
    - **Hide on this phone** - hides the message in the app only. The menu says so: "Hides
      it here only. The vault row keeps it." The anon key cannot delete from the vault row,
      so the row is never changed.
    - Stars, reactions and hidden messages are stored on the phone only (app prefs), so the
      shared row format Buffy reads is not changed. Forward and Select more are not built.
11. **Pictures in chat** - a message shows its picture inside the bubble:
    - When a message from Buffy has a picture link in its text (an http(s) link ending in
      `.jpg`, `.jpeg`, `.png`, `.webp` or `.gif`, for example the public Supabase bucket
      link), the app shows the picture under the text. Links that are not pictures are
      ignored and stay as plain text.
    - Mike's own picture and screen messages show a small thumbnail under the file line.
      Other files (video, PDF, and so on) keep their file line only.
    - The picture downloads to the phone and is kept in the app cache, so it shows again
      without a new download. A small box says "Loading picture..." while it loads. If the
      download or decode fails, the box says "Picture failed to load" and shows the link
      as text.
    - Tap any picture to open it full screen: a black viewer with a **Close** button,
      pinch zoom, double-tap zoom (double-tap again to fit) and drag when zoomed. Back
      closes the viewer, not the panel.
    - A Buffy reply with a picture lights the red dot on the bubble like any other reply.
    - The app only reads the row. The row format is not changed.
12. **Buffy folder on the phone** - one folder for pictures and small videos shared with
    Buffy:
    - Path: `/storage/emulated/0/Pictures/Buffy` (shown on the setup screen). Android 11+
      (API 30+) lets an app create, read and delete its own files in the public Pictures
      folder with the File API and no storage permission, so Android 14 and 15 need no
      extra permission. If the public folder cannot be created (for example Android 8-9
      without the storage permission), the app falls back to its own external Pictures
      folder (`Android/data/com.buffy.bubble/files/Pictures/Buffy`), which is still
      visible in Files.
    - Saved there: pictures Mike sends (Attach, Camera, Video, Shot, screen Shutter
      pictures) as `mike-<time>-<name>`, and pictures Buffy sends that the app downloads
      to show as `buffy-<time>-<hash>.<ext>`.
    - The app cache keeps its copy for upload and retry. The Buffy folder copy is the
      lasting one.
    - 30 day clean-up: on app start and after each new save, files older than 30 days are
      deleted oldest first until every file left is 30 days old or newer. Files under 30
      days old are never deleted. The setup screen shows the folder path and this rule.
13. **Quick Settings tile** - "Buffy Bubble" tile opens the chat panel (or the setup screen
    if the permission is off). Add it from the Quick Settings edit screen.
14. **Wake Buffy** - the **Wake** button in the input row (beside Send) sends `check bubble`
    and fires the wake ping. Typing `check bubble` and tapping Send does exactly the same.
    The wake ping is an ntfy message on `bloodxcode-vault-9482` (the topic Tasker catches)
    with title `Wake Buffy` and priority `high`. It does not talk to Buffy's cloud directly:
    the last step from ntfy to Buffy has to be done by Mike's Tasker profile or Wake Hub
    (Wake Hub only listens to Telegram, and its bot token stays on the phone).

## Project layout

```
app/src/main/java/com/buffy/bubble/
  MainActivity.java         setup screen: permission explanation, on/off buttons, Buffy folder line
  BubbleService.java        foreground service, overlay windows, polling loop, cache, send actions
  BubbleView.java           the draggable chat head: side tab, slide out/in, red dot (custom view)
  BubbleState.java          pure state: opacity clamp, unread dot, draft on minimize vs close
  MessageMarks.java         local stars, reactions, hidden messages, time and delivery text
  ImageLinks.java           finds picture links (.jpg/.jpeg/.png/.webp/.gif) in message text
  ImageLoader.java          downloads pictures, memory and disk cache in the app cache,
                            saves a lasting copy in the Buffy folder
  Shutter.java              shutter rule: one picture per tap, no timer (pure Java, tested)
  BuffyFolder.java          Buffy folder names, copy and 30 day clean-up (pure Java, tested)
  BuffyStore.java           finds Pictures/Buffy on the phone and runs the clean-up
  ZoomImageView.java        full screen picture view with pinch and double-tap zoom
  ChatPanel.java            the dark chat panel with toolbar, opacity slider, keyboard lift,
                            picture blocks and the full screen picture viewer
  BubbleTileService.java    Quick Settings tile
  ChatEngine.java           send / upload / delivered / failed / poll logic (pure Java, tested)
  ChatStore.java            row JSON, merge, de-dupe, sort, size helpers (pure Java, tested)
  KeyboardLift.java         bottom margin math for the keyboard inset (pure Java, tested)
  StorageClient.java        Supabase Storage upload and public link (pure Java, tested)
  SupabaseClient.java       REST read and upsert (pure Java)
  NtfyClient.java           ntfy POST and wake ping (pure Java)
  Wake.java                 "check bubble" wake text rule (pure Java, tested)
  Message.java              one message, with optional file fields
  PickerActivity.java       invisible activity: system picker, camera, video, screen prompt
  OutboxProvider.java       serves app-cache capture files to the camera via content://
  ScreenShareService.java   mediaProjection foreground service: shutter-only screen pictures
app/src/test/java/com/buffy/bubble/
  ChatStoreTest.java        ordering, de-dupe, row format, attachment fields, sizes
  ChatEngineTest.java       send, read-back, uploads, progress, retry, ntfy, poll (fake server)
  StorageClientTest.java    storage upload request, public link, honest errors
  KeyboardLiftTest.java     panel lifts by the simulated keyboard inset
  BubbleStateTest.java      opacity clamp, unread dot state, minimize vs close draft
  MessageMarksTest.java     reactions, stars, hidden filter, JSON round trip, info text
  ImageLinksTest.java       picture link detection for .jpg/.jpeg/.png/.webp/.gif, other links ignored
  ShutterTest.java          one picture per tap, no picture without a tap (no timer)
  BuffyFolderTest.java      30 day clean-up oldest first, newer files kept, copy and names
  WakeTest.java             "check bubble" wake text match (case, spaces, other text)
  LiveSupabaseCheck.java    manual live check (run by hand, not part of gradle test)
release/                    signed APK checksums for released versions
```

## Build

Use Gradle 8.7 with JDK 17 and the Android SDK (platform 36, build-tools 36.0.0).

```sh
gradle assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
gradle testDebugUnitTest
```

(`gradle wrapper` adds `./gradlew` if you want the wrapper scripts.)

The release APK is signed in GitHub Actions with a key that is not in the repo.
The workflow writes the key from the `BUFFY_BUBBLE_KEYSTORE_BASE64` secret to
`$RUNNER_TEMP` (outside the repo), passes the other secrets as env vars, and
`app/build.gradle` reads them with no fallback values. CI fails if the APK
certificate is not the expected one. To build a signed release by hand, set
`BUFFY_BUBBLE_KEYSTORE_FILE`, `BUFFY_BUBBLE_STORE_PASSWORD`,
`BUFFY_BUBBLE_KEY_ALIAS` and `BUFFY_BUBBLE_KEY_PASSWORD` in your shell.

### The old signing key is dead

The old key `keystore/buffy-bubble.jks` was committed in this public repo with
its passwords in `app/build.gradle`. Anyone could read them and sign a fake
update. That key is treated as leaked and must never be used again. It was
removed from the repo in v0.7.1 (it is still in older git history, so do not
trust it). The new key is kept only in GitHub Actions secrets. Its certificate
SHA-256 is
`10e5f3a48b5b23e2d90fafd5c2186ace058bc8470f0ba72806f180c8ec91f39d`.

Because the signing key changed, Android will refuse to install v0.7.1 over an
older version. Uninstall the old app first, then install the new APK fresh.

Set `ANDROID_HOME` or create `local.properties` with `sdk.dir=...`.

## Tests

Unit tests run on the normal JVM with JUnit 4:

```sh
gradle testDebugUnitTest
```

124 tests cover: message ordering, de-dupe, row JSON format, attachment fields, cache
round trip, Sending -> Delivered only after row read-back, Failed on save failure or
missing from the row, retry, ntfy after confirmed delivery, polling for Buffy replies,
keyboard lift math, file size formatting and limits, Storage upload request and public
link, upload progress, attachment upload failure and retry, no second upload when only
the row save failed, too-big file rejection before any network call, screen still
messages, opacity clamp (40..100) and solid control alpha at the lowest opacity, unread
red dot state (Buffy replies, sending, waiting, clears on open, replies seen while open),
minimize (keeps draft) vs close (drops draft), navigation bar and cutout inset lift
(3-button bar, gesture bar, keyboard open, cutout, never the sum), and message marks
(reaction set/replace/remove, star toggle and starred list order, hide filter, JSON
round trip, time and delivery text), picture link detection (the five picture extensions,
case, query strings, links inside a sentence, surrounding punctuation, non-picture and
non-http links ignored, first picture wins, attachment link or text link), and the red dot
for a Buffy reply with a picture link, the shutter rule (one picture per tap, no picture
without a tap, pending taps dropped on stop), and the Buffy folder (30 day clean-up
deletes old files oldest first, keeps files 30 days old or newer, ignores subfolders,
copy with unique names, clean-up after each save, file names), and the wake button
(`check bubble` match ignoring case and spaces, wake ping body, title and high priority
after confirmed delivery, failed ping keeps Delivered, failed save sends no ping and
retry fires it, normal chat has no wake title).

The live row check is manual and uses the real network. It needs only the four pure-Java
classes plus the `org.json` jar (the Gradle cache has it after a test run):

```sh
JSON=$(find ~/.gradle/caches -name "json-20240303.jar" | head -1)
mkdir -p /tmp/liveclasses
javac -cp "$JSON" -d /tmp/liveclasses \
  app/src/main/java/com/buffy/bubble/Message.java \
  app/src/main/java/com/buffy/bubble/ChatStore.java \
  app/src/main/java/com/buffy/bubble/SupabaseClient.java \
  app/src/main/java/com/buffy/bubble/NtfyClient.java \
  app/src/test/java/com/buffy/bubble/LiveSupabaseCheck.java
java -cp "/tmp/liveclasses:$JSON" com.buffy.bubble.LiveSupabaseCheck
```

It reads the real `buffy-bubble` row and writes only to `buffy-bubble-selftest`. The
publishable key cannot delete rows, so that self-test row stays in the table.

## Phone checks not possible in the cloud

- Real camera and video recorder on the OnePlus 12 (content:// outbox handoff, no gallery copy).
- Real system file picker, and Drive shown as a picker source.
- Real screen capture prompt, the status bar chip, preview window and Stop button.
- Real uploads to the `buffy-bubble` bucket from the phone (the bucket works; Buffy tested upload and public read).
- Real keyboard behavior on the OnePlus 12.
- Side tab look, slide out/in, dragging and snapping on the phone.
- Home and Recents hiding the panel to the tab (the panel window focus-loss path).
- The Screenshot flow on the phone: bubble hidden before the Allow prompt, the picture
  content, Send / Retake / Cancel, and that nothing appears in Photos.
- The opacity slider look on the phone at 40% over a bright game screen.
- The red dot and count look on the tab over other apps.
- The chat card sitting above the 3-button navigation bar or gesture bar on the phone,
  with the keyboard closed and open.
- The long-press message menu on the phone: Copy toast, Share sheet, Star and the starred
  list, Info, reactions, Hide on this phone, and that they stay after an app restart.
- Pictures inside chat on the phone: a Buffy picture link showing under the text, the
  loading box, a failed picture showing "Picture failed to load" with the link, Mike's own
  picture thumbnail, the full screen viewer, pinch and double-tap zoom, and Back closing
  the viewer only.
- Screen share on the phone: the Shutter bar, one picture per tap, no automatic pictures,
  the Stop button, and the system Allow prompt.
- The Buffy folder on the phone: `/storage/emulated/0/Pictures/Buffy` visible in the Files
  app, copies of Mike's and Buffy's pictures, the 30 day clean-up, and the storage line on
  the setup screen.
- The Wake button on the phone: the toast (`Wake ping sent` / `Wake ping failed`), the ntfy
  notification with title `Wake Buffy`, and that the Tasker profile really wakes Buffy.
- Android 16 (API 36) edge-to-edge display on the phone: with targetSdk 36 Android draws
  the app behind the system bars. Check that the setup screen and the chat panel still
  sit clear of the status bar, navigation bar and cutout, with the keyboard closed and open.

## Install on a OnePlus 12 (ColorOS / OxygenOS)

1. Copy the APK to the phone, or open the release asset link on the phone.
2. Tap the APK. If asked, allow "Install unknown apps" for Files or Chrome.
3. Open **Buffy Bubble**.
4. Tap **Allow display over other apps**. Find **Buffy Bubble** in the list and turn it on.
   (Path: Settings > Apps > Special app access > Display over other apps > Buffy Bubble.)
5. Go back to the app and tap **Turn on bubble**. Allow notifications if asked.
6. Open any app. The blue bubble is there. Tap it to chat. Drag it to move it.

If ColorOS closes the bubble in the background, open Settings > Apps > Special app
access > Display over other apps, or Settings > Apps > Buffy Bubble > Battery and set it
to **Don't optimize** (or allow background activity). The bubble runs as a foreground
service with a small ongoing notification.
