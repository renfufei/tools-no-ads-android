package com.tools.cnc;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.NavController;
import androidx.navigation.NavDestination;
import androidx.navigation.NavGraph;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.ui.AppBarConfiguration;
import androidx.navigation.ui.NavigationUI;

import com.tools.cnc.databinding.ActivityMainBinding;
import com.tools.cnc.ui.UpNavigable;
import com.tools.cnc.ui.archive.DecompressFragment;
import com.tools.cnc.ui.archive.ErrorDialogFragment;
import com.tools.cnc.ui.open.OpenedImageFragment;
import com.tools.cnc.util.IncomingFileStore;
import com.tools.cnc.util.ScreenUtils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    /**
     * The four top level modules, in the same order as {@code menu_nav_modules.xml}.
     * The menu item ids are the destination ids, so these doubles as the set of screens
     * on which the module navigation stays visible.
     */
    private static final int[] MODULE_DESTINATIONS = {
            R.id.archiveFragment,
            R.id.imageToolsFragment,
            R.id.fileTypeFragment,
            R.id.qrToolsFragment,
    };

    /** Where the last used module is remembered between launches. */
    private static final String PREFS_UI_STATE = "ui_state";
    private static final String KEY_LAST_MODULE = "last_module_id";

    /** Deep page (image preview, crop, extraction, ...) restored after a config change. */
    private static final String STATE_DEEP_DESTINATION = "deep_destination_id";
    private static final String STATE_DEEP_ARGUMENTS = "deep_destination_args";

    private ActivityMainBinding binding;
    private NavController navController;
    private AppBarConfiguration appBarConfiguration;

    /** Module the app started on this session; back from any other tab returns here. */
    private int startModuleId;

    /** Padding the layout declares on the app bar, kept so insets can be re-applied. */
    private int appBarPaddingStart;
    private int appBarPaddingEnd;
    private int appBarPaddingBottom;

    /** Latest insets, replayed whenever the navigation bars appear or disappear. */
    private WindowInsetsCompat currentInsets;

    /** Kept so it can be re-armed in onResume after handing a back press to the system. */
    private OnBackPressedCallback backCallback;

    /**
     * Copies an incoming document off the main thread. Reads a content URI and
     * writes the cache copy, which can be tens of megabytes for an archive.
     */
    private ExecutorService importExecutor;

    /** True while an incoming file is being copied; guards against double taps. */
    private boolean importing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Android 15 (targetSdk 35) always draws edge to edge, and the status bar colour
        // is controlled by the app from API 35 on. Handle the system bar areas ourselves
        // so the status bar always matches the app bar and its icons stay readable.
        setUpSystemBars();

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);

        setUpNavController(savedInstanceState);

        applyWindowInsets();
        setUpDestinationListener();
        setUpBackHandling();

        // Last: the destination listeners and the insets must already be in place,
        // otherwise the landing page would open without its title or its padding.
        importExecutor = Executors.newSingleThreadExecutor();
        handleOpenIntent(getIntent(), savedInstanceState == null);
    }

    /**
     * Handles a document another app opened or shared with us.
     *
     * <p>Only {@code ACTION_VIEW} / {@code ACTION_SEND} carry a document; the
     * launcher intent is ignored. The bytes are copied to the cache first because
     * the read grant on a content URI dies with this activity, while the tools
     * behind it (crop, archive extraction) need a stable path.</p>
     *
     * @param allowNavigation false during a configuration change, where the
     *                        fragment manager already restored the back stack
     */
    private void handleOpenIntent(@Nullable Intent intent, boolean allowNavigation) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        boolean isSend = Intent.ACTION_SEND.equals(action)
                || Intent.ACTION_SEND_MULTIPLE.equals(action);
        if (!Intent.ACTION_VIEW.equals(action) && !isSend) {
            return;
        }
        Uri uri = extractDocumentUri(intent);
        if (uri == null) {
            Toast.makeText(this, R.string.open_no_uri, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!allowNavigation) {
            return;
        }
        if (importing) {
            return;
        }
        importing = true;
        setOpenProgressVisible(true);

        String mimeType = intent.getType();
        importExecutor.execute(() -> {
            try {
                IncomingFileStore.Incoming incoming =
                        IncomingFileStore.importUri(getApplicationContext(), uri, mimeType);
                runOnUiThread(() -> {
                    importing = false;
                    setOpenProgressVisible(false);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    openImportedFile(incoming);
                });
            } catch (Exception e) {
                String detail = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    importing = false;
                    setOpenProgressVisible(false);
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    ErrorDialogFragment.showError(getSupportFragmentManager(),
                            getString(R.string.open_failed), detail);
                });
            }
        });
    }

    /** Package-private for tests: picks the document out of VIEW / SEND intents. */
    @Nullable
    @SuppressWarnings("deprecation")
    static Uri extractDocumentUri(@Nullable Intent intent) {
        if (intent == null) {
            return null;
        }
        Uri data = intent.getData();
        if (data != null) {
            return data;
        }
        Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (stream instanceof Uri) {
            return (Uri) stream;
        }
        if (stream instanceof String) {
            try {
                return Uri.parse((String) stream);
            } catch (Exception ignored) {
                return null;
            }
        }
        // ACTION_SEND_MULTIPLE hands over a list; the first document is enough.
        java.util.ArrayList<Uri> uris =
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        if (uris != null && !uris.isEmpty()) {
            return uris.get(0);
        }
        return null;
    }

    /** Routes a copied document to the screen built for its type. */
    private void openImportedFile(IncomingFileStore.Incoming incoming) {
        switch (incoming.kind) {
            case IMAGE:
                navController.navigate(R.id.openedImageFragment,
                        OpenedImageFragment.argsFor(incoming.file.getAbsolutePath(),
                                incoming.displayName, incoming.size,
                                incoming.source == null ? null : incoming.source.toString()));
                break;
            case ARCHIVE:
                // The archive screen doubles as the "what is inside" overview, so an
                // externally opened archive lands exactly where the module flow ends up.
                navController.navigate(R.id.decompressFragment,
                        DecompressFragment.argsFor(incoming.file.getAbsolutePath()));
                break;
            default:
                Toast.makeText(this, R.string.open_unsupported, Toast.LENGTH_LONG).show();
        }
    }

    private void setOpenProgressVisible(boolean visible) {
        binding.openProgress.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A second file can arrive while the app is already running (share sheet,
        // file manager "open with"); onCreate never runs again in that case.
        setIntent(intent);
        handleOpenIntent(intent, true);
    }

    /**
     * Builds the back stack on top of the module the user used last, so reopening the app
     * lands straight on that module instead of a level above it. This has to happen before
     * the first destination is created, hence the programmatic graph (the layout only
     * declares the host fragment).
     *
     * <p>The graph is inflated from scratch on every activity creation, which also resets
     * the back stack. A configuration change (rotation) rebuilds the activity, so whatever
     * deep page was open there - an image preview, a crop editor, an extraction form - is
     * restored explicitly right after the graph is in place.</p>
     */
    private void setUpNavController(@Nullable Bundle savedInstanceState) {
        NavHostFragment navHostFragment = (NavHostFragment)
                getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
        navController = navHostFragment.getNavController();

        startModuleId = lastUsedModule();

        NavGraph graph = navController.getNavInflater().inflate(R.navigation.nav_graph);
        graph.setStartDestination(startModuleId);
        navController.setGraph(graph);

        appBarConfiguration = new AppBarConfiguration.Builder(MODULE_DESTINATIONS).build();
        NavigationUI.setupWithNavController(binding.toolbar, navController, appBarConfiguration);
        NavigationUI.setupWithNavController(binding.bottomNav, navController);
        NavigationUI.setupWithNavController(binding.navRail, navController);

        // NavigationUI's own arrow listener pops exactly one entry, which cannot express
        // "up one directory" in the file picker. Route the arrow through
        // onSupportNavigateUp so the current page gets a say; installed after the setup
        // above so it is the listener that stays.
        binding.toolbar.setNavigationOnClickListener(v -> onSupportNavigateUp());

        restoreDeepDestination(savedInstanceState);
    }

    /**
     * Puts the user back on the page they were looking at before the activity was
     * recreated. Module screens are already restored by the start destination, so only
     * deeper pages need this.
     */
    private void restoreDeepDestination(@Nullable Bundle savedInstanceState) {
        if (savedInstanceState == null) {
            return;
        }
        int destinationId = savedInstanceState.getInt(STATE_DEEP_DESTINATION, 0);
        if (destinationId == 0) {
            return;
        }
        NavDestination current = navController.getCurrentDestination();
        if (current != null && current.getId() == destinationId) {
            return;
        }
        Bundle args = savedInstanceState.getBundle(STATE_DEEP_ARGUMENTS);
        try {
            navController.navigate(destinationId, args);
        } catch (Exception ignored) {
            // The page's arguments no longer resolve (file moved, destination gone):
            // staying on the module screen is a fine fallback.
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (navController == null) {
            return;
        }
        NavDestination current = navController.getCurrentDestination();
        if (current == null || isModuleDestination(current.getId())) {
            return;
        }
        androidx.navigation.NavBackStackEntry entry = navController.getCurrentBackStackEntry();
        outState.putInt(STATE_DEEP_DESTINATION, current.getId());
        outState.putBundle(STATE_DEEP_ARGUMENTS, entry == null ? null : entry.getArguments());
    }

    /**
     * The module navigation is chrome for the four module screens only: on a deeper page
     * (file picker, crop, scan, ...) it would compete with that page's own action bar and
     * suggest a way out that skips the page's own back arrow.
     */
    private void setUpDestinationListener() {
        navController.addOnDestinationChangedListener((controller, destination, arguments) ->
                onDestinationChanged(destination.getId()));

        // Everything above only reacts to *changes*, so the screen the app opened on has to
        // be announced by hand - including its title, which NavigationUI would otherwise
        // leave at the activity label until the first navigation. The title goes through the
        // support action bar on purpose: setting it on the toolbar alone gets overwritten by
        // the window title that AppCompat applies right after onCreate.
        NavDestination current = navController.getCurrentDestination();
        if (current != null) {
            CharSequence label = current.getLabel();
            ActionBar actionBar = getSupportActionBar();
            if (actionBar != null) {
                actionBar.setTitle(label != null ? label : getString(R.string.app_name));
            }
            onDestinationChanged(current.getId());
        }
    }

    private void onDestinationChanged(@IdRes int destinationId) {
        // The file picker needs two different ways out: its up arrow walks one directory
        // up, so leaving the picker altogether gets a dedicated "取消" action.
        binding.btnAppBarAction.setVisibility(
                destinationId == R.id.filePickerFragment ? View.VISIBLE : View.GONE);

        boolean isModule = isModuleDestination(destinationId);
        updateNavigationVisibility(isModule);

        if (isModule) {
            rememberLastModule(destinationId);
        }
    }

    /**
     * Portrait shows the four modules in a bottom bar; landscape moves them into a rail so
     * the bar does not eat 80dp of an already short screen.
     */
    private void updateNavigationVisibility(boolean isModuleDestination) {
        boolean landscape = ScreenUtils.isLandscape(this);

        binding.bottomNavContainer.setVisibility(
                isModuleDestination && !landscape ? View.VISIBLE : View.GONE);
        binding.navRailContainer.setVisibility(
                isModuleDestination && landscape ? View.VISIBLE : View.GONE);

        // Whether the page keeps the bottom inset depends on which bar is showing.
        ViewCompat.requestApplyInsets(binding.getRoot());
    }

    /**
     * Back from a secondary module returns to the module the app opened on (and only then
     * leaves the app), which is what users expect from a tab bar.
     */
    private void setUpBackHandling() {
        backCallback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBack();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
    }

    /**
     * Single place that decides what "back" means.
     *
     * <p>On a deep page (picker, crop, extract, scan, …) it walks one level up the
     * navigation stack and stays in the app. The old code handed the press back to
     * the system instead, which finishes the activity once nothing handles it - so
     * "back" on those screens could close the whole app. It also relied on
     * re-dispatching from inside a back callback, which is exactly the pattern
     * predictive back (Android 15+) does not support, so popping is done here.</p>
     */
    private void handleBack() {
        NavDestination current = navController == null ? null : navController.getCurrentDestination();
        if (current == null) {
            finish();
            return;
        }

        if (!isModuleDestination(current.getId())) {
            if (navController.popBackStack()) {
                return;
            }
            // Nothing to pop (page reached without a parent entry): go to the module.
            navController.navigate(startModuleId);
            return;
        }

        if (current.getId() != startModuleId) {
            binding.bottomNav.setSelectedItemId(startModuleId);
            return;
        }

        // The session started on a module: leave the app.
        if (backCallback != null) {
            backCallback.setEnabled(false);
        }
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The "let the system handle it" path above disables the callback; re-arm it so a
        // later back press still unwinds between modules (e.g. after a dialog closed it).
        if (backCallback != null) {
            backCallback.setEnabled(true);
        }
    }

    private int lastUsedModule() {
        int saved = uiPrefs().getInt(KEY_LAST_MODULE, MODULE_DESTINATIONS[0]);
        return isModuleDestination(saved) ? saved : MODULE_DESTINATIONS[0];
    }

    private void rememberLastModule(@IdRes int destinationId) {
        uiPrefs().edit().putInt(KEY_LAST_MODULE, destinationId).apply();
    }

    private SharedPreferences uiPrefs() {
        return getSharedPreferences(PREFS_UI_STATE, Context.MODE_PRIVATE);
    }

    private static boolean isModuleDestination(@IdRes int destinationId) {
        for (int moduleId : MODULE_DESTINATIONS) {
            if (moduleId == destinationId) {
                return true;
            }
        }
        return false;
    }

    /** Draw edge to edge and pick a system bar icon colour that is visible on our surface. */
    private void setUpSystemBars() {
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Clear the platform default colours so the areas behind the bars show our own
            // background instead of an opaque system colour. From API 35 these calls are
            // ignored by the platform (the window is always edge to edge).
            window.setStatusBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                window.setNavigationBarColor(Color.TRANSPARENT);
            }
        }

        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        // The strip behind the status bar is the blue app bar -> light (white) icons.
        controller.setAppearanceLightStatusBars(false);
        // The strip behind the navigation bar is the page/nav bar background -> follow the theme.
        controller.setAppearanceLightNavigationBars(!isNightMode());
    }

    private boolean isNightMode() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * Insets the app bar and the page area manually, now that the window itself is no
     * longer inset by the system. Without this the page title would sit under the status
     * bar / notch and the bottom of every page would sit under the navigation bar.
     */
    private void applyWindowInsets() {
        appBarPaddingStart = binding.appBar.getPaddingStart();
        appBarPaddingEnd = binding.appBar.getPaddingEnd();
        appBarPaddingBottom = binding.appBar.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, windowInsets) -> {
            currentInsets = windowInsets;
            updateInsets();
            return windowInsets;
        });

        ViewCompat.requestApplyInsets(binding.getRoot());
    }

    private void updateInsets() {
        if (currentInsets == null) {
            return;
        }
        Insets bars = currentInsets.getInsets(WindowInsetsCompat.Type.systemBars());
        Insets cutout = currentInsets.getInsets(WindowInsetsCompat.Type.displayCutout());
        Insets ime = currentInsets.getInsets(WindowInsetsCompat.Type.ime());

        int insetStart = Math.max(bars.left, cutout.left);
        int insetEnd = Math.max(bars.right, cutout.right);
        int insetBottom = Math.max(bars.bottom, cutout.bottom);

        binding.appBar.setPaddingRelative(appBarPaddingStart + insetStart, bars.top,
                appBarPaddingEnd + insetEnd, appBarPaddingBottom);

        boolean bottomBarVisible = binding.bottomNavContainer.getVisibility() == View.VISIBLE;
        boolean railVisible = binding.navRailContainer.getVisibility() == View.VISIBLE;

        // The navigation containers paint the strip behind the system bars themselves.
        binding.bottomNavContainer.setPaddingRelative(bottomBarVisible ? insetStart : 0, 0,
                bottomBarVisible ? insetEnd : 0, insetBottom);
        binding.navRailContainer.setPaddingRelative(insetStart, 0, 0, insetBottom);

        // The page only has to keep the bottom inset when no navigation bar is there to
        // absorb it; the keyboard always needs room of its own, bar or not.
        int hostBottom = bottomBarVisible ? 0 : Math.max(insetBottom, ime.bottom);
        binding.navHostFragment.setPadding(railVisible ? 0 : insetStart, 0, insetEnd, hostBottom);
    }

    @Override
    public boolean onSupportNavigateUp() {
        // Pages that treat "up" as something else (the file picker walks one directory
        // up) are asked first, so the toolbar keeps a single owner in the activity.
        Fragment currentFragment = currentNavFragment();
        if (currentFragment instanceof UpNavigable
                && ((UpNavigable) currentFragment).navigateUpInPage()) {
            return true;
        }
        if (NavigationUI.navigateUp(navController, appBarConfiguration)) {
            return true;
        }
        // A deep page whose parent is not encoded in the graph: behave like back
        // instead of leaving the arrow doing nothing.
        NavDestination current = navController.getCurrentDestination();
        if (current != null && !isModuleDestination(current.getId())) {
            return navController.popBackStack();
        }
        return super.onSupportNavigateUp();
    }

    /** Fragment currently shown inside the navigation host, or {@code null}. */
    @Nullable
    private Fragment currentNavFragment() {
        Fragment host = getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
        if (!(host instanceof NavHostFragment)) {
            return null;
        }
        java.util.List<Fragment> children = host.getChildFragmentManager().getFragments();
        return children.isEmpty() ? null : children.get(0);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (importExecutor != null) {
            importExecutor.shutdownNow();
            importExecutor = null;
        }
    }
}
