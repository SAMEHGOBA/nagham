package com.instinct.nagham;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * The list of imported tracks that were not found on this phone: link each one to a
 * real file, or skip it so it stops coming back. Everything is local.
 */
public class UnmatchedActivity extends Activity {

    private final List<PendingTracks.Item> items = new ArrayList<>();
    private final List<Song> library = new ArrayList<>();
    private ListView list;
    private TextView empty, head, sub;
    private Adapter adapter;
    private boolean libraryReady = false;
    private List<String> pendingExport;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_unmatched);
        list = findViewById(R.id.um_list);
        empty = findViewById(R.id.um_empty);
        head = findViewById(R.id.um_head);
        sub = findViewById(R.id.um_sub);
        adapter = new Adapter();
        list.setAdapter(adapter);
        findViewById(R.id.um_save).setOnClickListener(v -> saveToFile());

        new Thread(() -> {
            List<Song> found = MusicLibrary.scan(this);
            runOnUiThread(() -> {
                library.clear();
                library.addAll(found);
                libraryReady = true;
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        items.clear();
        items.addAll(PendingTracks.all(this));
        int open = 0;
        for (PendingTracks.Item it : items) if (!it.skipped) open++;
        head.setText("اللي ما اتلاقاش (" + open + ")");
        sub.setText(open == 0
                ? "تمام، مفيش حاجة مستنية منك."
                : "اربط كل أغنية بملف موجود على الموبايل، وهيضاف لقائمة التشغيل على طول.");
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void saveToFile() {
        List<String> lines = new ArrayList<>();
        for (PendingTracks.Item it : items) {
            if (it.skipped) continue;
            lines.add((it.display == null || it.display.isEmpty() ? it.raw : it.display) + "  |  " + it.playlist + "  |  " + it.raw);
        }
        if (lines.isEmpty()) {
            Toast.makeText(this, "مفيش حاجة ناقصة تحفظها", Toast.LENGTH_SHORT).show();
            return;
        }
        pendingExport = lines;
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TITLE, "nagham-unmatched.txt");
        try {
            startActivityForResult(i, 51);
        } catch (Throwable t) {
            Toast.makeText(this, "مفيش تطبيق بيحفظ ملفات", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 51 && res == RESULT_OK && data != null && data.getData() != null && pendingExport != null) {
            final List<String> lines = pendingExport;
            new Thread(() -> {
                String err = null;
                try {
                    java.io.OutputStream os = getContentResolver().openOutputStream(data.getData(), "wt");
                    if (os == null) throw new java.io.IOException("مفيش صلاحية كتابة");
                    try {
                        StringBuilder sb = new StringBuilder();
                        for (String l : lines) sb.append(l).append('\n');
                        os.write(sb.toString().getBytes("UTF-8"));
                        os.flush();
                    } finally {
                        os.close();
                    }
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                }
                final String e = err;
                runOnUiThread(() -> Toast.makeText(this, e == null
                        ? "اتحفظت " + lines.size() + " أغنية في ملف"
                        : "مقدرتش أحفظ: " + e, Toast.LENGTH_LONG).show());
            }).start();
        }
    }

    // ---------- link one track ----------
    private void pickSong(final PendingTracks.Item it) {
        if (!libraryReady) {
            Toast.makeText(this, "لسه بيقرأ مكتبتك، ثانية", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (getResources().getDisplayMetrics().density * 16);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        EditText search = new EditText(this);
        search.setHint("دوّر باسم الأغنية أو الفنان");
        search.setSingleLine(true);
        box.addView(search);

        final ListView lv = new ListView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (getResources().getDisplayMetrics().density * 320));
        lv.setLayoutParams(lp);
        box.addView(lv);

        final List<Song> shown = new ArrayList<>(library);
        final AlertDialog[] dlg = new AlertDialog[1];

        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                if (v == null) v = getLayoutInflater().inflate(R.layout.item_song, parent, false);
                Song s = shown.get(i);
                ((TextView) v.findViewById(R.id.item_title)).setText(s.title);
                ((TextView) v.findViewById(R.id.item_artist)).setText(s.displayArtist());
                ((TextView) v.findViewById(R.id.item_dur)).setText("");
                v.findViewById(R.id.item_menu).setVisibility(View.GONE);
                return v;
            }
        });

        lv.setOnItemClickListener((a, v, pos, id) -> {
            if (pos >= 0 && pos < shown.size()) {
                linkTo(it, shown.get(pos));
                if (dlg[0] != null) dlg[0].dismiss();
            }
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                String q = e.toString().trim().toLowerCase();
                shown.clear();
                for (Song s : library) {
                    if (q.isEmpty() || s.title.toLowerCase().contains(q)
                            || s.displayArtist().toLowerCase().contains(q)) shown.add(s);
                }
                lv.invalidateViews();
                ((BaseAdapter) lv.getAdapter()).notifyDataSetChanged();
            }
        });

        dlg[0] = new AlertDialog.Builder(this)
                .setTitle("اربط «" + (it.display.isEmpty() ? it.raw : it.display) + "»")
                .setView(box)
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void linkTo(PendingTracks.Item it, Song s) {
        LibraryStore.addToPlaylist(this, it.playlist, s.contentUri);
        PendingTracks.markResolved(this, it.id);
        Toast.makeText(this, "اتضافت «" + s.title + "» لـ«" + it.playlist + "»", Toast.LENGTH_LONG).show();
        reload();
    }

    // ---------- adapter ----------
    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.item_unmatched, parent, false);
            PendingTracks.Item it = items.get(i);
            TextView title = v.findViewById(R.id.um_title);
            TextView pl = v.findViewById(R.id.um_pl);
            TextView path = v.findViewById(R.id.um_path);
            Button link = v.findViewById(R.id.um_link);
            Button skip = v.findViewById(R.id.um_skip);

            title.setText(it.display == null || it.display.isEmpty() ? it.raw : it.display);
            pl.setText("من قائمة «" + it.playlist + "»");
            path.setText(it.raw);

            if (it.skipped) {
                v.setAlpha(0.45f);
                link.setVisibility(View.GONE);
                skip.setText("رجّعه");
                skip.setOnClickListener(x -> {
                    PendingTracks.setSkipped(UnmatchedActivity.this, it.id, false);
                    reload();
                });
            } else {
                v.setAlpha(1f);
                link.setVisibility(View.VISIBLE);
                link.setOnClickListener(x -> pickSong(it));
                skip.setText("تخطّي");
                skip.setOnClickListener(x -> {
                    PendingTracks.setSkipped(UnmatchedActivity.this, it.id, true);
                    Toast.makeText(UnmatchedActivity.this, "اتخطت، مش هيرجع تاني", Toast.LENGTH_SHORT).show();
                    reload();
                });
            }
            return v;
        }
    }
}
