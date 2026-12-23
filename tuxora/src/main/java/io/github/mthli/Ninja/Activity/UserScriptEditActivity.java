package io.github.mthli.Ninja.Activity;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import io.github.mthli.Ninja.Browser.UserScriptCore;
import io.github.mthli.Ninja.R;
import io.github.mthli.Ninja.Unit.UserScriptUnit;
import io.github.mthli.Ninja.View.NinjaToast;

import java.util.List;

public class UserScriptEditActivity extends Activity {
    public static final String EXTRA_ID = "id";

    private static final String TEMPLATE =
            "// ==UserScript==\n"
            + "// @name         My script\n"
            + "// @match        *://*/*\n"
            + "// @grant        none\n"
            + "// ==/UserScript==\n"
            + "\n"
            + "(function() {\n"
            + "    'use strict';\n"
            + "\n"
            + "})();\n";

    private EditText nameEdit;
    private EditText codeEdit;
    private String scriptId;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        setTitle(R.string.user_script_label);

        scriptId = getIntent().getStringExtra(EXTRA_ID);
        UserScriptUnit.Script existing = UserScriptUnit.find(UserScriptUnit.load(this), scriptId);
        final boolean isNew = existing == null;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));

        nameEdit = new EditText(this);
        nameEdit.setHint(R.string.user_script_name_hint);
        nameEdit.setSingleLine(true);
        nameEdit.setText(isNew ? "" : existing.name);
        root.addView(nameEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        codeEdit = new EditText(this);
        codeEdit.setTypeface(Typeface.MONOSPACE);
        codeEdit.setTextSize(12);
        codeEdit.setGravity(Gravity.TOP | Gravity.START);
        codeEdit.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        codeEdit.setText(isNew ? TEMPLATE : existing.code);
        root.addView(codeEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);

        if (!isNew) {
            Button delete = new Button(this);
            delete.setText(R.string.user_script_delete);
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDelete();
                }
            });
            buttons.addView(delete, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        Button save = new Button(this);
        save.setText(R.string.user_script_save);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
            }
        });
        buttons.addView(save, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(buttons, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    private void save() {
        String code = codeEdit.getText().toString();
        if (code.trim().isEmpty()) {
            NinjaToast.show(this, R.string.user_script_code_empty);
            return;
        }

        UserScriptCore.Meta meta = UserScriptCore.parseMeta(code);
        String name = nameEdit.getText().toString().trim();
        if (name.isEmpty()) {
            name = meta.name.isEmpty() ? getString(R.string.user_script_untitled) : meta.name;
        }

        List<UserScriptUnit.Script> list = UserScriptUnit.load(this);
        UserScriptUnit.Script script = UserScriptUnit.find(list, scriptId);
        if (script == null) {
            script = new UserScriptUnit.Script();
            script.id = UserScriptUnit.newId();
            script.enabled = true;
            list.add(script);
        }
        script.name = name;
        script.code = code;
        UserScriptUnit.save(this, list);

        NinjaToast.show(this, R.string.user_script_saved);
        finish();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setMessage(R.string.user_script_delete_confirm)
                .setPositiveButton(R.string.dialog_button_positive, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        List<UserScriptUnit.Script> list = UserScriptUnit.load(UserScriptEditActivity.this);
                        UserScriptUnit.Script script = UserScriptUnit.find(list, scriptId);
                        if (script != null) {
                            list.remove(script);
                            UserScriptUnit.save(UserScriptEditActivity.this, list);
                        }
                        NinjaToast.show(UserScriptEditActivity.this, R.string.user_script_deleted);
                        finish();
                    }
                })
                .setNegativeButton(R.string.dialog_button_negative, null)
                .show();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
        }
        return true;
    }
}
