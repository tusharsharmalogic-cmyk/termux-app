package io.github.mthli.Ninja.Unit;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.preference.PreferenceManager;
import io.github.mthli.Ninja.Browser.TermuxBridge;
import io.github.mthli.Ninja.Browser.UserScriptCore;
import io.github.mthli.Ninja.Browser.UserScriptHttp;
import io.github.mthli.Ninja.R;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Storage + injection glue for the "Custom JavaScript" (Tampermonkey-style) feature.
 */
public class UserScriptUnit {
    private static final String KEY_SCRIPTS = "SP_USER_SCRIPTS_9";
    private static final String AGENT_NAMESPACE = "termux-agent";

    public static class Script {
        public String id;
        public String name;
        public String code;
        public boolean enabled;
    }

    private static String gmShimCache = null;
    private static String termuxShimCache = null;
    private static String netJsCache = null;

    // ── Settings ─────────────────────────────────────────────────────────────

    public static boolean isEnabled(Context context) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        return sp.getBoolean(context.getString(R.string.sp_user_scripts_enabled), true);
    }

    // ── Storage ──────────────────────────────────────────────────────────────

    public static synchronized List<Script> load(Context context) {
        List<Script> list = new ArrayList<Script>();
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        String raw = sp.getString(KEY_SCRIPTS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Script s = new Script();
                s.id = o.optString("id", newId());
                s.name = o.optString("name", "");
                s.code = o.optString("code", "");
                s.enabled = o.optBoolean("enabled", true);
                list.add(s);
            }
        } catch (Exception e) {
            // corrupt data -> start empty instead of crashing the browser
        }
        return list;
    }

    public static synchronized void save(Context context, List<Script> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Script s : list) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("name", s.name);
                o.put("code", s.code);
                o.put("enabled", s.enabled);
                arr.put(o);
            }
        } catch (Exception e) {
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putString(KEY_SCRIPTS, arr.toString()).commit();
    }

    public static Script find(List<Script> list, String id) {
        if (id == null) {
            return null;
        }
        for (Script s : list) {
            if (id.equals(s.id)) {
                return s;
            }
        }
        return null;
    }

    public static String newId() {
        return "s" + Long.toString(System.currentTimeMillis(), 36)
                + Integer.toString(new Random().nextInt(1679616), 36);
    }

    /** Adds a script, or replaces the one with the same @name + @namespace. Returns true if replaced. */
    public static boolean addOrReplace(Context context, String fallbackName, String code) {
        List<Script> list = load(context);
        UserScriptCore.Meta meta = UserScriptCore.parseMeta(code);
        String name = meta.name.isEmpty() ? fallbackName : meta.name;

        for (Script s : list) {
            UserScriptCore.Meta old = UserScriptCore.parseMeta(s.code);
            if (!meta.name.isEmpty() && meta.name.equals(old.name) && meta.namespace.equals(old.namespace)) {
                s.name = name;
                s.code = code;
                save(context, list);
                return true;
            }
        }

        Script s = new Script();
        s.id = newId();
        s.name = name;
        s.code = code;
        s.enabled = true;
        list.add(s);
        save(context, list);
        return false;
    }

    // ── Injection ────────────────────────────────────────────────────────────

    private static String readAsset(Context context, String name) throws java.io.IOException {
        InputStream in = context.getAssets().open(name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        in.close();
        return out.toString("UTF-8");
    }

    /** JS snippets (in run order) to evaluate on {@code url}; empty if no enabled script matches. */
    public static List<String> buildInjections(Context context, String url, UserScriptHttp http) {
        List<String> out = new ArrayList<String>();
        if (url == null || !isEnabled(context)) {
            return out;
        }

        List<String> wrappers = new ArrayList<String>();
        for (Script s : load(context)) {
            if (!s.enabled) {
                continue;
            }
            UserScriptCore.Meta meta = UserScriptCore.parseMeta(s.code);
            if (UserScriptCore.matches(meta, url)) {
                try {
                    if (netJsCache == null) {
                        netJsCache = readAsset(context, "us_net.js");
                    }
                } catch (Exception e) {
                    return out;
                }
                wrappers.add(UserScriptCore.buildWrapper(s.id, meta, s.code,
                        netJsCache, http.issueToken(meta.connects)));
            }
        }
        if (wrappers.isEmpty()) {
            return out;
        }

        try {
            // The Termux bridge stays limited to the AI chat sites (TermuxBridge.ALLOWED_HOSTS):
            // a custom script on any other site never gets access to Termux.
            String host = Uri.parse(url).getHost();
            if (TermuxBridge.isAllowedHost(host)) {
                if (termuxShimCache == null) {
                    termuxShimCache = readAsset(context, "termux_shim.js");
                }
                out.add(termuxShimCache);
            }
            if (gmShimCache == null) {
                gmShimCache = readAsset(context, "gm_shim.js");
            }
            out.add(gmShimCache);
        } catch (Exception e) {
            return new ArrayList<String>();
        }

        out.addAll(wrappers);
        return out;
    }

    /**
     * A custom script with @namespace termux-agent (your own copy of the agent userscript)
     * replaces the built-in agent on that page, so the agent never runs twice.
     */
    public static boolean overridesBuiltInAgent(Context context, String url) {
        if (url == null || !isEnabled(context)) {
            return false;
        }
        for (Script s : load(context)) {
            if (!s.enabled) {
                continue;
            }
            UserScriptCore.Meta meta = UserScriptCore.parseMeta(s.code);
            if (AGENT_NAMESPACE.equalsIgnoreCase(meta.namespace) && UserScriptCore.matches(meta, url)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isAgentScript(String code) {
        return AGENT_NAMESPACE.equalsIgnoreCase(UserScriptCore.parseMeta(code).namespace);
    }
}
