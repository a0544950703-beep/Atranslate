package com.example.ld2dict;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_PICK = 1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String> dictNames = new ArrayList<String>();
    private final List<String> shown = new ArrayList<String>();
    private int[] results = new int[0];

    private Spinner spinner;
    private EditText input;
    private ListView list;
    private WebView web;
    private TextView status;
    private ArrayAdapter<String> spinAdapter;
    private ArrayAdapter<String> listAdapter;
    private SharedPreferences prefs;

    private Ld2Dictionary dict;
    private String loadedName;
    private boolean loading;

    private static void rtl(View v) {
        if (Build.VERSION.SDK_INT >= 17) {
            v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        }
    }

    private File dictDir() {
        File d = new File(getFilesDir(), "dicts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("ld2", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(12, 12, 12, 12);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        spinner = new Spinner(this);
        top.addView(spinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button add = new Button(this);
        add.setText("+");
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickFiles();
            }
        });
        top.addView(add);
        Button del = new Button(this);
        del.setText("\u2212");
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmDelete();
            }
        });
        top.addView(del);
        root.addView(top);

        status = new TextView(this);
        status.setText("הוסף מילון בלחיצה על +");
        root.addView(status);

        input = new EditText(this);
        input.setHint("חיפוש / Search");
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        rtl(input);
        input.setTextSize(20);
        root.addView(input);

        list = new ListView(this);
        listAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, shown) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                rtl(v);
                return v;
            }
        };
        list.setAdapter(listAdapter);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        web = new WebView(this);
        web.getSettings().setDefaultTextEncodingName("utf-8");
        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 2f));

        setContentView(root);

        spinAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, dictNames);
        spinAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(spinAdapter);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (pos >= 0 && pos < dictNames.size()) {
                    String n = dictNames.get(pos);
                    prefs.edit().putString("last", n).apply();
                    loadDict(n);
                }
            }

            public void onNothingSelected(AdapterView<?> p) {
            }
        });

        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {
            }

            public void onTextChanged(CharSequence s, int a, int c, int d) {
            }

            public void afterTextChanged(Editable s) {
                search(true);
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                search(true);
                return true;
            }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < results.length) showEntry(results[pos]);
            }
        });

        refreshDicts();
    }

    private void refreshDicts() {
        dictNames.clear();
        File[] files = dictDir().listFiles();
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                if (f.getName().toLowerCase().endsWith(".ld2")) dictNames.add(f.getName());
            }
        }
        spinAdapter.notifyDataSetChanged();
        if (dictNames.isEmpty()) {
            dict = null;
            loadedName = null;
            status.setText("אין מילונים. לחץ על + כדי להוסיף קבצי LD2");
            shown.clear();
            listAdapter.notifyDataSetChanged();
            return;
        }
        String last = prefs.getString("last", null);
        int sel = last != null ? dictNames.indexOf(last) : 0;
        if (sel < 0) sel = 0;
        spinner.setSelection(sel);
        loadDict(dictNames.get(sel));
    }

    private void loadDict(final String name) {
        if (name.equals(loadedName) && dict != null) return;
        if (loading) return;
        loading = true;
        dict = null;
        status.setText("טוען " + name + " ...");
        new Thread(new Runnable() {
            public void run() {
                Ld2Dictionary d = null;
                String err = null;
                try {
                    d = Ld2Dictionary.load(new File(dictDir(), name), name);
                } catch (Throwable t) {
                    err = t.getClass().getSimpleName() + ": " + t.getMessage();
                }
                final Ld2Dictionary fd = d;
                final String ferr = err;
                ui.post(new Runnable() {
                    public void run() {
                        loading = false;
                        if (fd != null) {
                            dict = fd;
                            loadedName = name;
                            status.setText(name + " \u2014 " + fd.size() + " ערכים");
                            search(true);
                            // user may have switched while loading
                            int pos = spinner.getSelectedItemPosition();
                            if (pos >= 0 && pos < dictNames.size()
                                    && !dictNames.get(pos).equals(name)) {
                                loadDict(dictNames.get(pos));
                            }
                        } else {
                            loadedName = null;
                            status.setText("שגיאה בטעינת " + name + ": " + ferr);
                        }
                    }
                });
            }
        }).start();
    }

    private void search(boolean autoShowFirst) {
        if (dict == null) return;
        String q = input.getText().toString();
        results = dict.prefixSearch(q, 100);
        shown.clear();
        for (int id : results) shown.add(dict.word(id));
        listAdapter.notifyDataSetChanged();
        if (autoShowFirst && results.length > 0) showEntry(results[0]);
        else if (results.length == 0) web.loadData("", "text/html", "UTF-8");
    }

    private void showEntry(int id) {
        String html = "<html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width'></head>"
                + "<body style='font-size:18px;margin:8px'>"
                + "<div dir='auto' style='font-size:24px;font-weight:bold'>"
                + escape(dict.word(id)) + "</div><hr>"
                + Ld2Dictionary.toHtml(dict.definitionXml(id))
                + "</body></html>";
        web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void pickFiles() {
        Intent i;
        if (Build.VERSION.SDK_INT >= 19) {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT);
        }
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        if (Build.VERSION.SDK_INT >= 18) {
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "לא נמצא סייר קבצים לבחירת קובץ", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<Uri>();
        ClipData clip = Build.VERSION.SDK_INT >= 16 ? data.getClipData() : null;
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        status.setText("מעתיק קבצים ...");
        new Thread(new Runnable() {
            public void run() {
                int ok = 0;
                String lastName = null;
                for (Uri u : uris) {
                    String n = displayName(u);
                    if (!n.toLowerCase().endsWith(".ld2")) {
                        continue;
                    }
                    try {
                        InputStream in = getContentResolver().openInputStream(u);
                        File out = new File(dictDir(), n);
                        FileOutputStream os = new FileOutputStream(out);
                        byte[] buf = new byte[1 << 16];
                        int r;
                        while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                        os.close();
                        in.close();
                        ok++;
                        lastName = n;
                    } catch (Exception e) {
                        // skip file
                    }
                }
                final int fok = ok;
                final String fl = lastName;
                ui.post(new Runnable() {
                    public void run() {
                        if (fok == 0) {
                            Toast.makeText(MainActivity.this,
                                    "לא נבחרו קבצי .ld2", Toast.LENGTH_LONG).show();
                        }
                        if (fl != null) {
                            prefs.edit().putString("last", fl).apply();
                            loadedName = null; // force reload in case the file was replaced
                        }
                        refreshDicts();
                    }
                });
            }
        }).start();
    }

    private String displayName(Uri u) {
        String name = null;
        Cursor c = null;
        try {
            c = getContentResolver().query(u, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception e) {
            // ignore
        } finally {
            if (c != null) c.close();
        }
        if (name == null) {
            name = u.getLastPathSegment();
            if (name == null) name = "dict.ld2";
            int s = name.lastIndexOf('/');
            if (s >= 0) name = name.substring(s + 1);
        }
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private void confirmDelete() {
        final int pos = spinner.getSelectedItemPosition();
        if (pos < 0 || pos >= dictNames.size()) return;
        final String n = dictNames.get(pos);
        new AlertDialog.Builder(this)
                .setMessage("למחוק את " + n + " מהאפליקציה?")
                .setPositiveButton("מחק", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        new File(dictDir(), n).delete();
                        dict = null;
                        loadedName = null;
                        refreshDicts();
                    }
                })
                .setNegativeButton("ביטול", null)
                .show();
    }
}
