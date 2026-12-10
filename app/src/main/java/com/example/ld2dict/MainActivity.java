package com.example.ld2dict;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_PICK = 1;
    private static final int REQ_PERM = 2;
    private static final int REQ_ALLFILES = 3;
    private static final int MAX_SUGGESTIONS = 3;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<String> dictNames = new ArrayList<String>();
    private final List<String> dictLabels = new ArrayList<String>();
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
    private boolean suppress;

    // ---------- helpers ----------

    private static void rtl(View v) {
        if (Build.VERSION.SDK_INT >= 17) {
            v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    private File dictDir() {
        File d = new File(getFilesDir(), "dicts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private String dirKey(String name) {
        return "dir:" + name + ":" + new File(dictDir(), name).length();
    }

    private static String label(String fileName) {
        String s = fileName.replaceAll("(?i)\\.ld2$", "").replace('_', ' ');
        return s.trim();
    }

    private void updateListHeight() {
        int n = Math.min(shown.size(), MAX_SUGGESTIONS);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) list.getLayoutParams();
        lp.height = n * dp(40) + (n > 0 ? 2 : 0);
        list.setLayoutParams(lp);
        list.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
    }

    // ---------- UI ----------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("ld2", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(6), dp(4), dp(6), dp(4));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        spinner = new Spinner(this);
        top.addView(spinner, new LinearLayout.LayoutParams(0, dp(44), 1f));
        Button add = smallButton("+");
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showAddDialog();
            }
        });
        top.addView(add, new LinearLayout.LayoutParams(dp(48), dp(44)));
        Button del = smallButton("\u2212");
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmDelete();
            }
        });
        top.addView(del, new LinearLayout.LayoutParams(dp(48), dp(44)));
        root.addView(top);

        status = new TextView(this);
        status.setText("הוסף מילון בלחיצה על +");
        status.setTextSize(11);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(status);

        input = new EditText(this);
        input.setHint("חיפוש / Search");
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        rtl(input);
        input.setTextSize(20);
        root.addView(input);

        // translation first (takes all free space) ...
        web = new WebView(this);
        web.getSettings().setDefaultTextEncodingName("utf-8");
        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // ... then the other suggestions below it
        list = new ListView(this);
        listAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, shown) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t;
                if (convertView instanceof TextView) {
                    t = (TextView) convertView;
                } else {
                    t = new TextView(getContext());
                    t.setTextSize(18);
                    t.setSingleLine(true);
                    t.setEllipsize(TextUtils.TruncateAt.END);
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setPadding(dp(10), 0, dp(10), 0);
                    t.setHeight(dp(40));
                    rtl(t);
                }
                t.setText(getItem(position));
                return t;
            }
        };
        list.setAdapter(listAdapter);
        list.setVisibility(View.GONE);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0));

        setContentView(root);

        spinAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, dictLabels);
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
                if (!suppress) search();
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                hideKeyboard();
                list.setVisibility(View.GONE);
                return true;
            }
        });
        input.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (results.length > 0) updateListHeight();
            }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < results.length && dict != null) {
                    int entry = results[pos];
                    showEntry(entry);
                    suppress = true;
                    input.setText(dict.word(entry));
                    input.setSelection(input.getText().length());
                    suppress = false;
                    list.setVisibility(View.GONE);
                    hideKeyboard();
                }
            }
        });

        refreshDicts();
        if (dictNames.isEmpty()) {
            ui.post(new Runnable() {
                public void run() {
                    showAddDialog();
                }
            });
        }
    }

    private Button smallButton(String text) {
        Button bt = new Button(this);
        bt.setText(text);
        bt.setMinWidth(dp(44));
        bt.setMinimumWidth(dp(44));
        bt.setMinHeight(dp(40));
        bt.setMinimumHeight(dp(40));
        return bt;
    }

    // ---------- dictionaries ----------

    private void refreshDicts() {
        dictNames.clear();
        dictLabels.clear();
        File[] files = dictDir().listFiles();
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                if (f.getName().toLowerCase(Locale.ROOT).endsWith(".ld2")) {
                    dictNames.add(f.getName());
                    dictLabels.add(label(f.getName()));
                }
            }
        }
        spinAdapter.notifyDataSetChanged();
        if (dictNames.isEmpty()) {
            dict = null;
            loadedName = null;
            status.setText("אין מילונים. לחץ על + כדי להוסיף");
            shown.clear();
            listAdapter.notifyDataSetChanged();
            updateListHeight();
            return;
        }
        String last = prefs.getString("last", null);
        int sel = last != null ? dictNames.indexOf(last) : 0;
        if (sel < 0) sel = 0;
        spinner.setSelection(sel);
        loadDict(dictNames.get(sel));
        scanDirections();
    }

    private void loadDict(final String name) {
        if (name.equals(loadedName) && dict != null) return;
        if (loading) return;
        loading = true;
        dict = null;
        status.setText("טוען " + label(name) + " ...");
        worker.execute(new Runnable() {
            public void run() {
                Ld2Dictionary d = null;
                String err = null;
                try {
                    d = Ld2Dictionary.load(new File(dictDir(), name), name);
                    prefs.edit().putString(dirKey(name), d.hebrewSource() ? "he" : "en").apply();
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
                            status.setText(label(name) + " \u2014 " + fd.size() + " ערכים");
                            // user may have switched while loading
                            int pos = spinner.getSelectedItemPosition();
                            if (pos >= 0 && pos < dictNames.size()
                                    && !dictNames.get(pos).equals(name)) {
                                loadDict(dictNames.get(pos));
                                return;
                            }
                            search();
                        } else {
                            loadedName = null;
                            status.setText("שגיאה בטעינת " + label(name) + ": " + ferr);
                        }
                    }
                });
            }
        });
    }

    /** In the background, learn the direction (Hebrew->X or X->Hebrew) of dictionaries not yet seen. */
    private void scanDirections() {
        final List<String> names = new ArrayList<String>(dictNames);
        worker.execute(new Runnable() {
            public void run() {
                for (String n : names) {
                    if (prefs.getString(dirKey(n), null) != null) continue;
                    try {
                        Ld2Dictionary d = Ld2Dictionary.load(new File(dictDir(), n), n);
                        prefs.edit().putString(dirKey(n), d.hebrewSource() ? "he" : "en").apply();
                    } catch (Throwable t) {
                        // ignore
                    }
                }
            }
        });
    }

    // ---------- search ----------

    /** 1 = Hebrew, 2 = Latin, 0 = unknown, judged by the first letter typed. */
    private static int scriptOf(String q) {
        for (int i = 0; i < q.length(); i++) {
            char c = q.charAt(i);
            if (c >= 0x0590 && c <= 0x05ff) return 1;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) return 2;
        }
        return 0;
    }

    /** Switch to the dictionary that matches the language being typed. */
    private boolean autoSwitch(String q) {
        int want = scriptOf(q);
        if (want == 0 || dict == null) return false;
        boolean curHe = dict.hebrewSource();
        if ((want == 1) == curHe) return false;
        String wantDir = want == 1 ? "he" : "en";
        for (int i = 0; i < dictNames.size(); i++) {
            String n = dictNames.get(i);
            if (n.equals(loadedName)) continue;
            if (wantDir.equals(prefs.getString(dirKey(n), null))) {
                spinner.setSelection(i);
                return true;
            }
        }
        return false;
    }

    private void search() {
        if (dict == null) return;
        String q = input.getText().toString();
        if (autoSwitch(q)) return;
        results = dict.prefixSearch(q, 50);
        shown.clear();
        for (int id : results) shown.add(dict.word(id));
        listAdapter.notifyDataSetChanged();
        updateListHeight();
        if (results.length > 0) {
            showEntry(results[0]);
        } else if (q.trim().length() > 0) {
            web.loadDataWithBaseURL(null,
                    "<html><body dir='auto' style='font-size:18px;margin:8px'>לא נמצאו תוצאות</body></html>",
                    "text/html", "UTF-8", null);
        } else {
            web.loadData("", "text/html", "UTF-8");
        }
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

    // ---------- adding dictionaries ----------

    private void showAddDialog() {
        new AlertDialog.Builder(this)
                .setTitle("הוספת מילון")
                .setItems(new String[]{"חיפוש אוטומטי של קבצי LD2 במכשיר",
                        "בחירת קובץ ידנית"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) startScanFlow();
                        else pickFiles();
                    }
                })
                .setNegativeButton("ביטול", null)
                .show();
    }

    private void startScanFlow() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                requestAllFilesAccess();
                return;
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
                return;
            }
        }
        runScan();
    }

    private void requestAllFilesAccess() {
        Toast.makeText(this, "אשר \"גישה לכל הקבצים\" ואז חזור לאפליקציה", Toast.LENGTH_LONG).show();
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_ALLFILES);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        REQ_ALLFILES);
            } catch (Exception e2) {
                Toast.makeText(this, "לא ניתן לבקש הרשאה. בחר קובץ ידנית", Toast.LENGTH_LONG).show();
                pickFiles();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code != REQ_PERM) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            runScan();
        } else {
            Toast.makeText(this, "אין הרשאה לקרוא קבצים. בחר קובץ ידנית", Toast.LENGTH_LONG).show();
            pickFiles();
        }
    }

    private void runScan() {
        status.setText("סורק את המכשיר ...");
        worker.execute(new Runnable() {
            public void run() {
                List<File> roots = new ArrayList<File>();
                roots.add(Environment.getExternalStorageDirectory());
                File[] vols = new File("/storage").listFiles();
                if (vols != null) {
                    for (File v : vols) {
                        String n = v.getName();
                        if (n.equals("self") || n.equals("emulated")) continue;
                        roots.add(v);
                    }
                }
                final List<File> found = Ld2Scanner.find(roots, 8, 40000);
                ui.post(new Runnable() {
                    public void run() {
                        showFound(found);
                    }
                });
            }
        });
    }

    private void showFound(final List<File> found) {
        if (dict != null) {
            status.setText(label(loadedName) + " \u2014 " + dict.size() + " ערכים");
        } else {
            status.setText("אין מילונים. לחץ על + כדי להוסיף");
        }
        if (found.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setMessage("לא נמצאו קבצי LD2 במכשיר. אפשר לבחור קובץ ידנית.")
                    .setPositiveButton("בחר ידנית", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            pickFiles();
                        }
                    })
                    .setNegativeButton("סגור", null)
                    .show();
            return;
        }
        final String[] labels = new String[found.size()];
        final boolean[] checked = new boolean[found.size()];
        for (int i = 0; i < labels.length; i++) {
            File f = found.get(i);
            String folder = f.getParentFile() != null ? f.getParentFile().getName() : "";
            labels[i] = f.getName() + "\n" + (f.length() / 1024 / 1024) + " MB \u2022 " + folder;
            checked[i] = true;
        }
        new AlertDialog.Builder(this)
                .setTitle("נמצאו " + found.size() + " קבצים")
                .setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton("הוסף", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        List<File> chosen = new ArrayList<File>();
                        for (int i = 0; i < checked.length; i++) {
                            if (checked[i]) chosen.add(found.get(i));
                        }
                        importFiles(chosen);
                    }
                })
                .setNegativeButton("ביטול", null)
                .show();
    }

    private void importFiles(final List<File> files) {
        if (files.isEmpty()) return;
        status.setText("מעתיק קבצים ...");
        worker.execute(new Runnable() {
            public void run() {
                String lastName = null;
                for (File f : files) {
                    try {
                        copyStream(new FileInputStream(f), new File(dictDir(), f.getName()));
                        lastName = f.getName();
                    } catch (Exception e) {
                        // skip file
                    }
                }
                finishImport(lastName);
            }
        });
    }

    private void finishImport(final String lastName) {
        ui.post(new Runnable() {
            public void run() {
                if (lastName == null) {
                    Toast.makeText(MainActivity.this, "לא הועתקו קבצים", Toast.LENGTH_LONG).show();
                } else {
                    prefs.edit().putString("last", lastName).apply();
                    loadedName = null; // force reload in case a file was replaced
                }
                refreshDicts();
            }
        });
    }

    private static void copyStream(InputStream in, File out) throws java.io.IOException {
        FileOutputStream os = new FileOutputStream(out);
        try {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
        } finally {
            os.close();
            in.close();
        }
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
        if (req == REQ_ALLFILES) {
            if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
                runScan();
            } else {
                Toast.makeText(this, "לא ניתנה הרשאה. בחר קובץ ידנית", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<Uri>();
        ClipData clip = Build.VERSION.SDK_INT >= 16 ? data.getClipData() : null;
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        status.setText("מעתיק קבצים ...");
        worker.execute(new Runnable() {
            public void run() {
                String lastName = null;
                for (Uri u : uris) {
                    String n = displayName(u);
                    if (!n.toLowerCase(Locale.ROOT).endsWith(".ld2")) continue;
                    try {
                        copyStream(getContentResolver().openInputStream(u), new File(dictDir(), n));
                        lastName = n;
                    } catch (Exception e) {
                        // skip file
                    }
                }
                finishImport(lastName);
            }
        });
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
                .setMessage("למחוק את " + label(n) + " מהאפליקציה?")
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
