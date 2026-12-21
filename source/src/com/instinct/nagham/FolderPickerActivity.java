package com.instinct.nagham;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class FolderPickerActivity extends Activity {

    private FolderTree tree;
    private String dir;
    private Set<String> sel;
    private FolderAdapter adapter;
    private List<String> subs;

    private SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_folder_picker);

        sel = new HashSet<>(prefs().getStringSet("folders", new HashSet<>()));
        adapter = new FolderAdapter();
        ((ListView) findViewById(R.id.fp_list)).setAdapter(adapter);

        findViewById(R.id.fp_up).setOnClickListener(v -> {
            String p = tree == null ? null : tree.parentOf(dir);
            if (p != null) { dir = p; render(); }
        });
        findViewById(R.id.fp_all).setOnClickListener(v -> { FolderTree.selectAll(sel); render(); });
        findViewById(R.id.fp_none).setOnClickListener(v -> { FolderTree.selectNone(sel); render(); });
        findViewById(R.id.fp_self).setOnClickListener(v -> {
            if (tree == null) return;
            if (FolderTree.effective(sel, dir)) FolderTree.uncheck(tree, sel, dir);
            else FolderTree.check(sel, dir);
            render();
        });
        findViewById(R.id.fp_save).setOnClickListener(v -> {
            prefs().edit().putStringSet("folders", sel).apply();
            setResult(RESULT_OK);
            finish();
        });

        ((TextView) findViewById(R.id.fp_status)).setText("بيبني شجرة المجلدات...");
        new Thread(() -> {
            try {
                List<Song> all = MusicLibrary.scan(this);
                String rootPath = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
                FolderTree t = FolderTree.build(all, rootPath);
                runOnUiThread(() -> {
                    tree = t;
                    dir = t.root;
                    if (t.childrenOf(t.root).isEmpty()) {
                        ((TextView) findViewById(R.id.fp_status)).setText(
                                "مفيش أغاني متسجلة في مكتبة الوسائط. حمّل أغاني على التليفون الأول، ولو في أغاني وبتظهرش، تأكد من إذن الوصول للملفات الصوتية من إعدادات التليفون.");
                    } else {
                        ((TextView) findViewById(R.id.fp_status)).setText("");
                    }
                    render();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> ((TextView) findViewById(R.id.fp_status)).setText("حصل خطأ في بناء الشجرة: " + t.getClass().getSimpleName()));
            }
        }).start();
    }

    private void render() {
        if (tree == null) return;
        ((TextView) findViewById(R.id.fp_path)).setText(dir.replace(tree.root, "التخزين"));
        findViewById(R.id.fp_up).setEnabled(!tree.isRoot(dir));
        CheckBox self = findViewById(R.id.fp_self);
        if (tree.isRoot(dir)) {
            self.setVisibility(View.GONE);
        } else {
            self.setVisibility(View.VISIBLE);
            self.setText("✅ كل المجلد ده: " + new File(dir).getName() + " (" + tree.totalCount(dir) + " أغنية)");
            self.setChecked(FolderTree.effective(sel, dir));
        }
        subs = tree.childrenOf(dir);
        adapter.notifyDataSetChanged();
    }

    class FolderAdapter extends BaseAdapter {
        @Override public int getCount() { return subs == null ? 0 : subs.size(); }
        @Override public Object getItem(int i) { return subs.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.folder_row, parent, false);
            String sub = subs.get(i);
            CheckBox cb = v.findViewById(R.id.fr_check);
            Button enter = v.findViewById(R.id.fr_enter);
            cb.setText(new File(sub).getName() + " (" + tree.totalCount(sub) + ")");
            cb.setOnCheckedChangeListener(null);
            cb.setChecked(FolderTree.effective(sel, sub));
            cb.setOnClickListener(vw -> {
                if (FolderTree.effective(sel, sub)) FolderTree.uncheck(tree, sel, sub);
                else FolderTree.check(sel, sub);
                render();
            });
            enter.setOnClickListener(vw -> { dir = sub; render(); });
            return v;
        }
    }
}
