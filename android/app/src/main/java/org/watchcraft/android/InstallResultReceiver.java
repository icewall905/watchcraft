package org.watchcraft.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/**
 * Reports the outcome of a self-update session started at launch or from the app's own menu.
 *
 * The four strings below are the contract with `app/Updater.kt`, which builds the {@code PendingIntent} and
 * reads the declined version back: they are public so the Kotlin side can name them instead of repeating the
 * literals. {@link #PREFS} moved here from the deleted WebView activity, which was the only thing that named
 * the file before — this receiver is one of the two writers left, so it is where the name belongs now.
 */
public final class InstallResultReceiver extends BroadcastReceiver {
    /** The action this receiver is addressed with; also the manifest's receiver entry. */
    public static final String ACTION = "org.watchcraft.android.INSTALL_RESULT";
    /** The version an install attempt was for, so a failed or declined one can be remembered. */
    public static final String EXTRA_VERSION = "version";
    /** The `connection` preferences file this receiver writes {@link #SKIPPED} into. The name is load-bearing:
     *  the import from v0.1.29 and the write-back both read it, and `app/Legacy.FILE` is this same file. */
    public static final String PREFS = "connection";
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
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(SKIPPED, version).apply();
        }
        String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Toast.makeText(context,
                installed ? "The Hub is updated." : "Update failed: " + detail,
                Toast.LENGTH_LONG).show();
    }
}
