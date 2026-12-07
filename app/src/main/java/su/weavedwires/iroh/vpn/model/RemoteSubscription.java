package su.weavedwires.iroh.vpn.model;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

public class RemoteSubscription extends Subscription {
    private static final String TAG = "RemoteSubscription";
    private static final String KEY_ID = "id";
    private static final String KEY_URL = "url";
    private static final String KEY_SOURCE_NAME = "sourceName";
    private static final String KEY_CUSTOM_NAME = "customName";
    private static final String KEY_UPDATED_AT = "updatedAt";
    private static final String KEY_CONNECTIONS = "connections";

    private final URL url;
    private final String sourceName;
    private final String customName;
    private final long updatedAt;

    public RemoteSubscription(long id, URL url, String sourceName, String customName, long updatedAt,
                              List<Connection> connections) {
        super(id, connections);
        this.url = url;
        this.sourceName = sourceName;
        this.customName = customName;
        this.updatedAt = updatedAt;
    }

    public static RemoteSubscription create(long id, URL url, String sourceName, List<Connection> connections) {
        return new RemoteSubscription(id, url, sourceName, null, System.currentTimeMillis(), connections);
    }

    public URL getUrl() {
        return url;
    }

    public String getSourceName() {
        return sourceName;
    }

    public String getCustomName() {
        return customName;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public boolean hasSameUrl(URL other) {
        return other != null && url.toExternalForm().equals(other.toExternalForm());
    }

    @Override
    public String getName() {
        if (hasCustomName()) {
            return customName;
        }
        if (sourceName != null && !sourceName.trim().isEmpty()) {
            return sourceName;
        }
        return "Подписка #" + getId();
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    private boolean hasCustomName() {
        return customName != null && !customName.trim().isEmpty();
    }

    public RemoteSubscription withCustomName(String name) {
        return new RemoteSubscription(getId(), url, sourceName, name, updatedAt, getConnections());
    }

    public RemoteSubscription withContent(String newSourceName, List<Connection> connections, long newUpdatedAt) {
        return new RemoteSubscription(getId(), url, newSourceName, customName, newUpdatedAt, connections);
    }

    public JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put(KEY_ID, getId());
            object.put(KEY_URL, url.toExternalForm());
            object.put(KEY_SOURCE_NAME, sourceName);
            if (customName != null) {
                object.put(KEY_CUSTOM_NAME, customName);
            }
            object.put(KEY_UPDATED_AT, updatedAt);
            JSONArray array = new JSONArray();
            for (Connection connection : getConnections()) {
                array.put(connection.toJson());
            }
            object.put(KEY_CONNECTIONS, array);
        } catch (JSONException e) {
            Log.w(TAG, "Can`t encode subscription");
        }
        return object;
    }

    public static RemoteSubscription fromJson(JSONObject object) throws JSONException {
        URL url;
        try {
            url = new URL(object.getString(KEY_URL));
        } catch (MalformedURLException e) {
            throw new JSONException("invalid subscription url");
        }

        JSONArray array = object.optJSONArray(KEY_CONNECTIONS);
        List<Connection> connections = new ArrayList<>();
        if (array != null) {
            for (int index = 0; index < array.length(); index++) {
                JSONObject item = array.optJSONObject(index);
                if (item != null) {
                    connections.add(Connection.fromJson(item));
                }
            }
        }

        String customName = object.isNull(KEY_CUSTOM_NAME) ? null : object.optString(KEY_CUSTOM_NAME, null);
        return new RemoteSubscription(
                object.optLong(KEY_ID),
                url,
                object.optString(KEY_SOURCE_NAME),
                customName,
                object.optLong(KEY_UPDATED_AT),
                connections);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof RemoteSubscription)) {
            return false;
        }
        return getId() == ((RemoteSubscription) other).getId();
    }

    @Override
    public int hashCode() {
        long id = getId();
        return (int) (id ^ (id >>> 32));
    }
}
