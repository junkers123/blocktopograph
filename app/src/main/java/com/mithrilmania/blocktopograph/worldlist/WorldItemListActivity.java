package com.mithrilmania.blocktopograph.worldlist;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.ActivityCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import com.mithrilmania.blocktopograph.CreateWorldActivity;
import com.mithrilmania.blocktopograph.Log;
import com.mithrilmania.blocktopograph.R;
import com.mithrilmania.blocktopograph.World;
import com.mithrilmania.blocktopograph.backup.WorldBackups;
import com.mithrilmania.blocktopograph.util.IoUtil;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import rikka.shizuku.Shizuku;

public class WorldItemListActivity extends AppCompatActivity {

    // Storage Permissions
    private static final int REQUEST_EXTERNAL_STORAGE = 4242;
    private static final String[] PERMISSIONS_STORAGE = {
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
    };
    public static final int REQUEST_CODE_CREATE_WORLD = 2012;
    public static final String PREF_KEY_ACCEPT_DATA_USAGE = "accept_data_usage";
    /**
     * Whether or not the activity is in two-pane mode, d.e. running on a tablet.
     */
    private boolean mTwoPane;
    private WorldItemRecyclerViewAdapter worldItemAdapter;

    private final ActivityResultLauncher<Uri> importFolderLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(), this::onImportFolderPicked);

    private static final int SHIZUKU_REQUEST_CODE = 20261;
    private static final int REQUEST_CODE_EXPORT_TREE = 20263;
    private static final int REQUEST_CODE_MCWORLD = 20264;

    private World pendingExportWorld;
    private World pendingMcworldWorld;

    private Runnable pendingShizukuAction;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            new Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    Shizuku.removeRequestPermissionResultListener(this);
                    if (requestCode != SHIZUKU_REQUEST_CODE) return;
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        Runnable action = pendingShizukuAction;
                        pendingShizukuAction = null;
                        if (action != null) action.run();
                        else startShizukuImport();
                    } else {
                        pendingShizukuAction = null;
                        Snackbar.make(getWindow().getDecorView(),
                                R.string.shizuku_permission_denied, Snackbar.LENGTH_LONG).show();
                    }
                }
            };

    /** Runs the action once Shizuku is up and permission is granted. */
    private void runWithShizuku(Runnable action) {
        boolean binderAlive;
        try {
            binderAlive = Shizuku.pingBinder();
        } catch (Exception e) {
            binderAlive = false;
        }
        if (!binderAlive) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.shizuku_not_running)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    Snackbar.make(getWindow().getDecorView(),
                            R.string.shizuku_permission_denied, Snackbar.LENGTH_LONG).show();
                    return;
                }
                pendingShizukuAction = action;
                Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE);
                return;
            }
        } catch (Exception e) {
            Log.d(this, e);
            Snackbar.make(getWindow().getDecorView(),
                    R.string.shizuku_not_running, Snackbar.LENGTH_LONG).show();
            return;
        }
        action.run();
    }

    private void startShizukuImport() {
        runWithShizuku(() -> {
            Snackbar.make(getWindow().getDecorView(), R.string.import_started, Snackbar.LENGTH_SHORT).show();
            ShizukuWorldImporter.start(this, new ShizukuWorldImporter.Callback() {
                @Override
                public void onImported(int count) {
                    worldItemAdapter.enable();
                    worldItemAdapter.loadWorldList();
                    Snackbar.make(getWindow().getDecorView(),
                            count > 0 ? getString(R.string.import_done, count)
                                    : getString(R.string.import_none),
                            Snackbar.LENGTH_LONG).show();
                }

                @Override
                public void onError(String message) {
                    Snackbar.make(getWindow().getDecorView(), message, Snackbar.LENGTH_LONG).show();
                }
            });
        });
    }

    private void onImportFolderPicked(@Nullable Uri treeUri) {
        if (treeUri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception e) {
            Log.d(this, e);
        }
        DocumentFile root = DocumentFile.fromTreeUri(this, treeUri);
        if (root == null) return;
        Snackbar.make(getWindow().getDecorView(), R.string.import_started, Snackbar.LENGTH_SHORT).show();
        new Thread(() -> {
            int count = WorldImporter.importWorlds(this, root,
                    WorldImporter.getImportedWorldsDir(this));
            runOnUiThread(() -> {
                worldItemAdapter.enable();
                worldItemAdapter.loadWorldList();
                Snackbar.make(getWindow().getDecorView(),
                        count > 0 ? getString(R.string.import_done, count)
                                : getString(R.string.import_none),
                        Snackbar.LENGTH_LONG).show();
            });
        }).start();
    }

    /**
     * Checks if the app has permission to write to device storage
     * <p>
     * If the app does not has permission then the user will be prompted to grant permissions
     * </p>
     */
    public static boolean verifyStoragePermissions(Activity activity) {
        // Check if we have write permission
        boolean hasPermission = true;
        for (String permission : PERMISSIONS_STORAGE) {
            int state = ActivityCompat.checkSelfPermission(activity, permission);
            if (state != PackageManager.PERMISSION_GRANTED) {
                hasPermission = false;
                break;
            }
        }

        if (!hasPermission) {
            // We don't have permission so prompt the user
            ActivityCompat.requestPermissions(
                    activity,
                    PERMISSIONS_STORAGE,
                    REQUEST_EXTERNAL_STORAGE
            );
            return false;
        } else return true;
    }

    private void showFeedbackRequestDialogIfNeeded() {
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        if (prefs.getInt(PREF_KEY_ACCEPT_DATA_USAGE, 0) == 1) {
            Log.enableCrashlytics();
            Log.enableFirebaseAnalytics(this);
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.privacy_promo_title)
                .setMessage(R.string.privacy_promo_text)
                .setPositiveButton(R.string.privacy_promo_accept_btn, this::onAcceptedRequestDialog)
                .setNegativeButton(R.string.privacy_promo_reject_btn, this::onRejectedRequestDialog)
                .setCancelable(false)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        View view = dialog.findViewById(android.R.id.message);
        if (view instanceof TextView)
            ((TextView) view).setMovementMethod(LinkMovementMethod.getInstance());
        else Log.d(this, "cannot find android.R.id.message for privacy request dialog.");
    }

    private void onAcceptedRequestDialog(DialogInterface dialogInterface, int i) {
        Log.enableFirebaseAnalytics(this);
        Log.enableCrashlytics();
        getPreferences(MODE_PRIVATE).edit().putInt(PREF_KEY_ACCEPT_DATA_USAGE, 1).apply();
    }

    private void onRejectedRequestDialog(DialogInterface dialogInterface, int i) {
        finishAffinity();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_worldlist);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setTitle(getTitle());
        setSupportActionBar(toolbar);
        showFeedbackRequestDialogIfNeeded();

        if (findViewById(R.id.worlditem_detail_container) != null) {
            // The detail container view will be present only in the
            // large-screen layouts (res/values-w900dp).
            // If this view is present, then the
            // activity should be in two-pane mode.
            mTwoPane = true;
        }

        FloatingActionButton fabChooseWorldFile = findViewById(R.id.fab_create);
        fabChooseWorldFile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                onClickCreateWorld();
            }
        });

        RecyclerView recyclerView = findViewById(R.id.worlditem_list);
        worldItemAdapter = new WorldItemRecyclerViewAdapter();
        recyclerView.setAdapter(this.worldItemAdapter);

        // Since Android 11 the legacy storage permissions no longer grant
        // access to other apps' world folders; worlds picked through the
        // system folder picker are copied into internal storage instead, so
        // the list must work without those permissions.
        // (Do not request READ/WRITE_EXTERNAL_STORAGE here: on current
        // Android the write permission can never be granted, and the
        // denial used to pop up a bogus "no storage access" help dialog
        // on every launch. Nothing in the app needs it anymore: imported
        // worlds live in app-private storage, game worlds come via
        // Shizuku or the system folder picker.)
        worldItemAdapter.enable();


    }

    private void onClickCreateWorld() {
        if (worldItemAdapter.isDisabled()) {
            Snackbar.make(getWindow().getDecorView(), R.string.no_read_write_access, Snackbar.LENGTH_SHORT).show();
            return;
        }
        startActivityForResult(new Intent(this, CreateWorldActivity.class), REQUEST_CODE_CREATE_WORLD);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        if (resultCode == RESULT_OK) {
            switch (requestCode) {
                case REQUEST_CODE_CREATE_WORLD:
                    worldItemAdapter.loadWorldList();
                    return;
                case REQUEST_CODE_EXPORT_TREE:
                    if (data != null && data.getData() != null && pendingExportWorld != null) {
                        Uri treeUri = data.getData();
                        try {
                            getContentResolver().takePersistableUriPermission(treeUri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        } catch (Exception ignored) {
                        }
                        World world = pendingExportWorld;
                        pendingExportWorld = null;
                        exportWorldTo(world, treeUri);
                    }
                    return;
                case REQUEST_CODE_MCWORLD:
                    if (data != null && data.getData() != null && pendingMcworldWorld != null) {
                        World world = pendingMcworldWorld;
                        pendingMcworldWorld = null;
                        exportMcworldTo(world, data.getData());
                    }
                    return;
            }
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void startExportFolderPicker(@NonNull World world) {
        pendingExportWorld = world;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_CODE_EXPORT_TREE);
    }

    /** Zips the world as a .mcworld in the cache dir and offers it to
     *  Minecraft (or any handler) via ACTION_VIEW. Minecraft imports it
     *  as a new world with its own permissions, which sidesteps the
     *  Android/data write restrictions entirely. */
    private void openInMinecraft(@NonNull World world) {
        android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
        progress.setMessage(getString(R.string.export_running));
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            java.io.File outFile = null;
            try {
                java.io.File dir = new java.io.File(getCacheDir(), "mcworld");
                if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException("mkdir failed");
                String name = world.getWorldDisplayName()
                        .replaceAll("[\\\\/:*?\"<>|]", "_").trim();
                if (name.isEmpty()) name = "world";
                outFile = new java.io.File(dir, name + ".mcworld");
                try (java.io.OutputStream os = new java.io.FileOutputStream(outFile)) {
                    WorldExporter.zipFolderTo(world.worldFolder, os);
                }
            } catch (Exception e) {
                Log.d(this, e);
                outFile = null;
            }
            java.io.File result = outFile;
            runOnUiThread(() -> {
                progress.dismiss();
                if (result == null) {
                    Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                try {
                    Uri uri = androidx.core.content.FileProvider.getUriForFile(
                            this, getPackageName() + ".fileprovider", result);
                    Intent view = new Intent(Intent.ACTION_VIEW);
                    view.setDataAndType(uri, "application/octet-stream");
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(view,
                            getString(R.string.mcworld_open)));
                } catch (Exception e) {
                    Log.d(this, e);
                    Toast.makeText(this, R.string.mcworld_open_failed,
                            Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void startMcworldPicker(@NonNull World world) {
        pendingMcworldWorld = world;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Not application/zip: DocumentsUI would append ".zip" to the file
        // name (making "name.mcworld.zip"). octet-stream keeps the title.
        intent.setType("application/octet-stream");
        String name = world.getWorldDisplayName()
                .replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (name.isEmpty()) name = "world";
        intent.putExtra(Intent.EXTRA_TITLE, name + ".mcworld");
        startActivityForResult(intent, REQUEST_CODE_MCWORLD);
    }

    private void exportMcworldTo(@NonNull World world, @NonNull Uri destUri) {
        android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
        progress.setMessage(getString(R.string.export_running));
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            boolean ok;
            try (java.io.OutputStream os = getContentResolver().openOutputStream(destUri, "w")) {
                if (os == null) throw new java.io.IOException("no output stream");
                WorldExporter.zipFolderTo(world.worldFolder, os);
                ok = true;
            } catch (Exception e) {
                Log.d(this, e);
                ok = false;
            }
            boolean success = ok;
            runOnUiThread(() -> {
                progress.dismiss();
                Toast.makeText(this,
                        success ? R.string.mcworld_done : R.string.export_failed,
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private void exportWorldTo(@NonNull World world, @NonNull Uri treeUri) {
        android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
        progress.setMessage(getString(R.string.export_running));
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            boolean ok;
            try {
                DocumentFile root = DocumentFile.fromTreeUri(this, treeUri);
                ok = root != null && WorldExporter.exportWorld(this, world.worldFolder, root);
            } catch (Exception e) {
                Log.d(this, e);
                ok = false;
            }
            boolean success = ok;
            runOnUiThread(() -> {
                progress.dismiss();
                Toast.makeText(this,
                        success ? R.string.export_done : R.string.export_failed,
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private boolean checkPermissions(@NonNull int[] grantResults) {
        for (int result : grantResults)
            if (result != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @NonNull String[] permissions, @NonNull int[] grantResults) {
        switch (requestCode) {
            case REQUEST_EXTERNAL_STORAGE: {
                // If request is cancelled, the result arrays are empty.
                if (grantResults.length == PERMISSIONS_STORAGE.length && checkPermissions(grantResults)) {

                    // permission was granted, yay!
                    this.worldItemAdapter.enable();

                } else {

                    // permission denied, boo! Disable the
                    AlertDialog.Builder builder = new AlertDialog.Builder(this);
                    TextView msg = new TextView(this);
                    float dpi = this.getResources().getDisplayMetrics().density;
                    msg.setPadding((int) (19 * dpi), (int) (5 * dpi), (int) (14 * dpi), (int) (5 * dpi));
                    msg.setMaxLines(20);
                    msg.setMovementMethod(LinkMovementMethod.getInstance());
                    msg.setText(R.string.no_sdcard_access);
                    builder.setView(msg)
                            .setTitle(R.string.action_help)
                            .setCancelable(true)
                            .setNeutralButton(android.R.string.ok, null)
                            .show();
                }
            }
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate the menu; this adds items to the action bar if it is present.
        getMenuInflater().inflate(R.menu.world, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {

        Bundle params = new Bundle();
        int type;
        switch (item.getItemId()) {
            case R.id.action_open:
                type = Log.ANA_PARAM_MAINACT_MENU_TYPE_OPEN;
                break;
            case R.id.action_help:
                type = Log.ANA_PARAM_MAINACT_MENU_TYPE_HELP;
                break;
            case R.id.action_about:
                type = Log.ANA_PARAM_MAINACT_MENU_TYPE_ABOUT;
                break;
            default:
                type = 0;
        }
        params.putInt(Log.ANA_PARAM_MAINACT_MENU_TYPE, type);
        Log.logFirebaseEvent(this, Log.CustomFirebaseEvent.MAINACT_MENU_OPEN, params);

        //some text pop-up dialogs, some with simple HTML tags.
        switch (item.getItemId()) {
            case R.id.action_import_folder: {
                importFolderLauncher.launch(null);
                return true;
            }
            case R.id.action_import_shizuku: {
                startShizukuImport();
                return true;
            }
            case R.id.action_exp_prepare: {
                runWithShizuku(() -> ShizukuGamesExperiment.confirmAndRun(
                        this, ShizukuGamesExperiment.MODE_PREPARE));
                return true;
            }
            case R.id.action_exp_fixperms: {
                runWithShizuku(() -> ShizukuGamesExperiment.confirmAndRun(
                        this, ShizukuGamesExperiment.MODE_FIX_PERMS));
                return true;
            }
            case R.id.action_exp_restore: {
                runWithShizuku(() -> ShizukuGamesExperiment.confirmAndRun(
                        this, ShizukuGamesExperiment.MODE_RESTORE));
                return true;
            }
            case R.id.action_open: {
                if (worldItemAdapter.isDisabled()) {
                    Snackbar.make(getWindow().getDecorView(), R.string.no_read_write_access, Snackbar.LENGTH_SHORT).show();
                    return true;
                }
                final EditText pathText = new EditText(WorldItemListActivity.this);
                pathText.setHint(R.string.storage_path_here);

                AlertDialog.Builder alert = new AlertDialog.Builder(WorldItemListActivity.this);
                alert.setTitle(R.string.open_world_custom_path);
                alert.setView(pathText);

                alert.setPositiveButton(R.string.open, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int whichButton) {

                        //new tag name
                        Editable pathEditable = pathText.getText();
                        String path = (pathEditable == null || pathEditable.toString().equals("")) ? null : pathEditable.toString();
                        if (path == null) {
                            return;//no path, no world
                        }

                        String levelDat = "/level.dat";
                        int levelIndex = path.lastIndexOf(levelDat);
                        //if the path ends with /level.dat, remove it!
                        if (levelIndex >= 0 && path.endsWith(levelDat))
                            path = path.substring(0, levelIndex);

                        String defaultPath = Environment.getExternalStorageDirectory().toString() + "/games/com.mojang/minecraftWorlds/";
                        File worldFolder = new File(path);
                        String errTitle = null, errMsg = String.format(getString(R.string.report_path_and_previous_search), path, defaultPath);
                        if (!worldFolder.exists()) {
                            errTitle = getString(R.string.no_file_folder_found_at_path);
                        }
                        if (!worldFolder.isDirectory()) {
                            errTitle = getString(R.string.worldpath_is_not_directory);
                        }
                        if (!(new File(worldFolder, "level.dat").exists())) {
                            errTitle = getString(R.string.no_level_dat_found);
                        }
                        if (errTitle != null) {
                            new AlertDialog.Builder(WorldItemListActivity.this)
                                    .setTitle(errTitle)
                                    .setMessage(errMsg)
                                    .setCancelable(true)
                                    .setPositiveButton(android.R.string.ok, null)
                                    .show();
                        } else {

                            try {
                                World world = new World(worldFolder, null, WorldItemListActivity.this);

                                if (mTwoPane) {
                                    Bundle arguments = new Bundle();
                                    arguments.putSerializable(World.ARG_WORLD_SERIALIZED, world);
                                    WorldItemDetailFragment fragment = new WorldItemDetailFragment();
                                    fragment.setArguments(arguments);
                                    WorldItemListActivity.this.getSupportFragmentManager().beginTransaction()
                                            .replace(R.id.worlditem_detail_container, fragment)
                                            .commit();
                                } else {
                                    Intent intent = new Intent(WorldItemListActivity.this, WorldItemDetailActivity.class);
                                    intent.putExtra(World.ARG_WORLD_SERIALIZED, world);

                                    WorldItemListActivity.this.startActivity(intent);
                                }

                            } catch (Exception e) {
                                Snackbar.make(getWindow().getDecorView(), R.string.error_opening_world, Snackbar.LENGTH_SHORT)
                                        .setAction(android.R.string.ok, null).show();
                            }
                        }

                    }
                });

                alert.setCancelable(true);

                //or alert is cancelled
                alert.setNegativeButton(android.R.string.cancel, null);

                alert.show();

                //TODO: browse for custom located world file, not everybody understands filesystem paths
                //Then it also cannot find a world. --rbq2012.
                return true;
            }
            case R.id.action_about: {

                android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this);
                TextView msg = new TextView(this);
                msg.setEllipsize(TextUtils.TruncateAt.MARQUEE);
                float dpi = getResources().getDisplayMetrics().density;
                msg.setPadding((int) (19 * dpi), (int) (5 * dpi), (int) (14 * dpi), (int) (5 * dpi));
                msg.setMaxLines(20);
                msg.setMovementMethod(LinkMovementMethod.getInstance());
                msg.setText(R.string.app_about);
                builder.setView(msg)
                        .setTitle(R.string.action_about)
                        .setCancelable(true)
                        .setNeutralButton(android.R.string.ok, null)
                        .show();

                return true;
            }
            case R.id.action_help: {
                android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this);
                TextView msg = new TextView(this);
                float dpi = getResources().getDisplayMetrics().density;
                msg.setPadding((int) (19 * dpi), (int) (5 * dpi), (int) (14 * dpi), (int) (5 * dpi));
                msg.setMaxLines(20);
                msg.setMovementMethod(LinkMovementMethod.getInstance());
                msg.setText(R.string.app_help);
                builder.setView(msg)
                        .setTitle(R.string.action_help)
                        .setCancelable(true)
                        .setNeutralButton(android.R.string.ok, null)
                        .show();

                return true;
            }
//            case R.id.action_changelog: {
//                AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
//                TextView msg = new TextView(ctx);
//                float dpi = ctx.getResources().getDisplayMetrics().density;
//                msg.setPadding((int) (19 * dpi), (int) (5 * dpi), (int) (14 * dpi), (int) (5 * dpi));
//                msg.setMaxLines(20);
//                msg.setMovementMethod(LinkMovementMethod.getInstance());
//                String content = String.format(ctx.getResources().getString(R.string.app_changelog), BuildConfig.VERSION_NAME);
//                //noinspection deprecation
//                msg.setText(Html.fromHtml(content));
//                builder.setView(msg)
//                        .setTitle(R.string.action_changelog)
//                        .setCancelable(true)
//                        .setNeutralButton(android.R.string.ok, null)
//                        .show();
//
//                return true;
//            }
            default: {
                return false;
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        worldItemAdapter.loadWorldList();
    }

    public class WorldItemRecyclerViewAdapter extends RecyclerView.Adapter<WorldItemRecyclerViewAdapter.ViewHolder> {

        private final List<World> mWorlds;

        private boolean disabled;

        WorldItemRecyclerViewAdapter() {
            mWorlds = new ArrayList<>(16);
            disabled = true;
        }

        void enable() {
            disabled = false;
        }

        public boolean isDisabled() {
            return disabled;
        }

        //returns true if it has loaded a new list of worlds, false otherwise
        void loadWorldList() {
            if (disabled) return;
            mWorlds.clear();
            List<File> saveFolders;
            List<String> marks;
            saveFolders = new ArrayList<>(4);
            marks = new ArrayList<>(4);

            File sd = Environment.getExternalStorageDirectory();

            saveFolders.add(new File(sd, "games/com.mojang/minecraftWorlds"));
            marks.add(null);

            // Worlds imported through the folder picker (internal storage).
            saveFolders.add(WorldImporter.getImportedWorldsDir(WorldItemListActivity.this));
            marks.add(getString(R.string.world_mark_imported));

            //noinspection ResultOfMethodCallIgnored
            new File(sd, "Android/data").listFiles(
                    file -> {
                        if (file.getName().startsWith("com.netease")) {
                            File worldsFolder = new File(file, "files/minecraftWorlds");
                            if (worldsFolder.exists()) {
                                saveFolders.add(worldsFolder);
                                marks.add(getString(R.string.world_mark_neteas));
                            }
                        }
                        return false;
                    }
            );

            for (int i = 0, saveFoldersSize = saveFolders.size(); i < saveFoldersSize; i++) {
                File dir = saveFolders.get(i);
                File[] files = dir.listFiles(file -> {
                    if (!file.isDirectory()) return false;
                    return (new File(file, "level.dat").exists()
                            || new File(file, WorldBackups.BTG_BACKUPS).exists());
                });
                if (files != null) for (File f : files) {
                    try {
                        mWorlds.add(new World(f, marks.get(i), WorldItemListActivity.this));
                    } catch (World.WorldLoadException e) {
                        Log.d(this, e);
                    }
                }
            }

            Collections.sort(mWorlds, new Comparator<World>() {
                @Override
                public int compare(World a, World b) {
                    try {
                        long tA = WorldListUtil.getLastPlayedTimestamp(a);
                        long tB = WorldListUtil.getLastPlayedTimestamp(b);
                        return Long.compare(tB, tA);
                    } catch (Exception e) {
                        Log.d(this, e);
                        return 0;
                    }
                }
            });

            //load data into view
            this.notifyDataSetChanged();

            // No "no worlds found" help dialog here anymore: game worlds
            // are imported via Shizuku or the folder picker, so an empty
            // game-folder scan is normal and the old storage-settings
            // guidance only got in the way.

        }


        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.worlditem_list_content, parent, false);
            return new ViewHolder(view);
        }


        @SuppressLint("SetTextI18n")
        @Override
        public void onBindViewHolder(@NonNull final ViewHolder holder, int position) {
            holder.mWorld = mWorlds.get(position);
            holder.mWorldNameView.setText(holder.mWorld.getWorldDisplayName());
            holder.mWorldSize.setText(IoUtil.getFileSizeInText(FileUtils.sizeOf(holder.mWorld.worldFolder)));
            holder.mWorldGamemode.setText(WorldListUtil.getWorldGamemodeText(WorldItemListActivity.this, holder.mWorld));
            holder.mWorldLastPlayed.setText(WorldListUtil.getLastPlayedText(WorldItemListActivity.this, holder.mWorld));
            holder.mWorldPath.setText(holder.mWorld.worldFolder.getName());
            holder.mWorldMark.setText(holder.mWorld.mark);


            holder.mView.setOnClickListener(v -> {
                if (mTwoPane) {
                    Bundle arguments = new Bundle();
                    arguments.putSerializable(World.ARG_WORLD_SERIALIZED, holder.mWorld);
                    WorldItemDetailFragment fragment = new WorldItemDetailFragment();
                    fragment.setArguments(arguments);
                    getSupportFragmentManager().beginTransaction()
                            .replace(R.id.worlditem_detail_container, fragment)
                            .commit();
                } else {
                    Context context = v.getContext();
                    Intent intent = new Intent(context, WorldItemDetailActivity.class);
                    intent.putExtra(World.ARG_WORLD_SERIALIZED, holder.mWorld);

                    context.startActivity(intent);
                }
            });

            // Long-press an imported world: write it back to Minecraft or
            // delete the imported copy. Worlds outside imported_worlds
            // belong to the game itself and get no long-press action here.
            holder.mView.setOnLongClickListener(v -> {
                File importedDir = WorldImporter.getImportedWorldsDir(WorldItemListActivity.this);
                File folder = holder.mWorld.worldFolder;
                if (folder == null || folder.getParentFile() == null
                        || !folder.getParentFile().equals(importedDir)) return false;
                String[] actions = {
                        getString(R.string.shizuku_writeback),
                        getString(R.string.mcworld_open),
                        getString(R.string.export_world),
                        getString(R.string.mcworld_export),
                        getString(R.string.delete_imported_world)};
                new AlertDialog.Builder(WorldItemListActivity.this)
                        .setTitle(holder.mWorld.getWorldDisplayName())
                        .setItems(actions, (dialog, which) -> {
                            if (which == 0) confirmWriteBack(holder.mWorld);
                            else if (which == 1) openInMinecraft(holder.mWorld);
                            else if (which == 2) startExportFolderPicker(holder.mWorld);
                            else if (which == 3) startMcworldPicker(holder.mWorld);
                            else confirmDeleteImported(holder.mWorld);
                        })
                        .show();
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return mWorlds.size();
        }

        private void confirmDeleteImported(World world) {
            new AlertDialog.Builder(WorldItemListActivity.this)
                    .setTitle(R.string.delete_imported_world)
                    .setMessage(getString(R.string.delete_imported_world_confirm,
                            world.getWorldDisplayName()))
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        try {
                            FileUtils.deleteDirectory(world.worldFolder);
                            loadWorldList();
                        } catch (Exception e) {
                            Log.d(this, e);
                            Toast.makeText(WorldItemListActivity.this,
                                    R.string.delete_imported_world_failed,
                                    Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }

        private void confirmWriteBack(World world) {
            new AlertDialog.Builder(WorldItemListActivity.this)
                    .setTitle(R.string.shizuku_writeback)
                    .setMessage(getString(R.string.shizuku_writeback_confirm,
                            world.getWorldDisplayName()))
                    .setPositiveButton(android.R.string.ok, (dialog, which) ->
                            runWithShizuku(() -> {
                                android.app.ProgressDialog progress =
                                        new android.app.ProgressDialog(WorldItemListActivity.this);
                                progress.setMessage(getString(R.string.shizuku_writeback_running));
                                progress.setCancelable(false);
                                progress.show();
                                ShizukuWorldExporter.start(WorldItemListActivity.this, world.worldFolder,
                                        new ShizukuWorldExporter.Callback() {
                                            @Override
                                            public void onExported() {
                                                progress.dismiss();
                                                Toast.makeText(WorldItemListActivity.this,
                                                        R.string.shizuku_writeback_done,
                                                        Toast.LENGTH_LONG).show();
                                            }

                                            @Override
                                            public void onError(String message) {
                                                progress.dismiss();
                                                // A dialog, not a toast: the message
                                                // names the failing step and stays
                                                // on screen so it can be read or
                                                // screenshotted.
                                                new AlertDialog.Builder(WorldItemListActivity.this)
                                                        .setTitle(R.string.shizuku_writeback_failed)
                                                        .setMessage(message)
                                                        .setPositiveButton(android.R.string.ok, null)
                                                        .show();
                                            }
                                        });
                            }))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final View mView;
            final TextView mWorldNameView;
            final TextView mWorldMark;
            final TextView mWorldSize;
            final TextView mWorldGamemode;
            final TextView mWorldLastPlayed;
            final TextView mWorldPath;
            World mWorld;

            ViewHolder(View view) {
                super(view);
                mView = view;
                mWorldNameView = view.findViewById(R.id.world_name);
                mWorldMark = view.findViewById(R.id.world_mark);
                mWorldSize = view.findViewById(R.id.world_size);
                mWorldGamemode = view.findViewById(R.id.world_gamemode);
                mWorldLastPlayed = view.findViewById(R.id.world_last_played);
                mWorldPath = view.findViewById(R.id.world_path);
            }

            @Override
            public String toString() {
                return super.toString() + " '" + mWorldNameView.getText() + "'";
            }
        }
    }
}

