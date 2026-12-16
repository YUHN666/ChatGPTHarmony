package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import org.json.*;

import java.net.URI;
import java.util.*;

final class WebSearch {
    enum Mode {
        OFF("关闭联网", "关"),
        AUTO("自动联网", "自动"),
        ALWAYS("始终联网", "始终");
        final String label, shortName;

        Mode(String label, String shortName) {
            this.label = label;
            this.shortName = shortName;
        }

        static Mode read(String id) {
            for (Mode m : values()) if (m.name().equals(id)) return m;
            return OFF;
        }

        void configure(JSONObject body) throws JSONException {
            if (this == OFF) return;
            body.put("tools", new JSONArray().put(obj("type", "web_search")));
            body.put("tool_choice", this == ALWAYS ? "required" : "auto");
        }
    }

    static final class Unavailable extends java.io.IOException {
        Unavailable() {
            super("当前模型或账号未能使用联网搜索。请切换模型，或关闭联网后重发。");
        }
    }

    static boolean toolError(JSONObject err) {
        if (err == null) return false;
        String p = err.optString("param", ""),
                detail =
                        (err.optString("message", "") + " " + err.optString("code", ""))
                                .toLowerCase(Locale.ROOT);
        return p.startsWith("tools")
                || p.equals("tool_choice")
                || detail.contains("web_search")
                || detail.contains("web search")
                || detail.contains("tool_choice");
    }

    static boolean link(String s) {
        if (s == null || s.length() > 4096 || s.indexOf('\\') >= 0) return false;
        try {
            URI u = new URI(s);
            return ("https".equalsIgnoreCase(u.getScheme())
                            || "http".equalsIgnoreCase(u.getScheme()))
                    && u.getHost() != null
                    && u.getRawUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }

    final Mode mode;
    boolean completed, failed, active, opening;
    private final Map<Long, Integer> offsets = new HashMap<>();
    private final Map<String, JSONObject> refs = new LinkedHashMap<>();

    WebSearch(Mode mode) {
        this.mode = mode;
    }

    String state() {
        if (active) return opening ? "正在打开网页" : "正在联网搜索";
        if (completed) return "已联网";
        if (failed) return "联网失败";
        return "";
    }

    String result() {
        if (completed) return "已联网";
        if (failed) return "联网失败，回答未经联网核实";
        if (mode == Mode.ALWAYS) return "未确认联网，回答未经联网核实";
        if (mode == Mode.AUTO) return "本次未联网";
        return "";
    }

    void event(JSONObject evt, int length) throws JSONException {
        String type = evt.optString("type");
        int i = evt.optInt("output_index"), j = evt.optInt("content_index");
        long index = ((long) i << 32) + j;
        switch (type) {
            case "response.web_search_call.searching":
            case "response.web_search_call.in_progress":
                active = true;
                opening = false;
                break;
            case "response.web_search_call.completed":
                active = false;
                completed = true;
                break;
            case "response.web_search_call.failed":
                active = false;
                failed = true;
                break;
            case "response.output_item.added":
            case "response.output_item.done":
                item(evt.optJSONObject("item"), i, 0);
                break;
            case "response.output_text.delta":
            case "response.content_part.added":
                offsets.putIfAbsent(index, length);
                break;
            case "response.output_text.annotation.added":
                cite(evt.optJSONObject("annotation"), offsets.getOrDefault(index, 0));
                break;
            case "response.content_part.done":
                part(evt.optJSONObject("part"), offsets.getOrDefault(index, 0));
                break;
            case "response.completed":
                JSONObject response = evt.optJSONObject("response");
                JSONArray output = response == null ? null : response.optJSONArray("output");
                int base = 0;
                if (output != null)
                    for (int k = 0; k < output.length(); k++)
                        base = item(output.optJSONObject(k), k, base);
                active = false;
                break;
        }
    }

    private int item(JSONObject item, int i, int base) throws JSONException {
        if (item == null) return base;
        if ("web_search_call".equals(item.optString("type"))) {
            String status = item.optString("status");
            active = "in_progress".equals(status) || "searching".equals(status);
            JSONObject action = item.optJSONObject("action");
            opening = action != null && "open_page".equals(action.optString("type"));
            if ("completed".equals(status)) completed = true;
            if ("failed".equals(status)) failed = true;
        }
        if (!"message".equals(item.optString("type"))) return base;
        JSONArray content = item.optJSONArray("content");
        if (content != null)
            for (int j = 0; j < content.length(); j++) {
                JSONObject p = content.optJSONObject(j);
                if (p == null) continue;
                int start = offsets.getOrDefault(((long) i << 32) + j, base);
                part(p, start);
                base = start + p.optString("text", "").length();
            }
        return base;
    }

    private void part(JSONObject part, int offset) throws JSONException {
        JSONArray a = part == null ? null : part.optJSONArray("annotations");
        if (a != null)
            for (int i = 0; i < a.length() && i < 100; i++) cite(a.optJSONObject(i), offset);
    }

    private void cite(JSONObject a, int offset) throws JSONException {
        if (a == null || !"url_citation".equals(a.optString("type")) || refs.size() >= 100) return;
        String url = a.optString("url");
        if (!link(url)) return;
        String title = a.optString("title", "").replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        if (title.length() > 180) title = title.substring(0, 180);
        int start = a.optInt("start_index", -1), end = a.optInt("end_index", -1);
        if (start < 0 || end < start || end > 1000000) {
            start = -1;
            end = -1;
        } else {
            start += offset;
            end += offset;
        }
        refs.put(
                end + " " + url,
                obj(
                        "type",
                        "url_citation",
                        "url",
                        url,
                        "title",
                        title,
                        "start_index",
                        start,
                        "end_index",
                        end));
    }

    JSONArray citations() {
        JSONArray a = new JSONArray();
        for (JSONObject ref : refs.values()) a.put(ref);
        return a;
    }

    static JSONArray clean(JSONArray in) throws JSONException {
        WebSearch check = new WebSearch(Mode.OFF);
        for (int i = 0; i < in.length() && i < 100; i++) check.cite(in.optJSONObject(i), 0);
        return check.citations();
    }

    // Keep service offsets relative to the original text. Do not edit code or delete prose.
    static String inline(String text, JSONArray citations) {
        if (citations == null || citations.length() == 0) return text;
        TreeMap<Integer, String> marks = new TreeMap<>();
        Map<String, Integer> ids = new LinkedHashMap<>();
        for (int i = 0; i < citations.length(); i++) {
            JSONObject a = citations.optJSONObject(i);
            if (a == null) continue;
            String url = a.optString("url");
            if (!link(url)) continue;
            if (!ids.containsKey(url)) ids.put(url, ids.size() + 1);
            int end = a.optInt("end_index", -1);
            if (end < 0 || end > text.length()) continue;
            if (end > 0 && end < text.length() && Character.isLowSurrogate(text.charAt(end))) end++;
            String suffix =
                    " [来源 "
                            + ids.get(url)
                            + "]("
                            + url.replace("(", "%28").replace(")", "%29")
                            + ")";
            marks.put(end, marks.getOrDefault(end, "") + suffix);
        }
        if (marks.isEmpty()) return text;
        // Keep links outside fenced code, formulas and inline code, even on unusual offsets.
        StringBuilder out = new StringBuilder();
        String fence = "";
        int start = 0;
        for (int end : marks.keySet()) {
            for (int p = start; p < end; p++) {
                if (p == 0 || text.charAt(p - 1) == '\n') {
                    int x = p;
                    while (x < text.length() && (text.charAt(x) == ' ' || text.charAt(x) == '\t'))
                        x++;
                    if (!fence.isEmpty()) {
                        if (text.startsWith(fence, x)) fence = "";
                    } else if (text.startsWith("~~~", x)) fence = "~~~";
                    else if (text.startsWith("```", x)) fence = "```";
                    else if (text.startsWith("$$", x)) fence = "$$";
                    else if (text.startsWith("\\[", x)) fence = "\\]";
                }
            }
            out.append(text, start, end);
            int line = text.lastIndexOf('\n', end - 1) + 1;
            String prefix = text.substring(line, end);
            if (fence.isEmpty()
                    && prefix.indexOf((char) 96) < 0
                    && !prefix.contains("~~~")
                    && !prefix.contains("$$")
                    && !prefix.contains("\\]")) out.append(marks.get(end));
            start = end;
        }
        return out.append(text, start, text.length()).toString();
    }
}
