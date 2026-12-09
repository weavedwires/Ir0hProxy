package su.weavedwires.iroh.vpn.activity.settings;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import su.weavedwires.iroh.vpn.IrohProxyApp;
import su.weavedwires.iroh.vpn.R;
import su.weavedwires.iroh.vpn.activity.app_chooser.AppChooserActivity;
import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.constant.HostScope;
import su.weavedwires.iroh.vpn.constant.NetworkMode;
import su.weavedwires.iroh.vpn.nativ.BinaryVersion;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;

public class SettingsActivity extends AppCompatActivity {
    private static final String TAG = "SettingsActivity";

    private MaterialSwitch hostSwitch;
    private MaterialCheckBox pingParallelSwitch;
    private MaterialCheckBox directConnectionsSwitch;
    private TextInputEditText portInput;
    private TextInputEditText mtuInput;
    private MaterialSwitch vpnSwitch;
    private LinearLayout dnsContainer;
    private TextView binaryVersionView;
    private TextView appVersionView;
    private SettingsRepository settings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DynamicColors.applyToActivityIfAvailable(this);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.settings_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        settings = new SettingsRepository(this);

        hostSwitch = findViewById(R.id.host_switch);
        pingParallelSwitch = findViewById(R.id.ping_parallel_switch);
        directConnectionsSwitch = findViewById(R.id.direct_connections_switch);
        portInput = findViewById(R.id.port_input);
        mtuInput = findViewById(R.id.mtu_input);
        vpnSwitch = findViewById(R.id.vpn_switch);
        dnsContainer = findViewById(R.id.dns_container);
        binaryVersionView = findViewById(R.id.binary_version);
        appVersionView = findViewById(R.id.app_version);

        hostSwitch.setChecked(settings.getHostScope() == HostScope.PUBLIC);
        pingParallelSwitch.setChecked(settings.isPingParallel());
        directConnectionsSwitch.setChecked(!settings.isRelayOnly());
        portInput.setText(Integer.toString(settings.getPort()));
        mtuInput.setText(Integer.toString(settings.getMtu()));
        vpnSwitch.setChecked(settings.isVpnMode());

        for (InetAddress server : settings.getDnsServers()) {
            addDnsField(server.getHostAddress());
        }

        findViewById(R.id.add_dns).setOnClickListener(v -> addDnsField(""));
        findViewById(R.id.apps).setOnClickListener(v -> startActivity(new Intent(this, AppChooserActivity.class)));

        loadAppVersion();
        loadBinaryVersion();
    }

    private void loadAppVersion() {
        appVersionView.setText(queryAppVersion());
    }

    private String queryAppVersion() {
        PackageManager pm = getPackageManager();
        try {
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                info = pm.getPackageInfo(getPackageName(), PackageManager.PackageInfoFlags.of(0));
            } else {
                info = pm.getPackageInfo(getPackageName(), 0);
            }
            if (info.versionName != null) {
                return info.versionName;
            }
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(TAG, "app version is unavailable", e);
        }
        return getString(R.string.binary_version_unknown);
    }

    private void loadBinaryVersion() {
        binaryVersionView.setText(R.string.binary_version_loading);
        new Thread(() -> {
            BinaryVersion version = queryBinaryVersion();
            runOnUiThread(() -> showBinaryVersion(version));
        }).start();
    }

    private BinaryVersion queryBinaryVersion() {
        try {
            IrohProxyApp app = (IrohProxyApp) getApplication();
            return app.getProxyRunner().queryVersion();
        } catch (RuntimeException e) {
            Log.w(TAG, "binary version is unavailable", e);
            return BinaryVersion.UNKNOWN;
        }
    }

    private void showBinaryVersion(BinaryVersion version) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binaryVersionView.setText(version.isKnown()
                ? version.getValue()
                : getString(R.string.binary_version_unknown));
    }

    @Override
    protected void onPause() {
        super.onPause();
        save();
    }

    private void addDnsField(String value) {
        View row = LayoutInflater.from(this).inflate(R.layout.item_dns, dnsContainer, false);
        TextInputEditText input = row.findViewById(R.id.dns_input);
        if (value != null) {
            input.setText(value);
        }
        ImageButton remove = row.findViewById(R.id.dns_remove);
        remove.setOnClickListener(v -> dnsContainer.removeView(row));
        dnsContainer.addView(row);
    }

    private void save() {
        int port = parsePort();
        int mtu = parseMtu();
        portInput.setText(Integer.toString(port));
        mtuInput.setText(Integer.toString(mtu));

        settings.setHostScope(hostSwitch.isChecked() ? HostScope.PUBLIC : HostScope.LOCAL);
        settings.setPort(port);
        settings.setDnsServers(collectDns());
        settings.setMode(vpnSwitch.isChecked() ? NetworkMode.VPN : NetworkMode.PROXY);
        settings.setPingParallel(pingParallelSwitch.isChecked());
        settings.setMtu(mtu);
        // The switch is inverted: checked means direct connections are allowed (relay is optional).
        settings.setRelayOnly(!directConnectionsSwitch.isChecked());
    }

    private int parsePort() {
        String text = portInput.getText().toString().trim();
        if (text.isEmpty()) {
            return Constant.DEFAULT_PORT;
        }
        try {
            int port = Integer.parseInt(text);
            if (port > 0 && port < 65536) {
                return port;
            }
        } catch (NumberFormatException ignored) {
        }
        return Constant.DEFAULT_PORT;
    }

    private int parseMtu() {
        String text = mtuInput.getText().toString().trim();
        if (text.isEmpty()) {
            return Constant.DEFAULT_MTU;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            return Constant.DEFAULT_MTU;
        }
    }

    private List<InetAddress> collectDns() {
        List<InetAddress> servers = new ArrayList<>();
        for (int i = 0; i < dnsContainer.getChildCount(); i++) {
            View row = dnsContainer.getChildAt(i);
            TextInputEditText input = row.findViewById(R.id.dns_input);
            String value = input.getText().toString().trim();
            if (!value.isEmpty()) {
                try {
                    servers.add(InetAddress.getByName(value));
                } catch (UnknownHostException ignored) {
                }
            }
        }
        return servers;
    }

}
