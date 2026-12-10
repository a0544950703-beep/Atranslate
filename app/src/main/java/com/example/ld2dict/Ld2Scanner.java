package com.example.ld2dict;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds *.ld2 files under the given folders. Pure Java. */
public class Ld2Scanner {

    public static List<File> find(List<File> roots, int maxDepth, int maxVisits) {
        Map<String, File> out = new LinkedHashMap<String, File>();
        int[] visits = {0};
        for (File r : roots) {
            if (r != null) walk(r, 0, maxDepth, maxVisits, visits, out);
        }
        return new ArrayList<File>(out.values());
    }

    private static void walk(File dir, int depth, int maxDepth, int maxVisits,
                             int[] visits, Map<String, File> out) {
        if (depth > maxDepth || visits[0] > maxVisits) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (visits[0]++ > maxVisits) return;
            String n = f.getName();
            if (f.isDirectory()) {
                if (n.startsWith(".")) continue;
                if (depth == 0 && n.equals("Android")) continue;
                walk(f, depth + 1, maxDepth, maxVisits, visits, out);
            } else if (n.toLowerCase(Locale.ROOT).endsWith(".ld2") && f.length() > 1000) {
                String key;
                try {
                    key = f.getCanonicalPath();
                } catch (IOException e) {
                    key = f.getAbsolutePath();
                }
                if (!out.containsKey(key)) out.put(key, f);
            }
        }
    }
}
