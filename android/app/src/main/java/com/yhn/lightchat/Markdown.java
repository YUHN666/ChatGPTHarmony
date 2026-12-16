package com.yhn.lightchat;

import java.util.ArrayList;
import java.util.regex.*;

/**
 * Parses the append-only snapshots produced by Protocol.Stream. Only the last block may change. The
 * original source is never edited.
 */
final class Markdown {
    enum Kind {
        TEXT,
        CODE,
        TABLE,
        MATH,
        WAIT,
        PLAIN
    }

    interface Sink {
        void show(Kind kind, String title, String value, boolean sealed);
    }

    private static final Pattern BACKTICKS = Pattern.compile("(?m)^[ \\t]*`{3,}[ \\t]*\\r?$");
    private static final Pattern TILDES = Pattern.compile("(?m)^[ \\t]*~{3,}[ \\t]*\\r?$");
    private static final Pattern SEPARATOR = Pattern.compile(":?-{2,}:?");
    private static final Pattern POSSIBLE_SEPARATOR = Pattern.compile("[|:\\- \\t]*");
    private static final Pattern MARKER = Pattern.compile("#{1,6}|[-+*>`~]{1,2}");
    private static final Pattern PARTIAL_FENCE =
            Pattern.compile("(?m)^[ \\t]*(?:`{1,2}|~{1,2})\\z");

    // Ignore pipes inside inline code or math when locating column boundaries.
    private static final Pattern CELL_TOKEN =
            Pattern.compile("`[^`]*`|\\\\\\(.*?\\\\\\)|\\$[^$]+\\$|\\\\\\||\\|");

    static String[] cells(String row) {
        return cells(row, 24);
    }

    static String[] cells(String row, int limit) {
        String s = row.trim();
        ArrayList<String> values = new ArrayList<>();
        Matcher m = CELL_TOKEN.matcher(s);
        int start = 0;
        while (m.find()) {
            if (!m.group().equals("|")) continue;
            if (m.start() > 0) values.add(s.substring(start, m.start()).replace("\\|", "|"));
            if (values.size() > limit) return limit == 24 ? new String[] {row} : new String[0];
            start = m.end();
        }
        if (start < s.length()) values.add(s.substring(start).replace("\\|", "|"));
        return values.toArray(new String[0]);
    }

    static boolean separator(String s) {
        return separator(s, 24);
    }

    static boolean separator(String s, int limit) {
        if (s.indexOf('|') < 0) return false;
        String[] parts = cells(s, limit);
        if (parts.length == 0) return false;
        for (String c : parts) if (!SEPARATOR.matcher(c.trim()).matches()) return false;
        return true;
    }

    // Only close simple presentation markers in a temporary copy. Half a formula or
    // link cannot be interpreted reliably, so wait for its closing characters.
    static String preview(String s) {
        if (MARKER.matcher(s).matches()) return "";
        boolean bold = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '`') {
                int end = s.indexOf('`', i + 1);
                if (end < 0)
                    return s.substring(0, i)
                            + (i + 1 == s.length() ? "" : s.substring(i) + "`")
                            + (bold ? "**" : "");
                i = end;
            } else if (ch == '\\' && s.startsWith("\\(", i)) {
                int end = s.indexOf("\\)", i + 2);
                if (end < 0) return s.substring(0, i) + "…" + (bold ? "**" : "");
                i = end + 1;
            } else if (ch == '\\') {
                if (i == s.length() - 1) return s.substring(0, i) + (bold ? "**" : "");
                i++;
            } else if (ch == '$'
                    && (i + 1 == s.length() || !Character.isWhitespace(s.charAt(i + 1)))) {
                int end = s.indexOf('$', i + 1);
                if (end < 0) {
                    if (i + 1 < s.length()
                            && Character.isDigit(s.charAt(i + 1))
                            && s.indexOf('\\', i) < 0
                            && s.indexOf('^', i) < 0
                            && s.indexOf('_', i) < 0) continue;
                    return s.substring(0, i) + "…" + (bold ? "**" : "");
                }
                i = end;
            } else if (ch == '*' && s.startsWith("**", i)) {
                if (i + 2 == s.length() && !bold) return s.substring(0, i);
                bold = !bold;
                i++;
            } else if (ch == '*' && i + 1 == s.length()) {
                return s.substring(0, i) + (bold ? "**" : "");
            } else if (ch == '[') {
                int labelEnd = s.indexOf("](", i + 1);
                if (labelEnd >= 0) {
                    int end = s.indexOf(')', labelEnd + 2);
                    if (end < 0)
                        return s.substring(0, i)
                                + s.substring(i + 1, labelEnd)
                                + (bold ? "**" : "");
                    i = end;
                }
            }
        }
        return bold ? s + "**" : s;
    }

    private int offset, blocks;

    private static int endLine(String s, int start) {
        int n = s.indexOf('\n', start);
        return n < 0 ? s.length() : n;
    }

    // A block is sealed only when subsequent input cannot change its interpretation.
    void update(String raw, boolean finished, Sink target) {
        int n = raw.length();
        while (offset < n) {
            int end = endLine(raw, offset);
            int next = end < n ? end + 1 : n;
            boolean terminated = end < n || finished;
            String line = raw.substring(offset, end).trim();
            if (line.isEmpty()) {
                if (!terminated) return;
                offset = next;
                continue;
            }
            boolean sealed = terminated;
            if (blocks >= 512) {
                // Bound the native view count on pathological or very long responses.
                target.show(Kind.PLAIN, "", raw.substring(offset), finished);
                if (finished) offset = n;
                return;
            }
            if (line.startsWith("```") || line.startsWith("~~~")) {
                boolean ticks = line.charAt(0) == '`';
                String name = line.substring(3).trim();
                Matcher close = (ticks ? BACKTICKS : TILDES).matcher(raw).region(next, n);
                boolean closed = close.find();
                int stop = closed ? close.start() : n;
                if (!closed && !finished) {
                    int last = Math.max(next, raw.lastIndexOf('\n') + 1);
                    String tail = raw.substring(last);
                    if (PARTIAL_FENCE.matcher(tail).matches()
                            && tail.trim().charAt(0) == line.charAt(0)) stop = last;
                }
                if (stop > next && raw.charAt(stop - 1) == '\n') stop--;
                String code = raw.substring(next, stop).replace("\r", "");
                if (closed) next = close.end() < n ? close.end() + 1 : n;
                else next = n;
                sealed = finished || (closed && close.end() < n);
                target.show(Kind.CODE, name.isEmpty() ? "代码" : name, code, sealed);
            } else if (line.startsWith("\\[") || line.startsWith("$$")) {
                String open = line.substring(0, 2);
                String close = open.equals("$$") ? "$$" : "\\]";
                int start = raw.indexOf(open, offset) + 2;
                int stop = raw.indexOf(close, start);
                if (stop < 0) {
                    if (!finished) {
                        target.show(Kind.WAIT, "", "正在排版公式…", false);
                        return;
                    }
                    target.show(Kind.PLAIN, "", raw.substring(offset), true);
                    offset = n;
                    return;
                }
                next = stop + 2;
                sealed = true;
                target.show(
                        Kind.MATH, "公式", raw.substring(start, stop).replace("\r", "").trim(), true);
            } else {
                boolean pipe = line.contains("|");
                int sepEnd = pipe ? endLine(raw, next) : next;
                String sep = pipe ? raw.substring(next, sepEnd).trim() : "";
                boolean confirmed = pipe && separator(sep);
                boolean possible =
                        pipe
                                && !finished
                                && sepEnd == n
                                && POSSIBLE_SEPARATOR.matcher(sep).matches();
                if (confirmed || (possible && line.startsWith("|"))) {
                    StringBuilder rows = new StringBuilder(line);
                    int at = sepEnd < n ? sepEnd + 1 : n;
                    int count = 1;
                    sealed = finished;
                    while (at < n) {
                        int edge = endLine(raw, at);
                        String row = raw.substring(at, edge).trim();
                        if (!row.contains("|") || count >= 80) {
                            // Unprefixed rows cannot be distinguished from prose until
                            // the first pipe or newline arrives.
                            sealed = finished || edge < n || count >= 80;
                            break;
                        }
                        rows.append('\n').append(row);
                        count++;
                        at = edge < n ? edge + 1 : n;
                    }
                    next = at;
                    target.show(Kind.TABLE, "", rows.toString(), sealed);
                } else {
                    sealed = terminated && !possible;
                    target.show(Kind.TEXT, "", terminated ? line : preview(line), sealed);
                }
            }
            if (!sealed) return;
            blocks++;
            offset = next;
        }
    }
}
