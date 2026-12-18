package com.buffy.bubble;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.TileService;

/** Quick Settings tile: opens the chat panel, or the setup screen if the permission is off. */
public class BubbleTileService extends TileService {
    @Override
    public void onClick() {
        super.onClick();

        if (!Settings.canDrawOverlays(this)) {
            openSetup();
            return;
        }

        Intent i = new Intent(this, BubbleService.class)
                .setAction(BubbleService.ACTION_OPEN_PANEL);
        try {
            if (BubbleService.isRunning()) {
                startService(i);
            } else {
                startForegroundService(i);
            }
        } catch (Exception e) {
            // Some Android versions block a background foreground-service start. Open the app instead.
            openSetup();
        }
    }

    private void openSetup() {
        Intent setup = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(this, 1, setup,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(setup);
        }
    }
}
