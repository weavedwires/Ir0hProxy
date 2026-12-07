package su.weavedwires.iroh.vpn.activity.main;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import su.weavedwires.iroh.vpn.R;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.model.RemoteSubscription;
import su.weavedwires.iroh.vpn.model.Subscription;
import su.weavedwires.iroh.vpn.ping.PingResult;

public class SubscribeCard extends MaterialCardView {
    private static final String DATE_PATTERN = "dd.MM.yyyy HH:mm";
    private static final int SLOW_PING_MILLIS = 500;
    private static final float EXPANDED_ROTATION = 180f;
    private static final float COLLAPSED_ROTATION = 0f;
    private static final float REFRESHING_ALPHA = 0.4f;
    private static final float IDLE_ALPHA = 1f;

    public interface Listener {
        void onToggle(Subscription subscription);

        void onSelect(Connection connection);

        void onEdit(Connection connection);

        void onRefresh(Subscription subscription);

        void onPing(Subscription subscription);

        void onMenu(Subscription subscription, View anchor);
    }

    private final Map<Long, RadioButton> selectorViews = new HashMap<>();
    private final Map<Long, TextView> pingViews = new HashMap<>();
    private final Map<Long, Connection> rowConnections = new HashMap<>();

    private TextView title;
    private TextView subtitle;
    private ImageButton expand;
    private ImageButton refresh;
    private ImageButton ping;
    private ImageButton menu;
    private LinearLayout rows;

    private Listener listener;
    private Subscription subscription;

    public SubscribeCard(Context context) {
        super(context);
    }

    public SubscribeCard(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public SubscribeCard(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        title = findViewById(R.id.subscription_title);
        subtitle = findViewById(R.id.subscription_subtitle);
        expand = findViewById(R.id.subscription_expand);
        refresh = findViewById(R.id.subscription_refresh);
        ping = findViewById(R.id.subscription_ping);
        menu = findViewById(R.id.subscription_menu);
        rows = findViewById(R.id.subscription_rows);

        View header = findViewById(R.id.subscription_header);
        header.setOnClickListener(v -> toggleExpanded());
        expand.setOnClickListener(v -> toggleExpanded());
        refresh.setOnClickListener(v -> notifyRefresh());
        ping.setOnClickListener(v -> notifyPing());
        menu.setOnClickListener(v -> notifyMenu());
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public long getSubscriptionId() {
        return subscription == null ? -1 : subscription.getId();
    }

    public void bind(Subscription subscription, boolean expanded, long selectedId,
                     Map<String, PingResult> pings, boolean refreshing, String error) {
        this.subscription = subscription;

        title.setText(subscription.getName());
        bindRows(subscription, pings);
        applySelection(selectedId);
        applySubtitle(error);
        setExpanded(expanded);
        setRefreshing(refreshing);
        refresh.setVisibility(subscription.isRemote() ? View.VISIBLE : View.GONE);
    }

    public void setExpanded(boolean expanded) {
        rows.setVisibility(expanded ? View.VISIBLE : View.GONE);
        expand.setRotation(expanded ? EXPANDED_ROTATION : COLLAPSED_ROTATION);
    }

    public void setSelected(long selectedId) {
        applySelection(selectedId);
    }

    public void setPing(String ticket, PingResult result) {
        for (Map.Entry<Long, Connection> entry : rowConnections.entrySet()) {
            Connection connection = entry.getValue();
            if (ticket != null && ticket.equals(connection.getTicket())) {
                TextView view = pingViews.get(entry.getKey());
                if (view != null) {
                    bindPing(view, result);
                }
            }
        }
    }

    public void setRefreshing(boolean refreshing) {
        refresh.setEnabled(!refreshing);
        refresh.setAlpha(refreshing ? REFRESHING_ALPHA : IDLE_ALPHA);
    }

    public void setError(String error) {
        applySubtitle(error);
    }

    private void bindRows(Subscription subscription, Map<String, PingResult> pings) {
        rows.removeAllViews();
        selectorViews.clear();
        pingViews.clear();
        rowConnections.clear();

        LayoutInflater inflater = LayoutInflater.from(getContext());
        for (Connection connection : subscription.getConnections()) {
            View row = inflater.inflate(R.layout.item_connection_row, rows, false);
            TextView name = row.findViewById(R.id.connection_title);
            TextView pingText = row.findViewById(R.id.connection_ping);
            RadioButton selector = row.findViewById(R.id.connection_selected);
            ImageButton edit = row.findViewById(R.id.connection_edit);

            name.setText(displayName(connection));
            bindPing(pingText, pings.get(connection.getTicket()));

            row.setOnClickListener(v -> select(connection));
            edit.setOnClickListener(v -> edit(connection));
            selector.setOnClickListener(v -> select(connection));

            selectorViews.put(connection.getId(), selector);
            pingViews.put(connection.getId(), pingText);
            rowConnections.put(connection.getId(), connection);
            rows.addView(row);
        }
    }

    private void applySelection(long selectedId) {
        for (Map.Entry<Long, RadioButton> entry : selectorViews.entrySet()) {
            entry.getValue().setChecked(entry.getKey() == selectedId);
        }
    }

    private void applySubtitle(String error) {
        if (subscription == null) {
            return;
        }
        int color = MaterialColors.getColor(subtitle, com.google.android.material.R.attr.colorOnSurfaceVariant);
        if (error != null && !error.isEmpty()) {
            subtitle.setText(error);
            subtitle.setTextColor(ContextCompat.getColor(getContext(), R.color.disabled));
            return;
        }
        subtitle.setText(subtitleText(subscription));
        subtitle.setTextColor(color);
    }

    private String subtitleText(Subscription subscription) {
        if (subscription instanceof RemoteSubscription) {
            long updatedAt = ((RemoteSubscription) subscription).getUpdatedAt();
            if (updatedAt <= 0) {
                return getContext().getString(R.string.never_updated);
            }
            return new SimpleDateFormat(DATE_PATTERN, Locale.getDefault()).format(new Date(updatedAt));
        }
        int size = subscription.size();
        return getContext().getResources().getQuantityString(R.plurals.servers_count, size, size);
    }

    private void bindPing(TextView view, PingResult result) {
        int neutral = MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurfaceVariant);
        if (result == null) {
            view.setText(R.string.ping_unknown);
            view.setTextColor(neutral);
            return;
        }
        if (!result.isMeasured()) {
            view.setText(R.string.ping_error);
            view.setTextColor(ContextCompat.getColor(getContext(), R.color.disabled));
            return;
        }
        view.setText(getContext().getString(R.string.ping_value, result.getMillis()));
        view.setTextColor(result.getMillis() > SLOW_PING_MILLIS
                ? ContextCompat.getColor(getContext(), R.color.disabled)
                : neutral);
    }

    private static String displayName(Connection connection) {
        return connection.getName() == null ? "" : connection.getName();
    }

    private void toggleExpanded() {
        if (listener != null && subscription != null) {
            listener.onToggle(subscription);
        }
    }

    private void select(Connection connection) {
        if (listener != null) {
            listener.onSelect(connection);
        }
    }

    private void edit(Connection connection) {
        if (listener != null) {
            listener.onEdit(connection);
        }
    }

    private void notifyRefresh() {
        if (listener != null && subscription != null) {
            listener.onRefresh(subscription);
        }
    }

    private void notifyPing() {
        if (listener != null && subscription != null) {
            listener.onPing(subscription);
        }
    }

    private void notifyMenu() {
        if (listener != null && subscription != null) {
            listener.onMenu(subscription, menu);
        }
    }
}
