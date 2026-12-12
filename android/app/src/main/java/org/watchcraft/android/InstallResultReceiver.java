package org.watchcraft.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Reports the outcome of a self-update session started at launch or from the app's own menu. */
public final class InstallResultReceiver extends BroadcastReceiver {
    static final String ACTION = "org.watchcraft.android.INSTALL_RESULT";
    static final String EXTRA_VERSION = "version";
    static final String SKIPPED = "updateSkipped";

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
