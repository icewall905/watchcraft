package org.watchcraft.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/**
 * Reports the outcome of a self-update session started at launch or from the app's own menu.
 *
 * The three strings below are the contract with `app/Updater.kt`, which builds the {@code PendingIntent} and
 * reads the declined version back: they are public so the Kotlin side can name them instead of repeating the
 * literals (widening only — nothing about the receiver changed).
 */
public final class InstallResultReceiver extends BroadcastReceiver {
    /** The action this receiver is addressed with; also the manifest's receiver entry. */
    public static final String ACTION = "org.watchcraft.android.INSTALL_RESULT";
    /** The version an install attempt was for, so a failed or declined one can be remembered. */
    public static final String EXTRA_VERSION = "version";
    /** The `connection` preference holding the version the viewer declined. */
    public static final String SKIPPED = "updateSkipped";

    @Override public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // The system wants one confirmation from the remote before it replaces the app.
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirm);
            }
            return;
        }
        boolean installed = status == PackageInstaller.STATUS_SUCCESS;
        String version = intent.getStringExtra(EXTRA_VERSION);
        if (!installed && version != null) {
            // Declined or failed: the next launch stays quiet about this version, and the menu can still ask.
            context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                    .edit().putString(SKIPPED, version).apply();
        }
        String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Toast.makeText(context,
                installed ? "The Hub is updated." : "Update failed: " + detail,
                Toast.LENGTH_LONG).show();
    }
}
