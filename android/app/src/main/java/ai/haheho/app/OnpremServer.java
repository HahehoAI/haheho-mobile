package ai.haheho.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.net.http.SslCertificate;
import android.net.http.SslError;
import android.os.Bundle;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeWebViewClient;
import com.getcapacitor.Logger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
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
 *
 * Server certificate: the on-prem bundle makes its own (self-signed) one, which
 * Android doesn't trust. Instead of installing it on every tablet (that needs a
 * screen-lock PIN), the app reads the server's certificate when the address is
 * entered and remembers its SHA-256 fingerprint ("pin"). From then on it accepts
 * that exact certificate from that exact address, and nothing else. A
 * certificate Android already trusts (public or hospital CA) just works as before.
 * If the server's certificate is replaced, the app shows the offline page and
 * "change server address" + connect pins the new one.
 */
final class OnpremServer {

    private static final String PREFS = "haheho_onprem";
    private static final String KEY_SERVER = "server_url";
    private static final String KEY_LAST = "last_server_url";
    private static final String KEY_PIN = "server_cert_sha256";
    private static final String KEY_PIN_FOR = "server_cert_for";
    private static final int CONNECT_TIMEOUT_MS = 8000;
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

    /** The pinned certificate fingerprint for this server origin, or null. */
    static String pinFor(Context context, String origin) {
        SharedPreferences p = prefs(context);
        return origin != null && origin.equals(p.getString(KEY_PIN_FOR, null)) ? p.getString(KEY_PIN, null) : null;
    }

    private static void savePin(Context context, String origin, String pin) {
        prefs(context).edit().putString(KEY_PIN, pin).putString(KEY_PIN_FOR, origin).apply();
    }

    /**
     * SHA-256 of the certificate the server at `origin` presents, read over a
     * plain TLS handshake. Blocking (network): call off the main thread. Throws
     * if the server can't be reached.
     *
     * The trust manager accepts anything on purpose: this only READS the
     * certificate. Whether to trust it is decided by the person setting up the
     * tablet, who typed this address; afterwards only this exact certificate is
     * accepted (onReceivedSslError).
     */
    static String fetchCertFingerprint(String origin) throws Exception {
        Uri uri = Uri.parse(origin);
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[] { new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) {}
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {}
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        } }, null);
        Socket plain = new Socket();
        try {
            plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            plain.setSoTimeout(CONNECT_TIMEOUT_MS);
            try (SSLSocket tls = (SSLSocket) ctx.getSocketFactory().createSocket(plain, host, port, true)) {
                tls.startHandshake();
                Certificate[] chain = tls.getSession().getPeerCertificates();
                return sha256(chain[0].getEncoded());
            }
        } finally {
            plain.close();
        }
    }

    /** SHA-256 of a certificate the WebView was shown, or null if it can't be read. */
    static String fingerprint(SslCertificate certificate) {
        if (certificate == null) return null;
        try {
            Bundle state = SslCertificate.saveState(certificate);
            byte[] der = state == null ? null : state.getByteArray("x509-certificate");
            return der == null ? null : sha256(der);
        } catch (Exception e) {
            return null;
        }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) hex.append(String.format("%02x", b));
        return hex.toString();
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
     * Handles https://localhost/_onprem/connect?url=..., /_onprem/set?url=... and
     * /_onprem/reset, which only the app's own local pages (setup + offline) may
     * trigger, and accepts the pinned certificate of the saved server.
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

            String action = path.substring(ACTION_PREFIX.length());
            if ("connect".equals(action)) {
                connect(view, normalize(url.getQueryParameter("url")));
                return true;
            }

            SharedPreferences.Editor edit = prefs(activity).edit();
            String saved = saved(activity);
            switch (action) {
                case "set": {
                    // "Save anyway" (server down at setup): no pin yet; the first
                    // certificate this address shows is pinned (onReceivedSslError).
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

        /**
         * Setup page's "connect": reads the server's certificate in the background,
         * then saves address + pin and reloads into the server, or reopens the
         * setup page with ?failed=<address> if the server can't be reached.
         */
        private void connect(WebView view, String server) {
            if (server == null) {
                Logger.warn("Ignoring invalid server address");
                return;
            }
            new Thread(() -> {
                String pin = null;
                try {
                    pin = fetchCertFingerprint(server);
                } catch (Exception e) {
                    Logger.warn("Can't reach " + server + ": " + e);
                }
                final String found = pin;
                activity.runOnUiThread(() -> {
                    if (found == null) {
                        String last = prefs(activity).getString(KEY_LAST, null);
                        view.loadUrl("https://" + bridge.getHost() + SETUP_PAGE + "?failed=" + Uri.encode(server)
                            + (last != null ? "&last=" + Uri.encode(last) : ""));
                        return;
                    }
                    prefs(activity).edit().putString(KEY_SERVER, server).putString(KEY_LAST, server).apply();
                    savePin(activity, server, found);
                    activity.recreate();
                });
            }, "onprem-connect").start();
        }

        /**
         * The saved server's certificate isn't trusted by Android (self-signed):
         * accept it if it is exactly the pinned one. Anything else is refused as
         * usual, and a changed certificate on the saved server shows the offline
         * page (from there: change server address → connect pins the new one).
         */
        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            String server = saved(activity);
            String origin = normalize(error.getUrl());
            String shown = fingerprint(error.getCertificate());
            if (server == null || !server.equals(origin) || shown == null) {
                handler.cancel();
                return;
            }
            String pin = pinFor(activity, server);
            if (pin == null) {
                // Saved with "save anyway": trust the first certificate it shows.
                savePin(activity, server, shown);
                pin = shown;
            }
            if (pin.equals(shown)) {
                handler.proceed();
                return;
            }
            Logger.warn("The certificate of " + server + " changed; refusing it");
            handler.cancel();
            String errorUrl = bridge.getErrorUrl();
            String current = view.getUrl();
            if (errorUrl != null && (current == null || !isLocal(Uri.parse(current)))) {
                view.post(() -> view.loadUrl(errorUrl));
            }
        }

        private boolean isLocal(Uri uri) {
            return "https".equals(uri.getScheme()) && bridge.getHost().equalsIgnoreCase(uri.getHost());
        }
    }
}
