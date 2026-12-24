package io.github.mthli.Ninja.Activity;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import io.github.mthli.Ninja.View.NinjaToast;

import java.io.*;

/** Built-in agent ka code badlo, bina app dobara build kiye. */
public class AgentCodeActivity extends Activity {
    public static final String FILE = "agent_override.js";
    private static final int PICK = 1;
    private EditText code;

    private static String read(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 1024 * 1024) throw new IOException("too big");
            }
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
        setTitle("Agent code");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        code = new EditText(this);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextSize(11);
        code.setGravity(Gravity.TOP | Gravity.START);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        root.addView(code, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        button(bar, "Save", new View.OnClickListener() {
            @Override
            public void onClick(View v) { save(); }
        });
        button(bar, "File se lao", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("*/*");
                startActivityForResult(Intent.createChooser(i, "Agent .js"), PICK);
            }
        });
        button(bar, "Default", new View.OnClickListener() {
            @Override
            public void onClick(View v) { confirmReset(); }
        });
        root.addView(bar);
        setContentView(root);
        load();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void button(LinearLayout bar, String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
    }

    private void load() {
        try {
            File f = new File(getFilesDir(), FILE);
            code.setText(read(f.exists() ? new FileInputStream(f) : getAssets().open("agent_userscript.js")));
        } catch (IOException e) {
            NinjaToast.show(this, "Code load nahi hua");
        }
    }

    private void save() {
        if (code.getText().toString().trim().isEmpty()) {
            NinjaToast.show(this, "Code khali hai");
            return;
        }
        try {
            FileOutputStream out = openFileOutput(FILE, MODE_PRIVATE);
            out.write(code.getText().toString().getBytes("UTF-8"));
            out.close();
            NinjaToast.show(this, "Saved. AI page reload karo");
        } catch (IOException e) {
            NinjaToast.show(this, "Save nahi hua");
        }
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setMessage("Apna code hata kar app wala default agent lagayein?")
                .setPositiveButton("Haan", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        deleteFile(FILE);
                        load();
                    }
                })
                .setNegativeButton("Nahi", null)
                .show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        try {
            code.setText(read(getContentResolver().openInputStream(data.getData())));
            NinjaToast.show(this, "File aa gayi, ab Save dabao");
        } catch (Exception e) {
            NinjaToast.show(this, "File padh nahi paye");
        }
    }
}
