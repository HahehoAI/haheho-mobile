package ai.haheho.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;
import android.os.Bundle;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.CapConfig;
import com.getcapacitor.Logger;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Shared by all apps (haheho, inpatient, onprem and jhc flavors).
 *
 * The web config (server URL, base user agent "HahehoApp/x.y", plugins) comes
 * from capacitor.config.ts via `npx cap sync` and is the same for every
 * flavor. Per-app differences are applied to it here at start-up:
 * - BuildConfig.USER_AGENT_TAG is appended after the base user agent so the
 *   server can tell the apps apart (e.g. "... HahehoApp/0.1 HahehoInpatient").
 *   The base "HahehoApp/" marker is always kept: the server detects the native
 *   app by it.
 * - The onprem app (BuildConfig.ONPREM) loads the hospital server entered on
 *   the tablet instead of server.url (see OnpremServer).
 * - An app with its own BuildConfig.START_URL (jhc) opens that page instead of
 *   server.url + appStartPath. It can carry a query (a unit's sign-in link).
 */
public class MainActivity extends BridgeActivity {

    private static final String CONFIG_FILE = "capacitor.config.json";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (!BuildConfig.USER_AGENT_TAG.isEmpty() || BuildConfig.ONPREM || !BuildConfig.START_URL.isEmpty()) {
            // Must be set before super.onCreate(), which builds the bridge.
            // null (on any error) falls back to the plain synced config.
            config = customizedConfig();
        }
        super.onCreate(savedInstanceState);
        if (BuildConfig.ONPREM && bridge != null) {
            bridge.setWebViewClient(new OnpremServer.WebViewClient(bridge, this));
        }
        createNotificationChannel();
    }

    /**
     * The channel push notifications arrive on (AndroidManifest:
     * default_notification_channel_id). HIGH importance so they pop up as a
     * banner — Firebase's built-in fallback channel only shows them in the
     * notification shade. A channel's importance is fixed once created, so
     * changing it later needs a new channel ID.
     */
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(
            getString(R.string.notification_channel_id),
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    /** The synced capacitor.config.json with this app's differences applied. */
    private CapConfig customizedConfig() {
        try {
            JSONObject json = new JSONObject(readAsset(CONFIG_FILE));
            String tag = BuildConfig.USER_AGENT_TAG;
            if (!tag.isEmpty()) {
                appendTag(json, tag);
                JSONObject android = json.optJSONObject("android");
                if (android != null && android.has("appendUserAgent")) {
                    appendTag(android, tag);
                }
            }
            if (!BuildConfig.START_URL.isEmpty()) {
                applyStartUrl(json, BuildConfig.START_URL);
            }
            if (BuildConfig.ONPREM) {
                OnpremServer.applyTo(this, json);
            }

            File dir = new File(getFilesDir(), "capacitor-config");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IllegalStateException("cannot create " + dir);
            }
            try (FileOutputStream out = new FileOutputStream(new File(dir, CONFIG_FILE))) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
            }
            return CapConfig.loadFromFile(this, dir.getAbsolutePath());
        } catch (Exception e) {
            Logger.error("Could not customize the app config; using default config", e);
            return null;
        }
    }

    /**
     * Opens `startUrl` (e.g. https://host/auth/login/?token=...) instead of
     * server.url + appStartPath. Navigation stays inside the app for that host,
     * and the offline page's "Try again" returns to the same link.
     */
    private static void applyStartUrl(JSONObject config, String startUrl) throws Exception {
        JSONObject server = config.optJSONObject("server");
        if (server == null) {
            server = new JSONObject();
            config.put("server", server);
        }
        String errorPath = server.optString("errorPath", "offline.html");
        server.put("url", startUrl);
        server.remove("appStartPath");
        server.put("errorPath", errorPath + "?server=" + android.net.Uri.encode(startUrl));
    }

    private static void appendTag(JSONObject obj, String tag) throws Exception {
        String base = obj.optString("appendUserAgent", "").trim();
        obj.put("appendUserAgent", base.isEmpty() ? tag : base + " " + tag);
    }

    private String readAsset(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            return buf.toString("UTF-8");
        }
    }
}
