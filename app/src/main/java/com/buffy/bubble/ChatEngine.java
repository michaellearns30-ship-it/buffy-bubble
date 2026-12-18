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
 * All state changes happen through the posted runnables, so the caller can use a single
 * UI thread (Handler) in the app and a direct executor in unit tests.
 */
public final class ChatEngine {
    public interface Ui {
        void post(Runnable r);
    }

    public interface Listener {
        /** Called after the local list or status changes. scrollToBottom is true after a send. */
        void onChanged(List<Message> messages, Set<String> failedKeys, boolean scrollToBottom);
    }

    private final SupabaseClient supabase;
    private final NtfyClient ntfy;
    private final Executor io;
    private final Ui ui;

    private List<Message> messages = new ArrayList<>();
    private final Set<String> failedKeys = new LinkedHashSet<>();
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

    /** Loads messages from the local cache. No network. */
    public void loadCached(List<Message> cached, Set<String> cachedFailedKeys) {
        messages = ChatStore.merge(cached, Collections.<Message>emptyList());
        failedKeys.clear();
        if (cachedFailedKeys != null) failedKeys.addAll(cachedFailedKeys);
    }

    public List<Message> messages() {
        return Collections.unmodifiableList(new ArrayList<>(messages));
    }

    public Set<String> failedKeys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(failedKeys));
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

    /** Adds Mike's message at once (shown as Sent), then saves it and pings ntfy. */
    public void send(String rawText) {
        if (rawText == null) return;
        String text = rawText.trim();
        if (text.isEmpty()) return;
        Message msg = new Message(Message.FROM_MIKE, text, ChatStore.nowIso());
        messages = ChatStore.merge(messages, Collections.singletonList(msg));
        failedKeys.remove(msg.key());
        notifyChanged(true);
        push(msg);
    }

    /** Retries a message marked Not sent. It shows as Sent again at once. */
    public void retry(Message msg) {
        if (msg == null) return;
        failedKeys.remove(msg.key());
        notifyChanged(false);
        push(msg);
    }

    private void push(final Message msg) {
        io.execute(() -> {
            boolean ok = false;
            try {
                // Read first so a new Buffy reply is not overwritten, then upsert the merged list.
                List<Message> remote = supabase.fetchMessages();
                List<Message> toSave = ChatStore.merge(remote, Collections.singletonList(msg));
                supabase.saveMessages(toSave);
                ok = true;
            } catch (Exception e) {
                ok = false;
            }
            if (ok) {
                ntfy.publish(msg.text);
            }
            final boolean success = ok;
            ui.post(() -> {
                if (success) {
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
            listener.onChanged(messages(), failedKeys(), scrollToBottom);
        }
    }
}
