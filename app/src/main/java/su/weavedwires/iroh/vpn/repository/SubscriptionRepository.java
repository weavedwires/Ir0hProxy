package su.weavedwires.iroh.vpn.repository;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import su.weavedwires.iroh.vpn.R;
import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.model.ConnectionMerge;
import su.weavedwires.iroh.vpn.model.LocalSubscription;
import su.weavedwires.iroh.vpn.model.RemoteSubscription;
import su.weavedwires.iroh.vpn.model.Subscription;

public class SubscriptionRepository {
    private static final String TAG = "SubscriptionRepository";

    private final Context context;
    private final SharedPreferences prefs;
    private final ConnectionRepository local;

    public SubscriptionRepository(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = SecurePrefs.get(this.context);
        this.local = new ConnectionRepository(this.context);
    }

    public List<Subscription> getList() {
        List<Subscription> subscriptions = new ArrayList<>();
        LocalSubscription local = getLocal();
        if (local.size() > 0) {
            subscriptions.add(local);
        }
        subscriptions.addAll(getRemote());
        return subscriptions;
    }

    public LocalSubscription getLocal() {
        return new LocalSubscription(context.getString(R.string.servers_wrapper), local.getList());
    }

    public List<RemoteSubscription> getRemote() {
        List<RemoteSubscription> subscriptions = new ArrayList<>();
        String raw = prefs.getString(Constant.SUBSCRIPTIONS, null);
        if (raw == null || raw.isEmpty()) {
            return subscriptions;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int index = 0; index < array.length(); index++) {
                JSONObject item = array.optJSONObject(index);
                if (item == null) {
                    continue;
                }
                try {
                    subscriptions.add(RemoteSubscription.fromJson(item));
                } catch (JSONException e) {
                    Log.w(TAG, "Can`t decode subscription", e);
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "Can`t decode subscription list", e);
        }
        return subscriptions;
    }

    public RemoteSubscription getRemote(long id) {
        for (RemoteSubscription subscription : getRemote()) {
            if (subscription.getId() == id) {
                return subscription;
            }
        }
        return null;
    }

    public long saveRemote(URL url, String sourceName, List<Connection> connections) {
        List<RemoteSubscription> subscriptions = getRemote();
        for (RemoteSubscription existing : subscriptions) {
            if (existing.hasSameUrl(url)) {
                RemoteSubscription updated = existing.withContent(
                        sourceName,
                        ConnectionMerge.merge(existing.getConnections(), connections),
                        System.currentTimeMillis());
                replace(subscriptions, updated);
                persist(subscriptions);
                return updated.getId();
            }
        }

        RemoteSubscription created = RemoteSubscription.create(nextId(subscriptions), url, sourceName, connections);
        subscriptions.add(created);
        persist(subscriptions);
        return created.getId();
    }

    public void replaceContent(long id, String sourceName, List<Connection> connections) {
        List<RemoteSubscription> subscriptions = getRemote();
        RemoteSubscription existing = findById(subscriptions, id);
        if (existing == null) {
            return;
        }
        replace(subscriptions, existing.withContent(
                sourceName,
                ConnectionMerge.merge(existing.getConnections(), connections),
                System.currentTimeMillis()));
        persist(subscriptions);
    }

    public void rename(long id, String name) {
        List<RemoteSubscription> subscriptions = getRemote();
        RemoteSubscription existing = findById(subscriptions, id);
        if (existing == null) {
            return;
        }
        replace(subscriptions, existing.withCustomName(name));
        persist(subscriptions);
    }

    public void deleteRemote(long id) {
        List<RemoteSubscription> subscriptions = getRemote();
        RemoteSubscription existing = findById(subscriptions, id);
        if (existing == null) {
            return;
        }
        subscriptions.remove(existing);
        persist(subscriptions);
    }

    public Connection getSelected() {
        String raw = prefs.getString(Constant.SELECTED, null);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return findConnection(Long.parseLong(raw));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public void setSelected(Connection connection) {
        if (connection == null) {
            prefs.edit().remove(Constant.SELECTED).apply();
            return;
        }
        prefs.edit().putString(Constant.SELECTED, String.valueOf(connection.getId())).apply();
    }

    public Connection findConnection(long connectionId) {
        Connection found = local.getById(connectionId);
        if (found != null) {
            return found;
        }
        for (RemoteSubscription subscription : getRemote()) {
            Connection candidate = subscription.findConnection(connectionId);
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    public Subscription subscriptionOf(long connectionId) {
        LocalSubscription servers = getLocal();
        if (servers.findConnection(connectionId) != null) {
            return servers;
        }
        for (RemoteSubscription subscription : getRemote()) {
            if (subscription.findConnection(connectionId) != null) {
                return subscription;
            }
        }
        return null;
    }

    public List<Connection> getRemoteConnections(long id) {
        RemoteSubscription subscription = getRemote(id);
        return subscription == null ? new ArrayList<>() : new ArrayList<>(subscription.getConnections());
    }

    public void setRemoteConnections(long id, List<Connection> connections) {
        List<RemoteSubscription> subscriptions = getRemote();
        RemoteSubscription existing = findById(subscriptions, id);
        if (existing == null) {
            return;
        }
        replace(subscriptions, existing.withContent(existing.getSourceName(), connections, existing.getUpdatedAt()));
        persist(subscriptions);
    }

    public void deleteRemoteConnection(long id, long connectionId) {
        List<Connection> connections = getRemoteConnections(id);
        for (int index = 0; index < connections.size(); index++) {
            if (connections.get(index).getId() == connectionId) {
                connections.remove(index);
                break;
            }
        }
        setRemoteConnections(id, connections);
    }

    private static RemoteSubscription findById(List<RemoteSubscription> subscriptions, long id) {
        for (RemoteSubscription subscription : subscriptions) {
            if (subscription.getId() == id) {
                return subscription;
            }
        }
        return null;
    }

    private static void replace(List<RemoteSubscription> subscriptions, RemoteSubscription updated) {
        for (int index = 0; index < subscriptions.size(); index++) {
            if (subscriptions.get(index).getId() == updated.getId()) {
                subscriptions.set(index, updated);
                return;
            }
        }
    }

    private static long nextId(List<RemoteSubscription> subscriptions) {
        long max = LocalSubscription.ID;
        for (RemoteSubscription subscription : subscriptions) {
            max = Math.max(max, subscription.getId());
        }
        return max + 1;
    }

    private void persist(List<RemoteSubscription> subscriptions) {
        JSONArray array = new JSONArray();
        for (RemoteSubscription subscription : subscriptions) {
            array.put(subscription.toJson());
        }
        prefs.edit().putString(Constant.SUBSCRIPTIONS, array.toString()).apply();
    }
}
