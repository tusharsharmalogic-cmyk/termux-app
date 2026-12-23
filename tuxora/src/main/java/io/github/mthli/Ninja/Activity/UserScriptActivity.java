package io.github.mthli.Ninja.Activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import io.github.mthli.Ninja.Browser.UserScriptCore;
import io.github.mthli.Ninja.R;
import io.github.mthli.Ninja.Unit.UserScriptUnit;
import io.github.mthli.Ninja.View.NinjaToast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

public class UserScriptActivity extends Activity {
    private static final int MENU_ADD = 1;
    private static final int MENU_IMPORT = 2;
    private static final int REQUEST_IMPORT = 0x201;
    private static final int MAX_IMPORT_BYTES = 2 * 1024 * 1024;

    private ListView listView;
    private TextView emptyView;
    private List<UserScriptUnit.Script> scripts;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        setTitle(R.string.user_script_label);

        FrameLayout root = new FrameLayout(this);

        listView = new ListView(this);
        root.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        emptyView = new TextView(this);
        emptyView.setText(R.string.user_script_empty);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(24), dp(24), dp(24), dp(24));
        root.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);

        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Intent intent = new Intent(UserScriptActivity.this, UserScriptEditActivity.class);
                intent.putExtra(UserScriptEditActivity.EXTRA_ID, scripts.get(position).id);
                startActivity(intent);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        scripts = UserScriptUnit.load(this);
        listView.setAdapter(new ScriptAdapter(this, scripts));
        emptyView.setVisibility(scripts.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem add = menu.add(0, MENU_ADD, 0, R.string.user_script_add);
        add.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        MenuItem imp = menu.add(0, MENU_IMPORT, 1, R.string.user_script_import);
        imp.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home:
                finish();
                return true;
            case MENU_ADD:
                startActivity(new Intent(this, UserScriptEditActivity.class));
                return true;
            case MENU_IMPORT:
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("*/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(
                            Intent.createChooser(intent, getString(R.string.user_script_import)),
                            REQUEST_IMPORT);
                } catch (Exception e) {
                    NinjaToast.show(this, R.string.user_script_import_failed);
                }
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_IMPORT) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        Uri uri = data.getData();
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) {
                throw new Exception("no stream");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_IMPORT_BYTES) {
                    in.close();
                    throw new Exception("too big");
                }
                out.write(buf, 0, n);
            }
            in.close();

            String code = out.toString("UTF-8");
            if (code.trim().isEmpty()) {
                throw new Exception("empty");
            }

            boolean replaced = UserScriptUnit.addOrReplace(this, fileLabel(uri), code);
            NinjaToast.show(this, replaced ? R.string.user_script_updated : R.string.user_script_imported);
            refresh();
        } catch (Exception e) {
            NinjaToast.show(this, R.string.user_script_import_failed);
        }
    }

    /** "primary:Download/my.user.js" -> "my" */
    private String fileLabel(Uri uri) {
        String seg = uri.getLastPathSegment();
        if (seg == null || seg.isEmpty()) {
            return getString(R.string.user_script_untitled);
        }
        int cut = Math.max(seg.lastIndexOf('/'), seg.lastIndexOf(':'));
        if (cut >= 0) {
            seg = seg.substring(cut + 1);
        }
        if (seg.endsWith(".user.js")) {
            seg = seg.substring(0, seg.length() - 8);
        } else if (seg.endsWith(".js")) {
            seg = seg.substring(0, seg.length() - 3);
        }
        return seg.isEmpty() ? getString(R.string.user_script_untitled) : seg;
    }

    private class ScriptAdapter extends ArrayAdapter<UserScriptUnit.Script> {
        ScriptAdapter(Context context, List<UserScriptUnit.Script> items) {
            super(context, 0, items);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final UserScriptUnit.Script script = getItem(position);

            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(12), dp(8), dp(12));

            LinearLayout texts = new LinearLayout(getContext());
            texts.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(getContext());
            title.setTextSize(16);
            title.setSingleLine(true);
            title.setText(script.name == null || script.name.isEmpty()
                    ? getString(R.string.user_script_untitled) : script.name);
            texts.addView(title);

            UserScriptCore.Meta meta = UserScriptCore.parseMeta(script.code);
            StringBuilder sub = new StringBuilder();
            List<String> targets = meta.matches.isEmpty() ? meta.includes : meta.matches;
            if (targets.isEmpty()) {
                sub.append(getString(R.string.user_script_all_sites));
            } else {
                for (int i = 0; i < targets.size(); i++) {
                    if (i > 0) sub.append(", ");
                    sub.append(targets.get(i));
                }
            }
            if (UserScriptUnit.isAgentScript(script.code)) {
                sub.append("\n").append(getString(R.string.user_script_replaces_agent));
            }
            TextView subView = new TextView(getContext());
            subView.setTextSize(12);
            subView.setMaxLines(3);
            subView.setText(sub.toString());
            texts.addView(subView);

            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            CheckBox box = new CheckBox(getContext());
            box.setFocusable(false);
            box.setChecked(script.enabled);
            box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    script.enabled = isChecked;
                    UserScriptUnit.save(UserScriptActivity.this, scripts);
                }
            });
            row.addView(box, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            return row;
        }
    }
}
