package io.github.mthli.Ninja.Browser;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tampermonkey-style userscript core (no Android dependencies, so it can be unit tested on a plain JVM).
 *
 * - parseMeta():     reads the // ==UserScript== header block
 * - matches():       @match / @include / @exclude / @exclude-match against a page URL
 * - buildWrapper():  turns script code into a self-contained JS snippet for evaluateJavascript()
 */
public final class UserScriptCore {
    private UserScriptCore() {}

    public static final class Meta {
        public String name = "";
        public String namespace = "";
        public String version = "";
        public String description = "";
        public String runAt = "document-end";
        public final List<String> matches = new ArrayList<String>();
        public final List<String> includes = new ArrayList<String>();
        public final List<String> excludes = new ArrayList<String>();
        public final List<String> excludeMatches = new ArrayList<String>();
        public final List<String> grants = new ArrayList<String>();
        public final List<String> connects = new ArrayList<String>();
    }

    private static final Pattern META_LINE = Pattern.compile("^\\s*//\\s*@([^\\s]+)(?:\\s+(.*?))?\\s*$");

    // ── Header parsing ───────────────────────────────────────────────────────

    public static Meta parseMeta(String code) {
        Meta m = new Meta();
        if (code == null) {
            return m;
        }
        if (code.length() > 0 && code.charAt(0) == '\uFEFF') {
            code = code.substring(1);
        }

        String[] lines = code.split("\r?\n");
        boolean inside = false;
        for (String line : lines) {
            String t = line.trim();
            if (!inside) {
                if (t.startsWith("//") && t.contains("==UserScript==")) {
                    inside = true;
                }
                continue;
            }
            if (t.startsWith("//") && t.contains("==/UserScript==")) {
                break;
            }

            Matcher mm = META_LINE.matcher(line);
            if (!mm.matches()) {
                continue;
            }
            String key = mm.group(1).toLowerCase(Locale.US);
            String val = mm.group(2) == null ? "" : mm.group(2).trim();

            if (key.equals("name")) {
                m.name = val;
            } else if (key.equals("namespace")) {
                m.namespace = val;
            } else if (key.equals("version")) {
                m.version = val;
            } else if (key.equals("description")) {
                m.description = val;
            } else if (key.equals("run-at")) {
                m.runAt = val;
            } else if (key.equals("match")) {
                if (!val.isEmpty()) m.matches.add(val);
            } else if (key.equals("include")) {
                if (!val.isEmpty()) m.includes.add(val);
            } else if (key.equals("exclude")) {
                if (!val.isEmpty()) m.excludes.add(val);
            } else if (key.equals("exclude-match")) {
                if (!val.isEmpty()) m.excludeMatches.add(val);
            } else if (key.equals("grant")) {
                if (!val.isEmpty()) m.grants.add(val);
            } else if (key.equals("connect")) {
                if (!val.isEmpty()) m.connects.add(val);
            }
        }
        return m;
    }

    // ── URL matching ─────────────────────────────────────────────────────────

    /** Strips #fragment and makes sure a bare origin ends with "/". */
    static String normalizeUrl(String url) {
        if (url == null) {
            return "";
        }
        int hash = url.indexOf('#');
        if (hash >= 0) {
            url = url.substring(0, hash);
        }
        int schemeEnd = url.indexOf("://");
        if (schemeEnd > 0) {
            int pathStart = -1;
            for (int i = schemeEnd + 3; i < url.length(); i++) {
                char c = url.charAt(i);
                if (c == '/' || c == '?') {
                    pathStart = i;
                    break;
                }
            }
            if (pathStart < 0) {
                url = url + "/";
            } else if (url.charAt(pathStart) == '?') {
                url = url.substring(0, pathStart) + "/" + url.substring(pathStart);
            }
        }
        return url;
    }

    /** Escapes everything literally except '*', which becomes {@code star}. */
    private static String globToRegexBody(String glob, String star) {
        StringBuilder sb = new StringBuilder();
        StringBuilder lit = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (lit.length() > 0) {
                    sb.append(Pattern.quote(lit.toString()));
                    lit.setLength(0);
                }
                sb.append(star);
            } else {
                lit.append(c);
            }
        }
        if (lit.length() > 0) {
            sb.append(Pattern.quote(lit.toString()));
        }
        return sb.toString();
    }

    /** Chrome-style match pattern -> regex. Returns null if the pattern is invalid. */
    static Pattern matchPatternToRegex(String p) {
        try {
            if (p.equals("<all_urls>")) {
                return Pattern.compile("^https?://.*$", Pattern.CASE_INSENSITIVE);
            }
            int idx = p.indexOf("://");
            if (idx <= 0) {
                return null;
            }
            String scheme = p.substring(0, idx);
            String rest = p.substring(idx + 3);
            int slash = rest.indexOf('/');
            String host = slash < 0 ? rest : rest.substring(0, slash);
            String path = slash < 0 ? "/*" : rest.substring(slash);
            if (host.isEmpty()) {
                return null;
            }

            String schemeRe = scheme.equals("*") ? "https?" : globToRegexBody(scheme, ".*");
            String hostRe;
            if (host.equals("*")) {
                hostRe = "[^/:?]+";
            } else if (host.startsWith("*.")) {
                hostRe = "(?:[^/:?]+\\.)?" + globToRegexBody(host.substring(2), "[^/:?]*");
            } else {
                hostRe = globToRegexBody(host, "[^/:?]*");
            }
            String pathRe = globToRegexBody(path, ".*");

            return Pattern.compile("^" + schemeRe + "://" + hostRe + "(?::\\d+)?" + pathRe + "$",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        } catch (Exception e) {
            return null;
        }
    }

    /** @include / @exclude glob (or /regex/) -> regex. Returns null if invalid. */
    static Pattern globToRegex(String g) {
        try {
            if (g.length() > 2 && g.startsWith("/") && g.endsWith("/")) {
                return Pattern.compile(g.substring(1, g.length() - 1), Pattern.CASE_INSENSITIVE);
            }
            return Pattern.compile("^" + globToRegexBody(g, ".*") + "$",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean anyMatch(List<String> patterns, boolean matchSyntax, String url) {
        for (String p : patterns) {
            Pattern re = matchSyntax ? matchPatternToRegex(p) : globToRegex(p);
            if (re != null && re.matcher(url).matches()) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the script should run on {@code rawUrl}.
     * A script with no @match/@include runs on every http(s) page.
     */
    public static boolean matches(Meta m, String rawUrl) {
        if (rawUrl == null) {
            return false;
        }
        String lower = rawUrl.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        String url = normalizeUrl(rawUrl);

        boolean included;
        if (m.matches.isEmpty() && m.includes.isEmpty()) {
            included = true;
        } else {
            included = anyMatch(m.matches, true, url) || anyMatch(m.includes, false, url);
        }
        if (!included) {
            return false;
        }
        if (anyMatch(m.excludeMatches, true, url) || anyMatch(m.excludes, false, url)) {
            return false;
        }
        return true;
    }

    // ── JS generation ────────────────────────────────────────────────────────

    /** Returns s as a quoted JS/JSON string literal. */
    public static String jsString(String s) {
        if (s == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\u2028': sb.append("\\u2028"); break;
                case '\u2029': sb.append("\\u2029"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String jsArray(List<String> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(jsString(list.get(i)));
        }
        return sb.append(']').toString();
    }

    private static String infoJson(Meta m) {
        return "{\"script\":{"
                + "\"name\":" + jsString(m.name)
                + ",\"namespace\":" + jsString(m.namespace)
                + ",\"version\":" + jsString(m.version)
                + ",\"description\":" + jsString(m.description)
                + ",\"runAt\":" + jsString(m.runAt)
                + ",\"matches\":" + jsArray(m.matches)
                + ",\"includes\":" + jsArray(m.includes)
                + ",\"excludes\":" + jsArray(m.excludes)
                + ",\"grants\":" + jsArray(m.grants)
                + ",\"connects\":" + jsArray(m.connects)
                + "},\"scriptHandler\":\"TUXORA\",\"version\":\"1.0\"}";
    }

    /**
     * Wraps a script so that it runs once per document with the GM_* API and
     * unsafeWindow passed in as function parameters. Needs gm_shim.js (window.__tmGM) loaded first.
     * The code is placed inline (no eval/new Function) so strict page CSPs cannot block it.
     */
    public static String buildWrapper(String id, Meta m, String code) {
        return buildWrapper(id, m, code, null, null);
    }

    /** With netJs + token the script's requests go through the native bridge (UserScriptHttp). */
    public static String buildWrapper(String id, Meta m, String code, String netJs, String token) {
        String body = code == null ? "" : code;
        if (netJs != null && token != null) {
            // NET stays inside this closure so the page cannot read the token from a global.
            // Inner function: the script may declare its own "fetch" without a SyntaxError.
            body = "var NET=(" + netJs + ")(" + jsString(token) + ");\n"
                    + "GM.xmlHttpRequest=NET.gmXhr;\n"
                    + "(function(GM_xmlhttpRequest,fetch){\n"
                    + "(function(){\n" + body + "\n}).call(window);\n"
                    + "})(NET.xhr,NET.fetchFor(" + jsArray(m.connects) + "));";
        }
        String displayName = (m.name == null || m.name.isEmpty()) ? "userscript" : m.name;
        return "(function(){\n"
                + "try{\n"
                + "var G=window.__tmGM; if(!G){return;}\n"
                + "var K=\"__tm_ran_\"+" + jsString(id) + "; if(window[K]){return;} window[K]=true;\n"
                + "G.run(" + infoJson(m) + ", function(unsafeWindow,GM_info,GM_getValue,GM_setValue,GM_deleteValue,"
                + "GM_listValues,GM_addStyle,GM_log,GM_registerMenuCommand,GM_setClipboard,GM_openInTab,"
                + "GM_xmlhttpRequest,GM){\n"
                + body + "\n"
                + "});\n"
                + "}catch(e){ try{console.error(\"[UserScript] \"+" + jsString(displayName) + "+\":\", e);}catch(_){} }\n"
                + "})();";
    }
}
