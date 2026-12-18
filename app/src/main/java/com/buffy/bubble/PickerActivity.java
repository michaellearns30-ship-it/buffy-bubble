package com.buffy.bubble;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Invisible activity that runs the system picker, camera, video recorder or screen prompt
 * and sends the result to BubbleService. Captures stay in the app cache: nothing is saved
 * to Photos or the gallery.
 */
public class PickerActivity extends Activity {
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_CAPTION = "caption";
    private static final int REQ_PICK = 101;
    private static final int REQ_CAMERA = 102;
    private static final int REQ_VIDEO = 103;
    private static final int REQ_SCREEN = 104;
    private static final int REQ_SHOT = 105;
    private static final int MAX_VIDEO_SECONDS = 15;

    private String mode;
    private String caption;
    private String pendingFilePath;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            mode = savedInstanceState.getString(EXTRA_MODE);
            caption = savedInstanceState.getString(EXTRA_CAPTION);
            pendingFilePath = savedInstanceState.getString("pending_path");
        } else {
            mode = getIntent().getStringExtra(EXTRA_MODE);
            caption = getIntent().getStringExtra(EXTRA_CAPTION);
        }
        if (mode == null) mode = "pick";
        if (caption == null) caption = "";
        if (savedInstanceState == null) launch();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(EXTRA_MODE, mode);
        outState.putString(EXTRA_CAPTION, caption);
        outState.putString("pending_path", pendingFilePath);
    }

    private void launch() {
        try {
            if ("screen".equals(mode) || "shot".equals(mode)) {
                MediaProjectionManager mpm =
                        (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                // A fresh system prompt every time. Android 14+ requires consent for each session.
                startActivityForResult(mpm.createScreenCaptureIntent(),
                        "shot".equals(mode) ? REQ_SHOT : REQ_SCREEN);
                return;
            }
            if ("camera".equals(mode)) {
                File out = new File(OutboxProvider.dir(this),
                        "camera-" + System.currentTimeMillis() + ".jpg");
                pendingFilePath = out.getAbsolutePath();
                Uri uri = OutboxProvider.uriFor(this, out);
                Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
                i.setClipData(ClipData.newRawUri("picture", uri));
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(i, REQ_CAMERA);
                return;
            }
            if ("video".equals(mode)) {
                File out = new File(OutboxProvider.dir(this),
                        "video-" + System.currentTimeMillis() + ".mp4");
                pendingFilePath = out.getAbsolutePath();
                Uri uri = OutboxProvider.uriFor(this, out);
                Intent i = new Intent(MediaStore.ACTION_VIDEO_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
                i.putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 0);
                i.putExtra("android.intent.extra.durationLimit", MAX_VIDEO_SECONDS);
                i.setClipData(ClipData.newRawUri("video", uri));
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(i, REQ_VIDEO);
                return;
            }
            // "pick" and "drive" both open the system file picker. On the phone the picker
            // lists Drive as a source, so no Google sign-in setup is needed inside the app.
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, "No app is available for this action.", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SHOT) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenShareService.class)
                        .setAction(ScreenShareService.ACTION_SHOT)
                        .putExtra(ScreenShareService.EXTRA_RESULT_CODE, resultCode)
                        .putExtra(ScreenShareService.EXTRA_RESULT_DATA, data);
                try {
                    startForegroundService(svc);
                } catch (Exception e) {
                    startService(svc);
                }
            } else {
                // The bubble is hidden during this flow. Tell the service to bring it back.
                Intent back = new Intent(this, BubbleService.class)
                        .setAction(BubbleService.ACTION_SHOT_CANCEL);
                try {
                    startService(back);
                } catch (Exception ignored) {
                }
            }
            finish();
            return;
        }
        if (requestCode == REQ_SCREEN) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenShareService.class)
                        .setAction(ScreenShareService.ACTION_START)
                        .putExtra(ScreenShareService.EXTRA_RESULT_CODE, resultCode)
                        .putExtra(ScreenShareService.EXTRA_RESULT_DATA, data);
                try {
                    startForegroundService(svc);
                } catch (Exception e) {
                    startService(svc);
                }
            } else {
                Toast.makeText(this, "Screen share cancelled. Buffy is not watching.",
                        Toast.LENGTH_SHORT).show();
            }
            finish();
            return;
        }
        if (resultCode != RESULT_OK) {
            if (pendingFilePath != null) new File(pendingFilePath).delete();
            Toast.makeText(this, "Cancelled.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        try {
            if (requestCode == REQ_CAMERA && pendingFilePath != null) {
                File f = new File(pendingFilePath);
                if (f.exists() && f.length() > 0) {
                    deliver(f, f.getName(), "image/jpeg", "picture");
                } else {
                    Toast.makeText(this, "No picture was taken.", Toast.LENGTH_SHORT).show();
                    finish();
                }
                return;
            }
            if (requestCode == REQ_VIDEO && pendingFilePath != null) {
                File f = new File(pendingFilePath);
                if (f.exists() && f.length() > 0) {
                    if (f.length() > ChatStore.MAX_FILE_BYTES) {
                        f.delete();
                        Toast.makeText(this, "Video is too big. Limit is 50 MB per file.",
                                Toast.LENGTH_LONG).show();
                        finish();
                    } else {
                        deliver(f, f.getName(), "video/mp4", "video");
                    }
                } else {
                    Toast.makeText(this, "No video was recorded.", Toast.LENGTH_SHORT).show();
                    finish();
                }
                return;
            }
            if (requestCode == REQ_PICK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                String name = "file";
                String mime = getContentResolver().getType(uri);
                long size = -1L;
                try (Cursor c = getContentResolver().query(uri,
                        new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                        null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        int si = c.getColumnIndex(OpenableColumns.SIZE);
                        if (ni >= 0) name = c.getString(ni);
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                    }
                }
                if (mime == null || mime.isEmpty()) mime = ChatEngine.guessMime(name);
                if (size > ChatStore.MAX_FILE_BYTES) {
                    Toast.makeText(this, "File is too big. Limit is 50 MB per file.",
                            Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                File out = copyToOutbox(uri, name);
                if (out == null) {
                    Toast.makeText(this, "Could not read the file.", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                String kind = "file";
                if (mime.startsWith("image/")) kind = "picture";
                else if (mime.startsWith("video/")) kind = "video";
                deliver(out, name, mime, kind);
            } else {
                finish();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Could not read the file.", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private File copyToOutbox(Uri uri, String name) throws IOException {
        String ext = ChatEngine.extensionOf(name);
        File out = new File(OutboxProvider.dir(this),
                "picked-" + System.currentTimeMillis() + (ext.isEmpty() ? "" : "." + ext));
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) return null;
        long total = 0L;
        try (InputStream stream = in; OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = stream.read(buf)) != -1) {
                total += n;
                if (total > ChatStore.MAX_FILE_BYTES) {
                    os.close();
                    out.delete();
                    Toast.makeText(this, "File is too big. Limit is 50 MB per file.",
                            Toast.LENGTH_LONG).show();
                    return null;
                }
                os.write(buf, 0, n);
            }
        } catch (IOException e) {
            out.delete();
            throw e;
        }
        if (out.length() <= 0) {
            out.delete();
            return null;
        }
        return out;
    }

    private void deliver(File file, String displayName, String mime, String kind) {
        Intent svc = new Intent(this, BubbleService.class)
                .setAction(BubbleService.ACTION_SEND_ATTACHMENT)
                .putExtra(BubbleService.EXTRA_PATH, file.getAbsolutePath())
                .putExtra(BubbleService.EXTRA_NAME, displayName)
                .putExtra(BubbleService.EXTRA_MIME, mime)
                .putExtra(BubbleService.EXTRA_KIND, kind)
                .putExtra(BubbleService.EXTRA_CAPTION, caption);
        try {
            startService(svc);
        } catch (Exception e) {
            startForegroundService(svc);
        }
        finish();
    }
}
