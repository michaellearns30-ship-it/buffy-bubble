# Buffy Bubble

A small floating chat bubble for Mike. It sits over any app, like a Messenger chat head.
Tap it and a small dark chat panel opens over what Mike is doing. Messages go to the
shared Supabase row, and Buffy's replies show up without a manual refresh.

- Package: `com.buffy.bubble`
- Version: `0.1.1`
- Min Android: 8.0 (API 26). Built and tested against Android 15 (API 35).
- Cost: none. No paid services, no AI model or API key inside the app.

## What it does

1. **Floating bubble** - a small blue bubble drawn with `SYSTEM_ALERT_WINDOW`
   ("Display over other apps"). Drag it anywhere; it snaps to the left or right edge and
   remembers its place. The overlay window is small and not focusable, so taps behind it
   still reach the app under it.
2. **Chat panel** - tap the bubble to open a dark panel at once with the cached messages.
   Newest messages are at the bottom. Tap outside the panel, tap the X, or press Back to
   close it. The bubble stays. When the keyboard opens, the panel reads the keyboard
   (IME) inset and lifts the chat card above the keyboard, so the text box stays visible.
3. **Shared thread** - reads and writes one Supabase row:

   - URL: `https://tlkvwteyhlplrnszjhqv.supabase.co`
   - Key: publishable key (in `SupabaseClient.java`; it is a public client key)
   - Table: `workshop_ledger`, row id `buffy-bubble`
   - Data: `{"messages":[{"from":"mike"|"buffy","text":"...","at":"ISO time"}]}`
   - Read: `GET /rest/v1/workshop_ledger?id=eq.buffy-bubble&select=data`
   - Save: `POST /rest/v1/workshop_ledger?on_conflict=id` with
     `Prefer: resolution=merge-duplicates,return=minimal`
   - Poll: every 7 seconds while the panel is open, every 45 seconds while the bubble is
     closed. A poll only reads the one small row.
4. **Sending and states** - each message from Mike shows one of three honest states:
   - **Sending...** - the save is in flight.
   - **Delivered** - the app saved the row, read it back, and the message is really in it.
     "Delivered" means the message reached the shared vault row. It does not mean Buffy
     has answered. Buffy's reply is a separate row entry that comes later from the vault.
   - **Failed · Tap to retry** - the save failed, the read-back failed, or the message was
     missing from the row after the write. Tap it to send again. Retry is safe because
     merge removes duplicates by key.

   The app reads the row, adds the new message, saves the merged list, reads the row back
   to confirm it, then posts `Bubble: <text>` to `https://ntfy.sh/bloodxcode-vault-9482`.
   ntfy is a wake-up ping only; its result does not change the delivered state. A message
   that was still Sending when the app stopped loads as Failed on the next start.
5. **Buffy's replies** - messages with `"from":"buffy"` in the same row. The app only
   renders them.
6. **Quick Settings tile** - "Buffy Bubble" tile opens the chat panel (or the setup screen
   if the permission is off). Add it from the Quick Settings edit screen.

## Project layout

```
app/src/main/java/com/buffy/bubble/
  MainActivity.java       setup screen: permission explanation and on/off buttons
  BubbleService.java      foreground service, overlay windows, polling loop, cache
  BubbleView.java         the draggable chat head (custom view)
  ChatPanel.java          the dark chat panel (custom view tree, lifts on IME inset)
  BubbleTileService.java  Quick Settings tile
  ChatEngine.java         send / delivered / failed / poll logic (pure Java, unit tested)
  ChatStore.java          row JSON, merge, de-dupe, sort (pure Java, unit tested)
  KeyboardLift.java       bottom margin math for the keyboard inset (pure Java)
  SupabaseClient.java     REST read and upsert (pure Java)
  NtfyClient.java         ntfy POST (pure Java)
  Message.java            one message
app/src/test/java/com/buffy/bubble/
  ChatStoreTest.java      ordering, de-dupe, row format, cache round trip
  ChatEngineTest.java     send, row read-back, Delivered/Failed, retry, ntfy, poll
  KeyboardLiftTest.java   panel lifts by the simulated keyboard inset
  LiveSupabaseCheck.java  manual live check (run by hand, not part of gradle test)
keystore/buffy-bubble.jks release signing key (self-signed, sideload only)
release/                  signed APK checksum for v0.1.1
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

28 tests cover: message ordering, de-dupe, row JSON format, cache round trip, send,
Sending -> Delivered only after row read-back, Failed on save failure or missing from the
row, retry, ntfy after confirmed delivery, polling for Buffy replies, and lifting the
panel by a simulated keyboard inset.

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

## Install on a OnePlus 12 (ColorOS / OxygenOS)

1. Copy the APK to the phone, or open the release asset link on the phone.
2. Tap the APK. If asked, allow "Install unknown apps" for Files or Chrome.
3. Open **Buffy Bubble**.
4. Tap **Allow display over other apps**. Find **Buffy Bubble** in the list and turn it on.
   (Path: Settings > Apps > Special app access > Display over other apps > Buffy Bubble.)
5. Go back to the app and tap **Turn on bubble**. Allow notifications if asked.
6. Open any app. The blue bubble is there. Tap it to chat. Drag it to move it.

If ColorOS closes the bubble in the background, open Settings > Apps > Buffy Bubble >
Battery and set it to **Don't optimize** (or allow background activity). The bubble runs
as a foreground service with a small ongoing notification.
