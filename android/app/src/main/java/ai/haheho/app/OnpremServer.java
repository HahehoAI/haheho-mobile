package ai.haheho.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeWebViewClient;
import com.getcapacitor.Logger;
import org.json.JSONObject;

/**
 * On-prem app only (BuildConfig.ONPREM): the hospital server's address is not
 * known when the APK is built, so it is entered on the tablet at first launch
 * and remembered.
 *
 * - No address saved: the app opens the local setup page (www/onprem-setup.html).
 * - Address saved: the app opens https://&lt;address&gt;/auth/login/ like the store
 *   apps open dev.haheho.ai, and the offline page gets the address too.
 *
 * The local pages talk to the app by navigating to https://localhost/_onprem/...
 * (handled in {@link WebViewClient}). That works on the offline page as well,
 * where Capacitor's JS bridge isn't available.
 */
final class OnpremServer {

    private static final String PREFS = "haheho_onprem";
    private static final String KEY_SERVER = "server_url";
    private static final String KEY_LAST = "last_server_url";
    private static final String SETUP_PAGE = "/onprem-setup.html";
    private static final String ACTION_PREFIX = "/_onprem/";

    private OnpremServer() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The saved server origin (e.g. "https://10.0.0.5"), or null before setup. */
    static String saved(Context context) {
        return prefs(context).getString(KEY_SERVER, null);
    }

    /**
     * Points the synced Capacitor config at the saved server, or at the local
     * setup page when there is none yet. Keeps server.appStartPath / errorPath
     * from capacitor.config.ts.
     */
    static void applyTo(Context context, JSONObject config) throws Exception {
        JSONObject server = config.optJSONObject("server");
        if (server == null) {
            server = new JSONObject();
            config.put("server", server);
        }
        String errorPath = server.optString("errorPath", "offline.html");
        String startPath = server.optString("appStartPath", "/");
        String url = saved(context);

        if (url != null) {
            server.put("url", url);
            // The offline page's "Try again" target is normally written into it
            // at `npx cap sync`; here it's only known at runtime, so pass it in.
            server.put("errorPath", errorPath + "?onprem=1&server=" + Uri.encode(url + startPath));
        } else {
            // No server.url: Capacitor serves www/ itself at https://localhost.
            server.remove("url");
            String last = prefs(context).getString(KEY_LAST, null);
            server.put("appStartPath", SETUP_PAGE + (last != null ? "?last=" + Uri.encode(last) : ""));
        }
    }

    /**
     * "https://host[:port]" from what was typed, or null if it isn't a usable
     * https address. The setup page normalizes too; this is the final check.
     */
    static String normalize(String input) {
        if (input == null) return null;
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (!s.contains("://")) s = "https://" + s;
        Uri uri = Uri.parse(s);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || host.isEmpty()) return null;
        String origin = "https://" + uri.getEncodedAuthority();
        // No user info ("user@host"): the address is only ever host[:port].
        return uri.getEncodedUserInfo() == null ? origin : null;
    }

    /**
     * Handles https://localhost/_onprem/set?url=... and /_onprem/reset, which
     * only the app's own local pages (setup + offline) may trigger.
     */
    static final class WebViewClient extends BridgeWebViewClient {

        private final Bridge bridge;
        private final Activity activity;

        WebViewClient(Bridge bridge, Activity activity) {
            super(bridge);
            this.bridge = bridge;
            this.activity = activity;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            String path = url.getPath();
            if (!isLocal(url) || path == null || !path.startsWith(ACTION_PREFIX)) {
                return super.shouldOverrideUrlLoading(view, request);
            }
            String current = view.getUrl();
            if (current == null || !isLocal(Uri.parse(current))) {
                Logger.warn("Ignoring " + path + " from a non-local page");
                return true;
            }

            SharedPreferences.Editor edit = prefs(activity).edit();
            String saved = saved(activity);
            switch (path.substring(ACTION_PREFIX.length())) {
                case "set": {
                    String server = normalize(url.getQueryParameter("url"));
                    if (server == null) {
                        Logger.warn("Ignoring invalid server address");
                        return true;
                    }
                    edit.putString(KEY_SERVER, server).putString(KEY_LAST, server);
                    break;
                }
                case "reset":
                    // Keep it as "last" so the setup page can offer to go back.
                    if (saved != null) edit.putString(KEY_LAST, saved);
                    edit.remove(KEY_SERVER);
                    break;
                default:
                    return true;
            }
            edit.apply();
            // Rebuild the screen so the bridge starts with the new config.
            view.post(activity::recreate);
            return true;
        }

        private boolean isLocal(Uri uri) {
            return "https".equals(uri.getScheme()) && bridge.getHost().equalsIgnoreCase(uri.getHost());
        }
    }
}
