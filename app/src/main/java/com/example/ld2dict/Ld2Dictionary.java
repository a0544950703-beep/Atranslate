package com.example.ld2dict;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Reader for Lingoes LD2 dictionaries. Pure Java, no Android dependencies. */
public class Ld2Dictionary {
    private static final int IDX = 10; // bytes per index record

    public final String name;
    private byte[] data;
    private int offWords, offXml, total;
    private String wenc, xenc;
    private String[] words;
    private int[] order; // entry ids sorted by lowercase word
    private String[] keys; // lowercase words, by entry id

    private Ld2Dictionary(String name) {
        this.name = name;
    }

    public int size() {
        return total;
    }

    /** True if most headwords are Hebrew (a Hebrew-to-X dictionary). */
    public boolean hebrewSource() {
        int he = 0, la = 0;
        int step = Math.max(1, total / 400);
        for (int i = 0; i < total; i += step) {
            String w = words[i];
            boolean h = false, l = false;
            for (int k = 0; k < w.length(); k++) {
                char c = w.charAt(k);
                if (c >= 0x05d0 && c <= 0x05ea) h = true;
                else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) l = true;
            }
            if (h) he++;
            else if (l) la++;
        }
        return he > la;
    }

    public String word(int id) {
        return words[id];
    }

    public static Ld2Dictionary load(File f, String name) throws IOException {
        byte[] buf = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try {
            int p = 0;
            while (p < buf.length) {
                int n = in.read(buf, p, buf.length - p);
                if (n < 0) throw new IOException("Unexpected end of file");
                p += n;
            }
        } finally {
            in.close();
        }
        Ld2Dictionary d = new Ld2Dictionary(name);
        d.parse(buf);
        return d;
    }

    private void parse(byte[] file) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (file.length < 0x100 || file[1] != 'L' || file[2] != 'D' || file[3] != '2') {
            throw new IOException("Not an LD2 file");
        }
        int offData = b.getInt(0x5C) + 0x60;
        int type = b.getInt(offData);
        if (type != 3) {
            offData = b.getInt(offData + 4) + offData + 12;
        }
        int limit = b.getInt(offData + 4) + offData + 8;
        int offIndex = offData + 0x1C;
        int offHdr = b.getInt(offData + 8) + offIndex;
        int idxLen = b.getInt(offData + 12);
        int wordsLen = b.getInt(offData + 16);
        int xmlLen = b.getInt(offData + 20);

        int pos = offHdr + 8;
        int off = b.getInt(pos);
        pos += 4;
        List<Integer> rel = new ArrayList<Integer>();
        while (off + pos < limit) {
            off = b.getInt(pos);
            pos += 4;
            rel.add(off);
        }
        int start = pos;
        data = new byte[idxLen + wordsLen + xmlLen];
        int outPos = 0;
        int last = start;
        Inflater inf = new Inflater();
        try {
            for (int r : rel) {
                int end = start + r;
                inf.reset();
                inf.setInput(file, last, end - last);
                while (!inf.finished()) {
                    int n = inf.inflate(data, outPos, data.length - outPos);
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                    outPos += n;
                }
                last = end;
            }
        } catch (DataFormatException e) {
            throw new IOException("Corrupt LD2 data: " + e.getMessage());
        } finally {
            inf.end();
        }
        offWords = idxLen;
        offXml = idxLen + wordsLen;
        total = idxLen / IDX - 1;
        detectEncodings();
        words = new String[total];
        keys = new String[total];
        for (int i = 0; i < total; i++) {
            words[i] = readWord(i, wenc);
            keys[i] = words[i].toLowerCase(Locale.ROOT);
        }
        Integer[] ord = new Integer[total];
        for (int i = 0; i < total; i++) ord[i] = i;
        final String[] k = keys;
        Arrays.sort(ord, new Comparator<Integer>() {
            public int compare(Integer a, Integer c) {
                return k[a].compareTo(k[c]);
            }
        });
        order = new int[total];
        for (int i = 0; i < total; i++) order[i] = ord[i];
    }

    private int i32(int pos) {
        return (data[pos] & 0xff) | (data[pos + 1] & 0xff) << 8
                | (data[pos + 2] & 0xff) << 16 | (data[pos + 3] & 0xff) << 24;
    }

    // idx record i: [0]=wordPos [1]=xmlPos [3]=refs ; next record gives end positions
    private String readWord(int i, String enc) {
        int p = IDX * i;
        int wordPos = i32(p);
        int refs = data[p + 9] & 0xff;
        int wordEnd = i32(p + IDX);
        wordPos += refs * 4;
        return str(offWords + wordPos, wordEnd - wordPos, enc);
    }

    public String definitionXml(int i) {
        int p = IDX * i;
        int wordPos = i32(p);
        int xmlPos = i32(p + 4);
        int refs = data[p + 9] & 0xff;
        int xmlEnd = i32(p + IDX + 4);
        String xml = str(offXml + xmlPos, xmlEnd - xmlPos, xenc);
        while (refs-- > 0) {
            int ref = i32(offWords + wordPos);
            int rp = IDX * ref;
            int rs = i32(rp + 4);
            int re = i32(rp + IDX + 4);
            String x2 = str(offXml + rs, re - rs, xenc);
            xml = xml.length() == 0 ? x2 : x2 + ", " + xml;
            wordPos += 4;
        }
        return xml;
    }

    private String str(int off, int len, String enc) {
        if (len <= 0 || off < 0 || off + len > data.length) return "";
        try {
            return new String(data, off, len, enc);
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }

    private static double score(String s) {
        if (s.length() == 0) return 0;
        int ok = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 32 && c < 127) || (c >= 0x0590 && c <= 0x05ff) || c == '\n') ok++;
        }
        return (double) ok / s.length();
    }

    private void detectEncodings() {
        String[] encs = {"UTF-8", "UTF-16LE"};
        double best = -1;
        int n = Math.min(300, total);
        for (String we : encs) {
            for (String xe : encs) {
                double sc = 0;
                for (int i = 0; i < n; i++) {
                    sc += score(readWord(i, we));
                    int p = IDX * i;
                    int xs = i32(p + 4);
                    int xend = i32(p + IDX + 4);
                    String x = str(offXml + xs, Math.min(xend - xs, 600), xe);
                    sc += score(x);
                }
                if (sc > best) {
                    best = sc;
                    wenc = we;
                    xenc = xe;
                }
            }
        }
    }

    /** Entry ids whose word starts with the prefix, up to max. */
    public int[] prefixSearch(String prefix, int max) {
        String q = prefix.trim().toLowerCase(Locale.ROOT);
        if (q.length() == 0) return new int[0];
        int lo = 0, hi = total;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keys[order[mid]].compareTo(q) < 0) lo = mid + 1;
            else hi = mid;
        }
        List<Integer> out = new ArrayList<Integer>();
        for (int i = lo; i < total && out.size() < max; i++) {
            if (!keys[order[i]].startsWith(q)) break;
            out.add(order[i]);
        }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** Converts LD2's XML-ish definition to simple HTML. */
    public static String toHtml(String xml) {
        String s = xml.replaceAll("<U>", " <b>").replaceAll("</U>", "</b> ");
        s = s.replaceAll("</?[FHNLIC]>", "\n").replaceAll("</(?!b>)[^>]*>", "\n");
        s = s.replaceAll("<(?!/?b>)[^>]*>", "");
        StringBuilder sb = new StringBuilder();
        for (String line : s.split("\n")) {
            line = line.trim();
            if (line.length() == 0) continue;
            sb.append("<div dir=\"auto\" style=\"margin:6px 0\">").append(line).append("</div>");
        }
        return sb.toString();
    }
}
