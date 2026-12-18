package com.buffy.bubble;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Chat state and network flow, with no Android imports.
 *
 * Send states for Mike's messages:
 *   pending   - the save (or file upload) is in flight; shows "Sending..." or "Uploading... N%"
 *   delivered - the row was read back and the message is really in it
 *   failed    - the save failed, the read-back failed, or the message is not in the row
 *               after the write; shows "Failed, tap to retry"
 *
 * "Delivered" means the message reached the shared vault row. It does not mean Buffy
 * has answered. Buffy's reply is a separate row entry that comes later from the vault.
 *
 * A text message that is exactly "check bubble" (ignoring case and extra spaces) is a
 * wake: after the row read-back it sends the wake ping instead of a normal ntfy ping.
 *
 * File messages (picture, video, file, screen still) are uploaded to Supabase Storage
 * first. The row message then holds the public link and the file facts (name, size, type).
 *
 * All state changes happen through the posted runnables, so the caller can use a single
 * UI thread (Handler) in the app and a direct executor in unit tests.
 */
public final class ChatEngine {
    public interface Ui {
        void post(Runnable r);
    }

    public interface Listener {
        /** Called after the local list or status changes. scrollToBottom is true after a send. */
        void onChanged(List<Message> messages, Set<String> failedKeys, Set<String> pendingKeys,
                       Map<String, Integer> progress, boolean scrollToBottom);

        /**
         * Called on the UI thread when a wake message ("check bubble") reached the row.
         * pingOk is the ntfy wake ping result. It does not change the delivered state.
         */
        default void onWakeResult(boolean pingOk) {
        }
    }

    private final SupabaseClient supabase;
    private final NtfyClient ntfy;
    private final StorageClient storage;
    private final Executor io;
    private final Ui ui;

    private List<Message> messages = new ArrayList<>();
    private final Set<String> failedKeys = new LinkedHashSet<>();
    private final Set<String> pendingKeys = new LinkedHashSet<>();
    private final Map<String, Integer> progress = new LinkedHashMap<>();
    /** Local cache copies of files waiting to upload or be retried, keyed by message key. */
    private final Map<String, File> localFiles = new HashMap<>();
    private final Map<String, String> objectPaths = new HashMap<>();
    private final Set<String> uploadedKeys = new LinkedHashSet<>();
    private final Map<String, Boolean> notifyOnConfirm = new HashMap<>();
    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);
    private Listener listener;

    public ChatEngine(SupabaseClient supabase, NtfyClient ntfy, StorageClient storage,
                      Executor io, Ui ui) {
        this.supabase = supabase;
        this.ntfy = ntfy;
        this.storage = storage;
        this.io = io;
        this.ui = ui;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /**
     * Loads messages from the local cache. No network.
     * A message that was still pending when the app stopped was never confirmed, so it is
     * loaded as failed. Retry is safe: merge removes duplicates by key.
     */
    public void loadCached(List<Message> cached, Set<String> cachedFailedKeys,
                           Set<String> cachedPendingKeys) {
        messages = ChatStore.merge(cached, Collections.<Message>emptyList());
        failedKeys.clear();
        pendingKeys.clear();
        progress.clear();
        if (cachedFailedKeys != null) failedKeys.addAll(cachedFailedKeys);
        if (cachedPendingKeys != null) failedKeys.addAll(cachedPendingKeys);
    }

    public List<Message> messages() {
        return Collections.unmodifiableList(new ArrayList<>(messages));
    }

    public Set<String> failedKeys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(failedKeys));
    }

    public Set<String> pendingKeys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(pendingKeys));
    }

    public Map<String, Integer> progress() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(progress));
    }

    /** Fetches the row in the background and merges any new Buffy replies. Failures are silent. */
    public void poll() {
        if (!pollInFlight.compareAndSet(false, true)) return;
        io.execute(() -> {
            List<Message> remote = null;
            try {
                remote = supabase.fetchMessages();
            } catch (Exception ignored) {
                // Keep the local cache. The next poll will try again.
            } finally {
                pollInFlight.set(false);
            }
            if (remote != null) {
                final List<Message> fresh = remote;
                ui.post(() -> applyRemote(fresh));
            }
        });
    }

    private void applyRemote(List<Message> remote) {
        List<Message> merged = ChatStore.merge(messages, remote);
        if (!merged.equals(messages)) {
            messages = merged;
            notifyChanged(false);
        }
    }

    /** Adds Mike's message as pending (Sending...), then saves it and confirms it is in the row. */
    public void send(String rawText) {
        if (rawText == null) return;
        String text = rawText.trim();
        if (text.isEmpty()) return;
        Message msg = new Message(Message.FROM_MIKE, text, ChatStore.nowIso());
        messages = ChatStore.merge(messages, Collections.singletonList(msg));
        failedKeys.remove(msg.key());
        pendingKeys.add(msg.key());
        notifyChanged(true);
        push(msg);
    }

    /**
     * Queues a local file: upload it to Storage, then save a row message with the public
     * link and the file facts.
     *
     * @param file        local cache copy (deleted after confirmed delivery)
     * @param kind        "picture", "video", "file" or "screen"
     * @param mime        MIME type, for example image/jpeg
     * @param displayName original file name shown in the message
     * @param caption     optional text from the message box
     * @return false if the file is missing, empty, or larger than the 50 MB limit
     */
    public boolean sendAttachment(File file, String kind, String mime, String displayName,
                                  String caption) {
        return sendAttachment(file, kind, mime, displayName, caption, true);
    }

    /**
     * Same as the five-argument version, but notify=false skips the ntfy wake-up ping.
     * Screen stills use this: the first still of a share session wakes Buffy, the rest
     * only add messages to the vault row so ntfy is not flooded every few seconds.
     */
    public boolean sendAttachment(File file, String kind, String mime, String displayName,
                                  String caption, boolean notify) {
        if (file == null || !file.exists() || !file.isFile()) return false;
        long size = file.length();
        if (size <= 0L || size > ChatStore.MAX_FILE_BYTES) return false;

        String k = kind == null || kind.isEmpty() ? "file" : kind;
        String type = mime == null || mime.isEmpty() ? guessMime(displayName) : mime;
        String name = displayName == null || displayName.trim().isEmpty() ? "file" : displayName.trim();
        String path = buildObjectPath(k, name);
        String url = storage.publicUrl(path);
        String at = ChatStore.nowIso();
        String summary = name + " (" + type + ", " + ChatStore.prettySize(size) + ")\n" + url;
        String cap = caption == null ? "" : caption.trim();
        String text;
        if ("screen".equals(k)) {
            text = "Screen picture sent\n" + summary;
        } else if (!cap.isEmpty()) {
            text = cap + "\n" + summary;
        } else {
            text = label(k) + " sent\n" + summary;
        }

        Message msg = new Message(Message.FROM_MIKE, text, at, url, name, size, type, k);
        messages = ChatStore.merge(messages, Collections.singletonList(msg));
        failedKeys.remove(msg.key());
        pendingKeys.add(msg.key());
        progress.put(msg.key(), 0);
        localFiles.put(msg.key(), file);
        objectPaths.put(msg.key(), path);
        notifyOnConfirm.put(msg.key(), notify);
        notifyChanged(true);
        pushAttachment(msg);
        return true;
    }

    /** Retries a failed message. It shows as Sending/Uploading until the row read-back confirms it. */
    public void retry(Message msg) {
        if (msg == null) return;
        failedKeys.remove(msg.key());
        pendingKeys.add(msg.key());
        if (msg.hasAttachment()) {
            progress.put(msg.key(), 0);
            notifyChanged(false);
            pushAttachment(msg);
        } else {
            notifyChanged(false);
            push(msg);
        }
    }

    private void push(final Message msg) {
        io.execute(() -> {
            boolean confirmed = false;
            List<Message> after = null;
            try {
                // Read first so a new Buffy reply is not overwritten, then upsert the merged list.
                List<Message> remote = supabase.fetchMessages();
                List<Message> toSave = ChatStore.merge(remote, Collections.singletonList(msg));
                supabase.saveMessages(toSave);
                // Read the row back. Show Delivered only when the message is really in it.
                after = supabase.fetchMessages();
                confirmed = after.contains(msg);
            } catch (Exception e) {
                confirmed = false;
            }
            boolean wake = Wake.isWakeText(msg.text);
            boolean pingOk = false;
            if (confirmed) {
                // ntfy is a wake-up ping only. Its result does not change the delivered state.
                pingOk = wake ? ntfy.publishWake(msg.text) : ntfy.publish(msg.text);
            }
            final boolean ok = confirmed;
            final boolean wakeSent = wake && confirmed;
            final boolean wakePingOk = pingOk;
            final List<Message> fresh = after;
            ui.post(() -> {
                if (fresh != null) {
                    messages = ChatStore.merge(messages, fresh);
                }
                pendingKeys.remove(msg.key());
                progress.remove(msg.key());
                if (ok) {
                    failedKeys.remove(msg.key());
                } else {
                    failedKeys.add(msg.key());
                }
                notifyChanged(false);
                if (wakeSent && listener != null) {
                    listener.onWakeResult(wakePingOk);
                }
            });
        });
    }

    private void pushAttachment(final Message msg) {
        final String key = msg.key();
        io.execute(() -> {
            boolean confirmed = false;
            List<Message> after = null;
            try {
                if (!uploadedKeys.contains(key)) {
                    File file = localFiles.get(key);
                    String path = objectPaths.get(key);
                    if (file == null || !file.exists() || path == null) {
                        throw new IOException("local file is missing");
                    }
                    final int[] lastPosted = {-1};
                    storage.upload(path, msg.type, file, pct -> {
                        if (pct >= 100 || pct - lastPosted[0] >= 5) {
                            lastPosted[0] = pct;
                            final int shown = pct;
                            ui.post(() -> {
                                if (pendingKeys.contains(key)) {
                                    progress.put(key, shown);
                                    notifyChanged(false);
                                }
                            });
                        }
                    });
                    uploadedKeys.add(key);
                }
                List<Message> remote = supabase.fetchMessages();
                List<Message> toSave = ChatStore.merge(remote, Collections.singletonList(msg));
                supabase.saveMessages(toSave);
                after = supabase.fetchMessages();
                confirmed = after.contains(msg);
            } catch (Exception e) {
                confirmed = false;
            }
            Boolean notify = notifyOnConfirm.get(key);
            if (confirmed && (notify == null || notify)) {
                ntfy.publish(msg.text);
            }
            final boolean ok = confirmed;
            final List<Message> fresh = after;
            ui.post(() -> {
                if (fresh != null) {
                    messages = ChatStore.merge(messages, fresh);
                }
                progress.remove(key);
                pendingKeys.remove(key);
                if (ok) {
                    failedKeys.remove(key);
                    notifyOnConfirm.remove(key);
                    // Remove our own temporary copy in the app cache only.
                    File temp = localFiles.remove(key);
                    if (temp != null) temp.delete();
                } else {
                    failedKeys.add(key);
                }
                notifyChanged(false);
            });
        });
    }

    private void notifyChanged(boolean scrollToBottom) {
        if (listener != null) {
            listener.onChanged(messages(), failedKeys(), pendingKeys(), progress(), scrollToBottom);
        }
    }

    private static String label(String kind) {
        if ("picture".equals(kind)) return "Picture";
        if ("video".equals(kind)) return "Video";
        return "File";
    }

    private static String buildObjectPath(String kind, String name) {
        String folder;
        if ("screen".equals(kind)) folder = "screen";
        else if ("picture".equals(kind)) folder = "pictures";
        else if ("video".equals(kind)) folder = "videos";
        else folder = "files";
        String ext = extensionOf(name);
        String stamp = ChatStore.nowIso().replaceAll("[-:.TZ]", "");
        String rnd = Long.toHexString(System.nanoTime() & 0xFFFFFL);
        return folder + "/" + folder + "-" + stamp + "-" + rnd + (ext.isEmpty() ? "" : "." + ext);
    }

    static String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        String ext = name.substring(dot + 1).toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9]", "");
        return ext.length() > 8 ? ext.substring(0, 8) : ext;
    }

    static String guessMime(String name) {
        String ext = extensionOf(name);
        switch (ext) {
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "png":
                return "image/png";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            case "mp4":
            case "m4v":
                return "video/mp4";
            case "mov":
                return "video/quicktime";
            case "webm":
                return "video/webm";
            case "pdf":
                return "application/pdf";
            case "txt":
                return "text/plain";
            default:
                return "application/octet-stream";
        }
    }
}
