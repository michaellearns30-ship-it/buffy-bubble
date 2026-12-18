package com.buffy.bubble;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Chat state and network flow, with no Android imports.
 *
 * Send states for Mike's messages:
 *   pending   - the save is in flight; shows "Sending..."
 *   delivered - the row was read back and the message is really in it
 *   failed    - the save failed, the read-back failed, or the message is not in the row
 *               after the write; shows "Failed, tap to retry"
 *
 * "Delivered" means the message reached the shared vault row. It does not mean Buffy
 * has answered. Buffy's reply is a separate row entry that comes later from the vault.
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
                       boolean scrollToBottom);
    }

    private final SupabaseClient supabase;
    private final NtfyClient ntfy;
    private final Executor io;
    private final Ui ui;

    private List<Message> messages = new ArrayList<>();
    private final Set<String> failedKeys = new LinkedHashSet<>();
    private final Set<String> pendingKeys = new LinkedHashSet<>();
    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);
    private Listener listener;

    public ChatEngine(SupabaseClient supabase, NtfyClient ntfy, Executor io, Ui ui) {
        this.supabase = supabase;
        this.ntfy = ntfy;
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

    /** Retries a failed message. It shows as Sending... until the row read-back confirms it. */
    public void retry(Message msg) {
        if (msg == null) return;
        failedKeys.remove(msg.key());
        pendingKeys.add(msg.key());
        notifyChanged(false);
        push(msg);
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
            if (confirmed) {
                // ntfy is a wake-up ping only. Its result does not change the delivered state.
                ntfy.publish(msg.text);
            }
            final boolean ok = confirmed;
            final List<Message> fresh = after;
            ui.post(() -> {
                if (fresh != null) {
                    messages = ChatStore.merge(messages, fresh);
                }
                pendingKeys.remove(msg.key());
                if (ok) {
                    failedKeys.remove(msg.key());
                } else {
                    failedKeys.add(msg.key());
                }
                notifyChanged(false);
            });
        });
    }

    private void notifyChanged(boolean scrollToBottom) {
        if (listener != null) {
            listener.onChanged(messages(), failedKeys(), pendingKeys(), scrollToBottom);
        }
    }
}
