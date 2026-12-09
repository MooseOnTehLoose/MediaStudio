package io.github.mooseontehloose.mediastudio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

/**
 * Checks for updates for an activity: {@link #checkIfDue} at most once a day (if turned on), or {@link #checkNow}
 * from the menu. A newer release is offered in a dialog: download it, not now, or skip that version.
 */
public final class UpdateCheck {
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private final Activity activity;
    private final SharedPreferences prefs;
    public final String currentVersion;

    public UpdateCheck(Activity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE);
        String v;
        try {
            v = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            v = null;
        }
        currentVersion = v == null ? "0" : v;
    }

    public boolean automatic() {
        return prefs.getBoolean("automatic", true);
    }

    public void setAutomatic(boolean on) {
        prefs.edit().putBoolean("automatic", on).apply();
    }

    public void checkIfDue() {
        if (!automatic() || System.currentTimeMillis() - prefs.getLong("lastCheck", 0) < DAY_MS) return;
        check(false);
    }

    public void checkNow() {
        Toast.makeText(activity, "Checking for updates…", Toast.LENGTH_SHORT).show();
        check(true);
    }

    private void check(boolean manual) {
        Bg.run(activity, () -> Updates.newest(Updates.fetch("MediaStudio/" + currentVersion), currentVersion, true), release -> {
            prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
            if (release == null) {
                if (manual) Toast.makeText(activity, "Media Studio " + currentVersion + " is the newest version.", Toast.LENGTH_LONG).show();
            } else if (manual || !release.version.equals(prefs.getString("skip", null))) {
                offer(release);
            }
        }, e -> {
            if (manual) Toast.makeText(activity, "Could not check for updates: " + e.getMessage(), Toast.LENGTH_LONG).show();
        });
    }

    private void offer(Updates.Release release) {
        String notes = Updates.summary(release.notes, 900);
        new AlertDialog.Builder(activity)
                .setTitle("Media Studio " + release.version + " is available")
                .setMessage("You have " + currentVersion + "." + (notes.isEmpty() ? "" : "\n\n" + notes))
                .setPositiveButton("Download", (d, w) -> activity.startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(release.apkUrl != null ? release.apkUrl : release.pageUrl))))
                .setNeutralButton("Skip this version", (d, w) -> prefs.edit().putString("skip", release.version).apply())
                .setNegativeButton("Not now", null)
                .show();
    }
}
