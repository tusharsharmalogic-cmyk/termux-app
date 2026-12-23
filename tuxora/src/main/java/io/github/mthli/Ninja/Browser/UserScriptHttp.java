package io.github.mthli.Ninja.Browser;

import android.os.Build;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Native HTTP for userscripts (no CORS / page CSP / mixed-content limits).
 * Only injected scripts hold a token. localhost is always allowed, other hosts need @connect.
 */
public class UserScriptHttp {
    public static final String JS_NAME = "NinjaHttp";
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final Pattern CB_RE = Pattern.compile("^__usnet_[a-z0-9]{1,40}$");
    private static final ExecutorService POOL = Executors.newCachedThreadPool();

    private final WebView webView;
    private final Map<String, List<String>> tokens = new ConcurrentHashMap<String, List<String>>();

    public UserScriptHttp(WebView webView) {
        this.webView = webView;
    }

    /** New page: old tokens stop working. */
    public void revokeAll() {
        tokens.clear();
    }

    public String issueToken(List<String> connects) {
        String token = UUID.randomUUID().toString();
        tokens.put(token, new ArrayList<String>(connects));
        return token;
    }

    private static boolean hostAllowed(String host, List<String> connects) {
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);
        if (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]")) return true;
        for (String c : connects) {
            c = c.toLowerCase(Locale.US);
            if (c.equals("*") || host.equals(c) || host.endsWith("." + c)) return true;
        }
        return false;
    }

    @JavascriptInterface
    public boolean request(String token, final String json) {
        final List<String> connects = token == null ? null : tokens.get(token);
        if (connects == null) return false;
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                perform(connects, json);
            }
        });
        return true;
    }

    private void perform(List<String> connects, String json) {
        JSONObject res = new JSONObject();
        String cb = "";
        HttpURLConnection c = null;
        try {
            JSONObject req = new JSONObject(json);
            cb = req.getString("cb");
            res.put("id", req.getString("id"));

            URL url = new URL(req.getString("url"));
            String method = req.optString("method", "GET").toUpperCase(Locale.US);
            String data = req.isNull("data") ? null : req.getString("data");
            boolean anonymous = req.optBoolean("anonymous", false);
            JSONObject headers = req.optJSONObject("headers");
            int timeout = req.optInt("timeout", 0);

            for (int redirects = 0; ; redirects++) {
                String scheme = url.getProtocol();
                if (!scheme.equals("http") && !scheme.equals("https")) {
                    throw new Exception("sirf http/https allowed hai");
                }
                if (!hostAllowed(url.getHost(), connects)) {
                    throw new Exception("script me '// @connect " + url.getHost() + "' add karo");
                }
                c = (HttpURLConnection) url.openConnection();
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod(method);
                c.setConnectTimeout(timeout > 0 ? timeout : 15000);
                c.setReadTimeout(timeout > 0 ? timeout : 300000);

                if (!anonymous) {
                    String cookie = CookieManager.getInstance().getCookie(url.toString());
                    if (cookie != null) c.setRequestProperty("Cookie", cookie);
                }
                if (headers != null) {
                    for (Iterator<?> it = headers.keys(); it.hasNext(); ) {
                        String k = (String) it.next();
                        c.setRequestProperty(k, headers.getString(k));
                    }
                }
                if (data != null && !method.equals("GET") && !method.equals("HEAD")) {
                    c.setDoOutput(true);
                    OutputStream out = c.getOutputStream();
                    out.write(data.getBytes("UTF-8"));
                    out.close();
                }

                int status = c.getResponseCode();
                String location = c.getHeaderField("Location");
                if (status >= 300 && status < 400 && status != 304 && location != null && redirects < 5) {
                    URL next = new URL(url, location);
                    if (status == 301 || status == 302 || status == 303) {
                        method = "GET";
                        data = null;
                    }
                    if (!next.getHost().equalsIgnoreCase(url.getHost())) headers = null;
                    url = next;
                    c.disconnect();
                    continue;
                }

                StringBuilder head = new StringBuilder();
                for (int i = 1; c.getHeaderFieldKey(i) != null; i++) {
                    head.append(c.getHeaderFieldKey(i).toLowerCase(Locale.US))
                            .append(": ").append(c.getHeaderField(i)).append("\r\n");
                }

                InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                if (in != null) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        body.write(buf, 0, n);
                        if (body.size() > MAX_BYTES) throw new Exception("response 10MB se bada hai");
                    }
                    in.close();
                }

                res.put("status", status);
                res.put("statusText", c.getResponseMessage() == null ? "" : c.getResponseMessage());
                res.put("headers", head.toString());
                res.put("finalUrl", url.toString());
                if (req.optBoolean("binary", false)) {
                    res.put("base64", Base64.encodeToString(body.toByteArray(), Base64.NO_WRAP));
                } else {
                    res.put("text", body.toString("UTF-8"));
                }
                break;
            }
        } catch (Exception e) {
            try {
                res.put("error", String.valueOf(e.getMessage()));
                res.put("timedOut", e instanceof java.net.SocketTimeoutException);
            } catch (Exception ignored) {}
        } finally {
            if (c != null) c.disconnect();
        }
        deliver(cb, res);
    }

    private void deliver(String cb, JSONObject res) {
        if (!CB_RE.matcher(cb).matches() || Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) return;
        final String js = "window['" + cb + "'] && window['" + cb + "']("
                + res.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + ");";
        webView.post(new Runnable() {
            @Override
            public void run() {
                webView.evaluateJavascript(js, null);
            }
        });
    }
}
