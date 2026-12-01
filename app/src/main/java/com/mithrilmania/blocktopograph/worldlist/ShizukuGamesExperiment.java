package com.mithrilmania.blocktopograph.worldlist;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.text.method.ScrollingMovementMethod;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.mithrilmania.blocktopograph.BuildConfig;
import com.mithrilmania.blocktopograph.Log;
import com.mithrilmania.blocktopograph.R;
import com.mithrilmania.blocktopograph.shizuku.IShizukuWorldService;
import com.mithrilmania.blocktopograph.shizuku.ShizukuWorldService;

import rikka.shizuku.Shizuku;

/**
 * Runs the experimental "make the Minecraft games folder writable" operation
 * through the Shizuku service: the service renames the games folder aside,
 * recreates it shell-owned and copies everything back, so the Shizuku
 * write-back can work. The original folder stays as games_bt_backup and the
 * restore operation puts it back.
 */
public final class ShizukuGamesExperiment {

    public static final int MODE_PREPARE = 0;
    public static final int MODE_RESTORE = 1;
    public static final int MODE_FIX_PERMS = 2;

    private final Activity activity;
    private final int mode;
    private final Shizuku.UserServiceArgs args;
    private IShizukuWorldService service;
    private ProgressDialog progress;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IShizukuWorldService.Stub.asInterface(binder);
            runOperation();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private ShizukuGamesExperiment(@NonNull Activity activity, int mode) {
        this.activity = activity;
        this.mode = mode;
        this.args = new Shizuku.UserServiceArgs(
                new ComponentName(activity.getPackageName(), ShizukuWorldService.class.getName()))
                .daemon(false)
                .processNameSuffix("shizuku")
                .debuggable(BuildConfig.DEBUG)
                .version(8);
    }

    /** Shows the warning dialog first; call inside runWithShizuku. */
    public static void confirmAndRun(@NonNull Activity activity, int mode) {
        int title = mode == MODE_PREPARE ? R.string.exp_prepare_title
                : mode == MODE_RESTORE ? R.string.exp_restore_title : R.string.exp_fix_title;
        int msg = mode == MODE_PREPARE ? R.string.exp_prepare_msg
                : mode == MODE_RESTORE ? R.string.exp_restore_msg : R.string.exp_fix_msg;
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton(R.string.exp_run, (dialog, which) ->
                        new ShizukuGamesExperiment(activity, mode).bind())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void bind() {
        progress = new ProgressDialog(activity);
        progress.setMessage(activity.getString(R.string.exp_working));
        progress.setCancelable(false);
        progress.show();
        try {
            Shizuku.bindUserService(args, connection);
        } catch (Exception e) {
            Log.d(this, e);
            showReport(activity.getString(R.string.shizuku_not_running));
        }
    }

    private void runOperation() {
        new Thread(() -> {
            String report;
            try {
                report = mode == MODE_PREPARE ? service.prepareWritableGames()
                        : mode == MODE_RESTORE ? service.restoreGamesBackup()
                        : service.fixGroupWrite();
                if (report == null) report = activity.getString(R.string.shizuku_error);
            } catch (Exception e) {
                Log.d(this, e);
                report = activity.getString(R.string.shizuku_error) + "\n" + e;
            }
            String result = report;
            activity.runOnUiThread(() -> showReport(result));
        }).start();
    }

    private void showReport(@NonNull String report) {
        if (progress != null) {
            progress.dismiss();
            progress = null;
        }
        try {
            Shizuku.unbindUserService(args, connection, true);
        } catch (Exception ignored) {
        }
        TextView text = new TextView(activity);
        text.setText(report);
        text.setTextIsSelectable(true);
        text.setMovementMethod(new ScrollingMovementMethod());
        int pad = (int) (16 * activity.getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad / 2, pad, pad / 2);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        text.setTextSize(12);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.exp_report_title)
                .setView(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
