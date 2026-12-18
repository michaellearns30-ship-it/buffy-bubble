package com.buffy.bubble;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

/** Setup screen: explains the overlay permission and turns the bubble on or off. */
public class MainActivity extends Activity {
    private TextView status;
    private Button btnPermission;
    private Button btnStart;
    private Button btnOpen;
    private Button btnStop;
    private TextView storageInfo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // App start: delete files older than 30 days from the Buffy folder, oldest first.
        new Thread(() -> BuffyStore.cleanup(getApplicationContext())).start();

        storageInfo = findViewById(R.id.storage_info);
        storageInfo.setText("Buffy folder: " + BuffyStore.path(this)
                + "\nPictures and small videos from you and Buffy are saved there."
                + " Files older than 30 days are deleted automatically, oldest first."
                + " The app cache keeps a copy only for upload and retry.");

        status = findViewById(R.id.status);
        btnPermission = findViewById(R.id.btn_permission);
        btnStart = findViewById(R.id.btn_start);
        btnOpen = findViewById(R.id.btn_open);
        btnStop = findViewById(R.id.btn_stop);

        btnPermission.setOnClickListener(v -> openOverlaySettings());

        btnStart.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "First allow display over other apps.", Toast.LENGTH_SHORT).show();
                openOverlaySettings();
                return;
            }
            askNotificationPermission();
            startBubble(BubbleService.ACTION_START);
        });

        btnOpen.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "First allow display over other apps.", Toast.LENGTH_SHORT).show();
                openOverlaySettings();
                return;
            }
            startBubble(BubbleService.ACTION_OPEN_PANEL);
        });

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, BubbleService.class));
            status.postDelayed(this::refresh, 250);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean overlay = Settings.canDrawOverlays(this);
        boolean on = BubbleService.isRunning();

        btnPermission.setText(overlay ? R.string.permission_on : R.string.allow_permission);
        btnStart.setText(on ? R.string.bubble_on : R.string.turn_on);

        btnStart.setEnabled(overlay && !on);
        btnStart.setAlpha(!overlay ? 0.45f : (on ? 0.6f : 1f));

        btnOpen.setEnabled(on);
        btnOpen.setAlpha(on ? 1f : 0.45f);

        btnStop.setEnabled(on);
        btnStop.setAlpha(on ? 1f : 0.45f);

        status.setText(!overlay ? R.string.status_need_permission
                : (!on ? R.string.status_need_bubble : R.string.status_ready));
    }

    private void openOverlaySettings() {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception ignored) {
                Toast.makeText(this, "Open Settings > Apps > Special app access > Display over other apps.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 10);
        }
    }

    private void startBubble(String action) {
        Intent i = new Intent(this, BubbleService.class).setAction(action);
        startForegroundService(i);
        status.postDelayed(this::refresh, 350);
    }
}
