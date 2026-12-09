package su.weavedwires.iroh.vpn.activity.main;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.PopupMenu;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

import su.weavedwires.iroh.vpn.IrohProxyApp;
import su.weavedwires.iroh.vpn.ProxyService;
import su.weavedwires.iroh.vpn.R;
import su.weavedwires.iroh.vpn.activity.connection_config.ConnectionConfigActivity;
import su.weavedwires.iroh.vpn.activity.settings.SettingsActivity;
import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.model.IrohSocksLink;
import su.weavedwires.iroh.vpn.model.LocalSubscription;
import su.weavedwires.iroh.vpn.model.RemoteSubscription;
import su.weavedwires.iroh.vpn.model.Subscription;
import su.weavedwires.iroh.vpn.net.FetchedSubscription;
import su.weavedwires.iroh.vpn.net.SubscriptionFetcher;
import su.weavedwires.iroh.vpn.ping.PingProbe;
import su.weavedwires.iroh.vpn.ping.PingResult;
import su.weavedwires.iroh.vpn.ping.PingScheduler;
import su.weavedwires.iroh.vpn.proxy.ProxyStateBus;
import su.weavedwires.iroh.vpn.proxy.ProxyStateListener;
import su.weavedwires.iroh.vpn.repository.ConnectionRepository;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;
import su.weavedwires.iroh.vpn.repository.SubscriptionRepository;

public class MainActivity extends AppCompatActivity implements ProxyStateListener, SubscribeCard.Listener {
    private static final String TAG = "MainActivity";
    private static final Executor NEW_THREAD = task -> {
        Thread thread = new Thread(task, "refresh");
        thread.setDaemon(true);
        thread.start();
    };
    private static final int MENU_ADD_SUBSCRIPTION = 0;
    private static final int MENU_ADD_CONNECTION = 1;
    private static final int MENU_PASTE = 2;
    private static final int MENU_RENAME = 3;
    private static final int MENU_REFRESH = 4;
    private static final int MENU_COPY_LINK = 5;
    private static final int MENU_DELETE = 6;

    private SettingsRepository settings;
    private SubscriptionRepository repository;
    private ConnectionRepository localConnections;
    private SubscriptionAdapter adapter;
    private FloatingActionButton enableButton;
    private String lastShownError;

    private SubscriptionFetcher fetcher;
    private PingScheduler pingScheduler;

    private final Set<Long> refreshingSubscriptions = new HashSet<>();
    private long selectedId;
    private boolean restartAfterStop;

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> startProxy());

    private final ActivityResultLauncher<Intent> vpnPrepareLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    startProxy();
                }
            });

    private final ActivityResultLauncher<Intent> editLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    applyEdit(result.getData());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DynamicColors.applyToActivityIfAvailable(this);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        settings = new SettingsRepository(this);
        repository = new SubscriptionRepository(this);
        localConnections = new ConnectionRepository(this);
        fetcher = new SubscriptionFetcher();

        RecyclerView connectionList = findViewById(R.id.connection_list);

        adapter = new SubscriptionAdapter(this);
        Connection selected = repository.getSelected();
        selectedId = selected == null ? -1 : selected.getId();
        adapter.setSelectedId(selectedId);

        connectionList.setLayoutManager(new LinearLayoutManager(this));
        connectionList.setAdapter(adapter);
        adapter.submitList(repository.getList());

        enableButton = findViewById(R.id.enable_button);
        enableButton.setOnClickListener(v -> toggleProxy());
        findViewById(R.id.settings_button).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.add_button).setOnClickListener(this::showAddMenu);

        handleIncomingLink(getIntent());

        ProxyStateBus proxyStateBus = ((IrohProxyApp) getApplication()).getProxyStateStore();
        getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onStart(@NonNull LifecycleOwner owner) {
                proxyStateBus.addListener(MainActivity.this);
            }

            @Override
            public void onStop(@NonNull LifecycleOwner owner) {
                proxyStateBus.removeListener(MainActivity.this);
            }
        });

        createPingScheduler();
        refreshSubscriptions();
        pingAll();
    }

    @Override
    protected void onStart() {
        syncState();
        super.onStart();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        fetcher.cancel();
        if (pingScheduler != null) {
            pingScheduler.shutdown();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingLink(intent);
    }

    @Override
    public void onToggle(Subscription subscription) {
        adapter.toggleExpanded(subscription);
    }

    @Override
    public void onSelect(Connection connection) {
        selectConnection(connection);
    }

    @Override
    public void onEdit(Connection connection) {
        editConnection(connection);
    }

    @Override
    public void onRefresh(Subscription subscription) {
        if (subscription instanceof RemoteSubscription) {
            refreshSubscription((RemoteSubscription) subscription);
        }
    }

    @Override
    public void onPing(Subscription subscription) {
        if (pingScheduler == null) {
            return;
        }
        List<Connection> connections = subscription.getConnections();
        pingScheduler.measureAll(connections, this::applyPing);
    }

    @Override
    public void onMenu(Subscription subscription, View anchor) {
        showSubscriptionMenu(subscription, anchor);
    }

    private void createPingScheduler() {
        File binary = new File(getApplicationInfo().nativeLibraryDir, Constant.IROH_BINARY_NAME + ".so");
        if (!binary.isFile()) {
            Log.w(TAG, "ping is unavailable: binary is missing");
            return;
        }
        pingScheduler = new PingScheduler(
                new PingProbe(getFilesDir(), binary, settings),
                settings::isPingParallel,
                ContextCompat.getMainExecutor(this));
    }

    private void handleIncomingLink(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) {
            return;
        }
        String link = intent.getData().toString();
        intent.setData(null);
        importLink(link);
    }

    private void showAddMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, MENU_ADD_SUBSCRIPTION, 0, R.string.add_subscription);
        popup.getMenu().add(0, MENU_ADD_CONNECTION, 1, R.string.add_connection);
        popup.getMenu().add(0, MENU_PASTE, 2, R.string.add_from_clipboard);
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case MENU_ADD_SUBSCRIPTION -> SubscriptionDialog.showAdd(this, this::importLink);
                case MENU_ADD_CONNECTION -> editLauncher.launch(connectionEditor(null));
                case MENU_PASTE -> pasteFromClipboard();
                default -> {
                    return false;
                }
            }
            return true;
        });
        popup.show();
    }

    private void showSubscriptionMenu(Subscription subscription, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        if (subscription.isRemote()) {
            popup.getMenu().add(0, MENU_REFRESH, 0, R.string.refresh_subscription);
            popup.getMenu().add(0, MENU_RENAME, 1, R.string.rename);
            popup.getMenu().add(0, MENU_COPY_LINK, 2, R.string.copy_link);
            popup.getMenu().add(0, MENU_DELETE, 3, R.string.remove);
        } else {
            popup.getMenu().add(0, MENU_ADD_CONNECTION, 0, R.string.add_connection);
            popup.getMenu().add(0, MENU_PASTE, 1, R.string.add_from_clipboard);
        }
        popup.setOnMenuItemClickListener(item -> {
            if (!subscription.isRemote()) {
                switch (item.getItemId()) {
                    case MENU_ADD_CONNECTION -> editLauncher.launch(connectionEditor(null));
                    case MENU_PASTE -> pasteFromClipboard();
                    default -> {
                        return false;
                    }
                }
                return true;
            }

            switch (item.getItemId()) {
                case MENU_REFRESH -> onRefresh(subscription);
                case MENU_RENAME -> SubscriptionDialog.showRename(this, subscription.getName(),
                        name -> renameSubscription(subscription, name));
                case MENU_COPY_LINK -> copySubscriptionLink(subscription);
                case MENU_DELETE -> confirmDeleteSubscription(subscription);
                default -> {
                    return false;
                }
            }
            return true;
        });
        popup.show();
    }

    private void renameSubscription(Subscription subscription, String name) {
        repository.rename(subscription.getId(), name);
        reload();
    }

    private void copySubscriptionLink(Subscription subscription) {
        if (!(subscription instanceof RemoteSubscription)) {
            return;
        }
        String link = ((RemoteSubscription) subscription).getUrl().toExternalForm();
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("subscription-link", link));
        notify(R.string.copied_to_clipboard);
    }

    private void confirmDeleteSubscription(Subscription subscription) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_confirm_title)
                .setMessage(R.string.delete_confirm_message)
                .setPositiveButton(R.string.remove, (dialog, which) -> {
                    repository.deleteRemote(subscription.getId());
                    reload();
                    ensureSelection();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void pasteFromClipboard() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = clipboard != null ? clipboard.getPrimaryClip() : null;
        if (clip == null || clip.getItemCount() == 0) {
            notify(R.string.clipboard_empty);
            return;
        }
        importLink(clip.getItemAt(0).coerceToText(this).toString());
    }

    private void importLink(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return;
        }
        if (IrohSocksLink.matches(value)) {
            addLocalConnection(value);
            return;
        }
        if (isHttpLink(value)) {
            addSubscription(value);
            return;
        }
        notify(R.string.invalid_link);
    }

    private static boolean isHttpLink(String value) {
        String lower = value.toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private void addLocalConnection(String link) {
        Connection connection;
        try {
            connection = new IrohSocksLink(link).toConnection();
        } catch (IllegalArgumentException e) {
            notify(R.string.invalid_link);
            return;
        }

        boolean first = localConnections.isEmpty();
        localConnections.add(connection);
        if (first) {
            selectConnection(connection);
        }
        reload();
    }

    private void addSubscription(String link) {
        NEW_THREAD.execute(() -> {
            try {
                FetchedSubscription fetched = fetcher.fetch(link);
                runOnUiThread(() -> applyNewSubscription(link, fetched));
            } catch (IOException e) {
                runOnUiThread(() -> notifyError(e));
            }
        });
    }

    private void applyNewSubscription(String link, FetchedSubscription fetched) {
        URL url;
        try {
            url = new URL(link);
        } catch (MalformedURLException e) {
            notify(R.string.invalid_link);
            return;
        }

        repository.saveRemote(url, fetched.getTitle(), fetched.getConnections());
        reload();
        ensureSelection();
        showSkipped(fetched.getSkipped());
    }

    private void refreshSubscriptions() {
        for (RemoteSubscription subscription : repository.getRemote()) {
            refreshSubscription(subscription);
        }
    }

    private void refreshSubscription(RemoteSubscription subscription) {
        long id = subscription.getId();
        if (!refreshingSubscriptions.add(id)) {
            return;
        }
        adapter.setRefreshing(id, true);

        NEW_THREAD.execute(() -> {
            FetchedSubscription fetched = null;
            String error = null;
            try {
                fetched = fetcher.fetch(subscription.getUrl().toExternalForm());
            } catch (IOException e) {
                error = describe(e);
            }

            FetchedSubscription result = fetched;
            String failure = error;
            runOnUiThread(() -> {
                refreshingSubscriptions.remove(id);
                adapter.setRefreshing(id, false);
                if (result != null) {
                    applyRefresh(subscription, result);
                } else {
                    adapter.setError(id, failure);
                    notify(getString(R.string.subscription_refresh_failed, subscription.getName(), failure));
                }
            });
        });
    }

    private void applyRefresh(RemoteSubscription subscription, FetchedSubscription fetched) {
        String sourceName = fetched.getTitle() == null ? subscription.getSourceName() : fetched.getTitle();
        repository.replaceContent(subscription.getId(), sourceName, fetched.getConnections());
        adapter.setError(subscription.getId(), null);
        reload();
        ensureSelection(subscription.getId());
        showSkipped(fetched.getSkipped());
    }

    private void showSkipped(int skipped) {
        if (skipped > 0) {
            notify(getString(R.string.subscription_skipped, skipped));
        }
    }

    private void pingAll() {
        if (pingScheduler == null) {
            return;
        }
        List<Connection> connections = flattenConnections();
        pingScheduler.measureAll(connections, this::applyPing);
    }

    private void applyPing(Connection connection, PingResult result) {
        adapter.setPing(connection.getTicket(), result);
    }

    private List<Connection> flattenConnections() {
        List<Connection> connections = new ArrayList<>();
        for (Subscription subscription : repository.getList()) {
            connections.addAll(subscription.getConnections());
        }
        return connections;
    }

    private void reload() {
        adapter.submitList(repository.getList());
        adapter.setSelectedId(selectedId);
    }

    private void ensureSelection() {
        ensureSelection(-1);
    }

    private void ensureSelection(long preferredSubscriptionId) {
        if (repository.findConnection(selectedId) != null) {
            return;
        }
        if (preferredSubscriptionId != -1) {
            RemoteSubscription preferred = repository.getRemote(preferredSubscriptionId);
            if (preferred != null && preferred.size() > 0) {
                selectConnection(preferred.getConnections().get(0));
                return;
            }
        }
        for (Subscription subscription : repository.getList()) {
            if (subscription.size() > 0) {
                selectConnection(subscription.getConnections().get(0));
                return;
            }
        }
        selectConnection(null);
    }

    private Intent connectionEditor(Connection connection) {
        return new Intent(this, ConnectionConfigActivity.class)
                .putExtra(Constant.EXTRA_CONNECTION, connection)
                .putExtra(Constant.EXTRA_SUBSCRIPTION_ID, LocalSubscription.ID);
    }

    private void editConnection(Connection connection) {
        Subscription owner = repository.subscriptionOf(connection.getId());
        long subscriptionId = owner == null ? LocalSubscription.ID : owner.getId();
        Intent intent = new Intent(this, ConnectionConfigActivity.class)
                .putExtra(Constant.EXTRA_CONNECTION, connection)
                .putExtra(Constant.EXTRA_SUBSCRIPTION_ID, subscriptionId);
        editLauncher.launch(intent);
    }

    private void applyEdit(Intent data) {
        Connection connection = IntentCompat.getParcelableExtra(data, Constant.EXTRA_CONNECTION, Connection.class);
        if (connection == null) {
            return;
        }
        long subscriptionId = data.getLongExtra(Constant.EXTRA_SUBSCRIPTION_ID, LocalSubscription.ID);
        boolean deleted = data.getBooleanExtra(Constant.EXTRA_DELETED, false);

        if (subscriptionId == LocalSubscription.ID) {
            applyLocalEdit(connection, deleted);
        } else {
            applyRemoteEdit(subscriptionId, connection, deleted);
        }
    }

    private void applyLocalEdit(Connection connection, boolean deleted) {
        if (deleted) {
            localConnections.delete(connection.getId());
            reload();
            ensureSelection();
            return;
        }
        if (localConnections.contains(connection.getId())) {
            localConnections.update(connection.getId(), connection);
        } else {
            localConnections.add(connection);
        }
        reload();
    }

    private void applyRemoteEdit(long subscriptionId, Connection connection, boolean deleted) {
        if (deleted) {
            repository.deleteRemoteConnection(subscriptionId, connection.getId());
            reload();
            ensureSelection();
            return;
        }

        List<Connection> connections = repository.getRemoteConnections(subscriptionId);
        boolean replaced = false;
        for (int index = 0; index < connections.size(); index++) {
            if (connections.get(index).getId() == connection.getId()) {
                connections.set(index, connection);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            return;
        }
        repository.setRemoteConnections(subscriptionId, connections);
        reload();
    }

    private void selectConnection(Connection connection) {
        long newId = connection == null ? -1 : connection.getId();
        boolean changed = newId != selectedId;
        selectedId = newId;
        adapter.setSelectedId(selectedId);
        repository.setSelected(connection);

        // Switching to another connection while the tunnel is up means a real stop/start:
        // the service reads the selected connection only when it starts.
        if (changed && isProxyRunning()) {
            restartAfterStop = connection != null;
            stopProxy();
        }
    }

    private void toggleProxy() {
        restartAfterStop = false;
        if (isProxyRunning()) {
            stopProxy();
        } else {
            startProxy();
        }
    }

    private boolean isProxyRunning() {
        try {
            return ((IrohProxyApp) getApplication()).getProxyRunner().isRunning();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private void startProxy() {
        Connection connection = repository.findConnection(selectedId);
        if (connection == null) {
            notify(R.string.no_connection_selected);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }

        if (settings.isVpnMode()) {
            Intent prepare = VpnService.prepare(this);
            if (prepare != null) {
                vpnPrepareLauncher.launch(prepare);
                return;
            }
        }

        Intent intent = new Intent(this, ProxyService.class)
                .setAction(Constant.ACTION_START);

        ContextCompat.startForegroundService(this, intent);
    }

    private void stopProxy() {
        startService(new Intent(this, ProxyService.class).setAction(Constant.ACTION_STOP));
    }

    @Override
    public void onStarted() {
        lastShownError = null;
        updatePowerButton(true);
    }

    @Override
    public void onStopped() {
        updatePowerButton(false);
        if (restartAfterStop) {
            restartAfterStop = false;
            startProxy();
        }
    }

    @Override
    public void onError(String error) {
        updatePowerButton(false);
        showError(error);
    }

    private void syncState() {
        boolean running = isProxyRunning();
        updatePowerButton(running);
        if (running) {
            lastShownError = null;
        }
    }

    private void showError(String error) {
        if (error == null || error.isEmpty() || error.equals(lastShownError)) {
            return;
        }
        lastShownError = error;
        Snackbar.make(findViewById(R.id.main), error, Snackbar.LENGTH_LONG).show();
    }

    private void notifyError(IOException error) {
        notify(describe(error));
    }

    private static String describe(IOException error) {
        String message = error.getMessage();
        return message == null || message.isEmpty() ? "error" : message;
    }

    private void notify(int stringId) {
        Snackbar.make(findViewById(R.id.main), stringId, Snackbar.LENGTH_SHORT).show();
    }

    private void notify(String message) {
        Snackbar.make(findViewById(R.id.main), message, Snackbar.LENGTH_SHORT).show();
    }

    private void updatePowerButton(boolean enabled) {
        if (enabled) {
            enableButton.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.enabled)));
            enableButton.setImageTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.white)));
            enableButton.setContentDescription(getString(R.string.disable));
        } else {
            int surface = MaterialColors.getColor(enableButton,
                    com.google.android.material.R.attr.colorSurfaceContainerHighest);
            int onSurface = MaterialColors.getColor(enableButton,
                    com.google.android.material.R.attr.colorOnSurfaceVariant);
            enableButton.setBackgroundTintList(ColorStateList.valueOf(surface));
            enableButton.setImageTintList(ColorStateList.valueOf(onSurface));
            enableButton.setContentDescription(getString(R.string.enable));
        }
    }
}
