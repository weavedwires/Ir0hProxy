package su.weavedwires.iroh.vpn.activity.main;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import su.weavedwires.iroh.vpn.R;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.model.RemoteSubscription;
import su.weavedwires.iroh.vpn.model.Subscription;
import su.weavedwires.iroh.vpn.ping.PingResult;

public class SubscriptionAdapter extends ListAdapter<Subscription, SubscriptionAdapter.Holder> {
    private static final String PAYLOAD_EXPANDED = "expanded";
    private static final long NO_SELECTION = -1;

    private static final DiffUtil.ItemCallback<Subscription> DIFF = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull Subscription oldItem, @NonNull Subscription newItem) {
            return oldItem.getId() == newItem.getId();
        }

        @Override
        public boolean areContentsTheSame(@NonNull Subscription oldItem, @NonNull Subscription newItem) {
            return contentKey(oldItem).equals(contentKey(newItem));
        }
    };

    private final SubscribeCard.Listener listener;
    private final Set<Long> collapsed = new HashSet<>();
    private final Set<SubscribeCard> boundCards = new HashSet<>();
    private final Map<String, PingResult> pings = new HashMap<>();
    private final Set<Long> refreshing = new HashSet<>();
    private final Map<Long, String> errors = new HashMap<>();

    private long selectedId = NO_SELECTION;

    public SubscriptionAdapter(SubscribeCard.Listener listener) {
        super(DIFF);
        this.listener = listener;
    }

    public void toggleExpanded(Subscription subscription) {
        long id = subscription.getId();
        if (!collapsed.remove(id)) {
            collapsed.add(id);
        }
        int position = indexOf(id);
        if (position != RecyclerView.NO_POSITION) {
            notifyItemChanged(position, PAYLOAD_EXPANDED);
        }
    }

    public boolean isExpanded(long subscriptionId) {
        return !collapsed.contains(subscriptionId);
    }

    public void setSelectedId(long connectionId) {
        if (selectedId == connectionId) {
            return;
        }
        selectedId = connectionId;
        for (SubscribeCard card : boundCards) {
            card.setSelected(connectionId);
        }
    }

    public void setPing(String ticket, PingResult result) {
        pings.put(ticket, result);
        for (SubscribeCard card : boundCards) {
            card.setPing(ticket, result);
        }
    }

    public void setRefreshing(long subscriptionId, boolean value) {
        if (value) {
            refreshing.add(subscriptionId);
        } else {
            refreshing.remove(subscriptionId);
        }
        for (SubscribeCard card : boundCards) {
            if (card.getSubscriptionId() == subscriptionId) {
                card.setRefreshing(value);
            }
        }
    }

    public void setError(long subscriptionId, String message) {
        if (message == null) {
            errors.remove(subscriptionId);
        } else {
            errors.put(subscriptionId, message);
        }
        for (SubscribeCard card : boundCards) {
            if (card.getSubscriptionId() == subscriptionId) {
                card.setError(message);
            }
        }
    }

    public List<Connection> getConnections() {
        List<Connection> connections = new ArrayList<>();
        for (Subscription subscription : getCurrentList()) {
            connections.addAll(subscription.getConnections());
        }
        return connections;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_subscription, parent, false);
        SubscribeCard card = (SubscribeCard) view;
        card.setListener(listener);
        return new Holder(card);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Subscription subscription = getCurrentList().get(position);
        holder.bind(subscription);
        boundCards.add(holder.card);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.contains(PAYLOAD_EXPANDED)) {
            SubscribeCard card = (SubscribeCard) holder.itemView;
            card.setExpanded(isExpanded(getCurrentList().get(position).getId()));
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        boundCards.remove(holder.card);
        super.onViewRecycled(holder);
    }

    private int indexOf(long subscriptionId) {
        for (int index = 0; index < getCurrentList().size(); index++) {
            if (getCurrentList().get(index).getId() == subscriptionId) {
                return index;
            }
        }
        return RecyclerView.NO_POSITION;
    }

    private static String contentKey(Subscription subscription) {
        StringBuilder key = new StringBuilder(subscription.getName());
        if (subscription instanceof RemoteSubscription) {
            key.append('#').append(((RemoteSubscription) subscription).getUpdatedAt());
        }
        for (Connection connection : subscription.getConnections()) {
            key.append('|')
                    .append(connection.getId())
                    .append(':')
                    .append(connection.getName())
                    .append(':')
                    .append(connection.getUser())
                    .append(':')
                    .append(connection.getTicket());
        }
        return key.toString();
    }

    class Holder extends RecyclerView.ViewHolder {
        private final SubscribeCard card;

        Holder(@NonNull SubscribeCard card) {
            super(card);
            this.card = card;
        }

        void bind(Subscription subscription) {
            card.bind(
                    subscription,
                    isExpanded(subscription.getId()),
                    selectedId,
                    pings,
                    refreshing.contains(subscription.getId()),
                    errors.get(subscription.getId()));
        }
    }
}
