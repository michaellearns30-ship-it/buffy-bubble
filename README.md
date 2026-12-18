# Buffy Bubble

A small floating chat bubble for Mike. It sits over any app, like a Messenger chat head.
Tap it and a small dark chat panel opens over what Mike is doing. Messages go to the
shared Supabase row, and Buffy's replies show up without a manual refresh. You can also
send pictures, videos and files: they upload to Supabase Storage and the row message holds
the public link and the file facts.

- Package: `com.buffy.bubble`
- Version: `0.3.0` (versionCode 4)
- Min Android: 8.0 (API 26). Built and tested against Android 15 (API 35).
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
   Newest messages are at the bottom. The header has **Shot** (screenshot), **-** (minimize)
   and **X** (close):
   - **Minimize** hides the panel back to the side tab and keeps the text in the text box
     as a draft for next time. Nothing is closed and the bubble stays.
   - **Close** (or Back) hides the panel back to the side tab and drops the unsent text.
     The bubble and the service stay. Only **Stop** in the app turns the bubble off.
   - **Home or Recents**: when Mike presses Home or opens the app switcher, the open panel
     loses window focus and hides back to the side tab (same as Minimize: the draft is
     kept). The bubble service keeps running and the tab stays on screen.
   - When the keyboard opens, the panel reads the keyboard (IME) inset and lifts the chat
     card above the keyboard, so the text box stays visible.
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
5. **File, picture and video messages** - buttons above the text box:
   - **Attach** - system file picker for any file, image or video.
   - **Camera** - takes a picture with the phone camera and sends it straight. The picture
     goes to the app cache only; it is not saved to Photos or the gallery.
   - **Video** - records a short clip (up to 15 seconds) and sends it straight. The clip
     goes to the app cache only; it is not saved to Photos or the gallery.
   - **Screen** - asks Android for screen capture (fresh Allow prompt every time), then
     sends a still picture every 3, 4 or 5 seconds. A small preview window shows "Buffy is
     not watching live", the interval (tap to change) and a Stop button. Only the first
     still of a session sends the ntfy ping; the rest only add messages to the row.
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
   - The publishable key cannot create a bucket. Mike must create the public bucket
     `buffy-bubble` once in the Supabase dashboard (Storage > New bucket, Public bucket
     on) and allow anon insert/select for it. Until then, file uploads end in
     "Failed · Tap to retry" and no row message is written.

   Example policies (Dashboard > Storage > Policies, or SQL editor):

   ```sql
   -- allow the app (anon publishable key) to upload into the buffy-bubble bucket
   create policy "buffy bubble upload"
   on storage.objects for insert to anon
   with check (bucket_id = 'buffy-bubble');

   -- allow reading objects in the buffy-bubble bucket
   create policy "buffy bubble read"
   on storage.objects for select to anon
   using (bucket_id = 'buffy-bubble');
   ```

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
10. **Quick Settings tile** - "Buffy Bubble" tile opens the chat panel (or the setup screen
    if the permission is off). Add it from the Quick Settings edit screen.

## Project layout

```
app/src/main/java/com/buffy/bubble/
  MainActivity.java         setup screen: permission explanation and on/off buttons
  BubbleService.java        foreground service, overlay windows, polling loop, cache, send actions
  BubbleView.java           the draggable chat head: side tab, slide out/in, red dot (custom view)
  BubbleState.java          pure state: opacity clamp, unread dot, draft on minimize vs close
  ChatPanel.java            the dark chat panel with toolbar, opacity slider, keyboard lift
  BubbleTileService.java    Quick Settings tile
  ChatEngine.java           send / upload / delivered / failed / poll logic (pure Java, tested)
  ChatStore.java            row JSON, merge, de-dupe, sort, size helpers (pure Java, tested)
  KeyboardLift.java         bottom margin math for the keyboard inset (pure Java, tested)
  StorageClient.java        Supabase Storage upload and public link (pure Java, tested)
  SupabaseClient.java       REST read and upsert (pure Java)
  NtfyClient.java           ntfy POST (pure Java)
  Message.java              one message, with optional file fields
  PickerActivity.java       invisible activity: system picker, camera, video, screen prompt
  OutboxProvider.java       serves app-cache capture files to the camera via content://
  ScreenShareService.java   mediaProjection foreground service: still screen pictures on a timer
app/src/test/java/com/buffy/bubble/
  ChatStoreTest.java        ordering, de-dupe, row format, attachment fields, sizes
  ChatEngineTest.java       send, read-back, uploads, progress, retry, ntfy, poll (fake server)
  StorageClientTest.java    storage upload request, public link, honest errors
  KeyboardLiftTest.java     panel lifts by the simulated keyboard inset
  BubbleStateTest.java      opacity clamp, unread dot state, minimize vs close draft
  LiveSupabaseCheck.java    manual live check (run by hand, not part of gradle test)
keystore/buffy-bubble.jks release signing key (self-signed, sideload only)
release/                    signed APK checksums for released versions
```

## Build

Use Gradle 8.7 with JDK 17 and the Android SDK (platform 35, build-tools 35.0.0).

```sh
gradle assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
gradle testDebugUnitTest
```

(`gradle wrapper` adds `./gradlew` if you want the wrapper scripts.)

The APK is signed with `keystore/buffy-bubble.jks` (alias `buffy-bubble`,
password `buffyBubble2026`). That key is committed on purpose so future versions can be
signed with the same key and installed over this one. It has no store value.

Set `ANDROID_HOME` or create `local.properties` with `sdk.dir=...`.

## Tests

Unit tests run on the normal JVM with JUnit 4:

```sh
gradle testDebugUnitTest
```

63 tests cover: message ordering, de-dupe, row JSON format, attachment fields, cache
round trip, Sending -> Delivered only after row read-back, Failed on save failure or
missing from the row, retry, ntfy after confirmed delivery, polling for Buffy replies,
keyboard lift math, file size formatting and limits, Storage upload request and public
link, upload progress, attachment upload failure and retry, no second upload when only
the row save failed, too-big file rejection before any network call, screen still
messages, opacity clamp (40..100) and solid control alpha at the lowest opacity, unread
red dot state (Buffy replies, sending, waiting, clears on open, replies seen while open),
and minimize (keeps draft) vs close (drops draft).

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
- Real uploads to the `buffy-bubble` bucket once Mike creates it.
- Real keyboard behavior on the OnePlus 12.
- Side tab look, slide out/in, dragging and snapping on the phone.
- Home and Recents hiding the panel to the tab (the panel window focus-loss path).
- The Screenshot flow on the phone: bubble hidden before the Allow prompt, the picture
  content, Send / Retake / Cancel, and that nothing appears in Photos.
- The opacity slider look on the phone at 40% over a bright game screen.
- The red dot and count look on the tab over other apps.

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
