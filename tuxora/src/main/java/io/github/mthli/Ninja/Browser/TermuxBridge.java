package io.github.mthli.Ninja.Browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;
import android.webkit.JavascriptInterface;

import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import io.github.mthli.Ninja.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.json.JSONObject;

/**
 * JS bridge: lets the AI chat pages (userscript) run Termux actions
 * without a Flask server.
 *
 * browser JS -> TermuxBridge.request() -> child process (app ke andar hi)
 *            -> python agent_cli.py -> agent.py (in-process)
 *            -> result files in SHARED_DIR -> browser JS reads them back.
 */
public class TermuxBridge {
    public static final String JS_NAME = "TermuxBridge";

    // Folder shared between Ninja and Termux (needs termux-setup-storage).
    private static final String SHARED_DIR = "/sdcard/.termux_agent";
    private static final String USER_CLI   = "/sdcard/Ai_Agent/agent_cli.py";
    private static final String TERMUX_PREFIX = "/data/data/com.termux/files/usr";
    private static final String TERMUX_HOME = "/data/data/com.termux/files/home";

    // Only these sites may use the bridge (a random website must NEVER reach Termux).
    private static final String[] ALLOWED_HOSTS = {
            "claude.ai", "chatgpt.com", "gemini.google.com", "chat.deepseek.com"
    };

    private static final Set<String> ENDPOINTS = new HashSet<String>(Arrays.asList(
            "run", "status", "read", "write", "edit", "append", "delete", "move",
            "copy", "list", "mkdir", "info", "find", "grep", "head", "tail", "pdf"
    ));

    private static final Pattern ID_RE  = Pattern.compile("^[A-Za-z0-9_-]{1,40}$");
    private static final Pattern RES_RE = Pattern.compile("^res_[A-Za-z0-9_-]{1,40}\\.json$");

    private final Context context;
    private volatile String currentHost = "";

    public TermuxBridge(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Called by the WebViewClient on every navigation (UI thread). */
    public void setCurrentHost(String host) {
        this.currentHost = host == null ? "" : host.toLowerCase();
    }

    public static boolean isAllowedHost(String host) {
        if (host == null) return false;
        host = host.toLowerCase();
        for (String h : ALLOWED_HOSTS) {
            if (host.equals(h)) return true;
        }
        return false;
    }

    private boolean allowed() {
        return isAllowedHost(currentHost);
    }

    private File sharedFile(String name) {
        File dir = new File(SHARED_DIR);
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, name);
    }

    @JavascriptInterface
    public boolean isAvailable() {
        return allowed();
    }

    /**
     * True jab user ne 3-dot menu se "Pause agent" kiya ho.
     * Userscript ise har action se pehle check karta hai.
     */
    /** True jab ye tab split screen ke agent wale (upar) half me nahi hai. */
    public volatile boolean blocked = false;

    @JavascriptInterface
    public boolean isAgentPaused() {
        if (!allowed()) return false;
        try {
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
            return blocked || context.getSharedPreferences("site_settings", Context.MODE_PRIVATE)
                    .getBoolean(currentHost + "|agentPaused", false);
        } catch (Exception e) {
            return false;
        }
    }

    /** Clears the live-run files before a new /run so stale results are never read. */
    @JavascriptInterface
    public void reset() {
        if (!allowed() || blocked) return;
        String[] names = {"run.meta", "run.out", "run.input", "run.kill"};
        for (String n : names) {
            sharedFile(n).delete();
        }
    }

    /** Writes req_<id>.json and asks Termux to run agent_cli.py. Returns "ok" or "error: ...". */
    @JavascriptInterface
    public String request(String endpoint, String payloadJson, String id) {
        if (!allowed()) return "error: host not allowed";
        if (blocked) return "error: split screen me agent sirf upar wale half me chalta hai";
        if (endpoint == null || !ENDPOINTS.contains(endpoint)) return "error: bad endpoint";
        if (id == null || !ID_RE.matcher(id).matches()) return "error: bad id";

        try {
            sharedFile("res_" + id + ".json").delete();
            FileOutputStream fos = new FileOutputStream(sharedFile("req_" + id + ".json"));
            fos.write((payloadJson == null ? "{}" : payloadJson).getBytes("UTF-8"));
            fos.close();
        } catch (Exception e) {
            return "error: cannot write shared dir (" + e.getMessage() + "). Ninja ko storage permission do.";
        }

        try {
            startAgent(endpoint, id);
            return "ok";
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
    }

    /** Runs agent_cli.py directly as a child of this app (no RUN_COMMAND intent). */
    private void startAgent(String endpoint, final String id) throws Exception {
        File python = new File(TERMUX_PREFIX, "bin/python");
        if (!python.exists()) throw new Exception("Python nahi mila. Termux me chalao: pkg install python && pip install flask");

        // User ki apni copy ho to wahi chalegi, warna APK wali
        File cli = new File(USER_CLI);
        if (!cli.exists()) cli = new File(installBundledAgent(), "agent_cli.py");

        ProcessBuilder pb = new ProcessBuilder(python.getPath(), cli.getPath(), endpoint, id);
        Map<String, String> env = pb.environment();
        env.putAll(new TermuxShellEnvironment().getEnvironment(context, false));
        File exec = new File(TERMUX_PREFIX, "lib/libtermux-exec.so");
        if (exec.exists()) env.put("LD_PRELOAD", exec.getPath());
        pb.directory(new File(TERMUX_HOME));
        pb.redirectErrorStream(true);
        final Process process = pb.start();

        // Output padhte rehna zaroori hai; crash ho to error browser tak pahunchao
        new Thread(() -> {
            String tail = "";
            try (InputStream in = process.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    tail += new String(buf, 0, n, "UTF-8");
                    if (tail.length() > 2000) tail = tail.substring(tail.length() - 2000);
                }
                File res = sharedFile("res_" + id + ".json");
                if (process.waitFor() != 0 && !res.exists()) {
                    String json = new JSONObject().put("status", "error").put("output", "agent crash: " + tail).toString();
                    try (FileOutputStream out = new FileOutputStream(res)) {
                        out.write(json.getBytes("UTF-8"));
                    }
                }
            } catch (Exception e) {
                Log.e("TermuxBridge", "agent failed", e);
            }
        }).start();
    }

    /** assets/agent -> ~/.tuxora/agent, har APK update par dobara copy. */
    private synchronized File installBundledAgent() throws Exception {
        File dir = new File(TERMUX_HOME, ".tuxora/agent");
        long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
        File marker = new File(dir, ".v" + updated);
        if (marker.exists()) return dir;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("agent folder nahi ban paya");
        for (String name : new String[]{"agent.py", "agent_cli.py", "pdf_engine.py"}) {
            try (InputStream in = context.getAssets().open("agent/" + name);
                 FileOutputStream out = new FileOutputStream(new File(dir, name))) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
        }
        marker.createNewFile();
        return dir;
    }

    /** Reads a small result file (res_<id>.json or run.meta). Returns "" if missing. */
    @JavascriptInterface
    public String readText(String name) {
        if (!allowed()) return "";
        if (name == null || !(RES_RE.matcher(name).matches() || name.equals("run.meta"))) return "";
        File f = sharedFile(name);
        if (!f.exists()) return "";
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            byte[] buf = new byte[(int) raf.length()];
            raf.readFully(buf);
            raf.close();
            return new String(buf, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** Deletes a consumed result file. */
    @JavascriptInterface
    public void consume(String name) {
        if (!allowed()) return;
        if (name != null && RES_RE.matcher(name).matches()) {
            sharedFile(name).delete();
        }
    }

    /** Reads [offset, offset+length) bytes of run.out (live command output). */
    @JavascriptInterface
    public String readRange(long offset, long length) {
        if (!allowed()) return "";
        File f = sharedFile("run.out");
        if (!f.exists() || length <= 0 || offset < 0) return "";
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            long avail = raf.length() - offset;
            if (avail <= 0) { raf.close(); return ""; }
            int n = (int) Math.min(length, avail);
            byte[] buf = new byte[n];
            raf.seek(offset);
            raf.readFully(buf);
            raf.close();
            return new String(buf, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** Sends input / kill to the running command: name = run.input | run.kill. */
    @JavascriptInterface
    public String control(String name, String value) {
        if (!allowed()) return "error: host not allowed";
        if (!"run.input".equals(name) && !"run.kill".equals(name)) return "error: bad name";
        try {
            FileOutputStream fos = new FileOutputStream(sharedFile(name));
            fos.write((value == null ? "" : value).getBytes("UTF-8"));
            fos.close();
            return "ok";
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
    }
}