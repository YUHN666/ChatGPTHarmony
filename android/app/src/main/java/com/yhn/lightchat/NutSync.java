package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.json.*;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.*;

/** Each device owns one encrypted index with a small active batch. Sealed batches are immutable. */
final class NutSync {
    interface Store {
        byte[] get(String name) throws Exception;

        void put(String name, byte[] bytes) throws Exception;
    }

    static final class Issue extends IOException {
        Issue(String message) {
            super(message);
        }
    }

    private final Store store;
    private final JSONObject cfg;
    private final byte[] key;
    private final String prefix;
    private final String slot;
    private final String owner;
    private static final int BATCH = 64 * 1024;

    NutSync(Store store, JSONObject cfg) throws Exception {
        this.store = store;
        this.cfg = cfg;
        key = bin(cfg.getString("key"));
        prefix = "lc-" + ChatSync.id(cfg.getString("space")) + "-";
        slot = cfg.getString("slot");
        if (!slot.equals("phone") && !slot.equals("tablet")) throw new JSONException("slot");
        owner = cfg.getString("owner");
    }

    static String space(String subject) throws Exception {
        if (subject.isEmpty()) throw new GeneralSecurityException();
        return challenge("LightChat/nut/1/" + subject);
    }

    // Login subjects may differ across installations. Pair explicitly into a new namespace.
    // Never use the email alone as a public file identifier or reuse a legacy encryption key.
    static JSONObject paired(JSONObject source, String email, char[] password) throws Exception {
        String identity = email.trim().toLowerCase(Locale.ROOT);
        if (identity.indexOf('@') <= 0 || identity.endsWith("@"))
            throw new Issue("未获得 ChatGPT 登录邮箱，无法按邮箱配对。");
        byte[] key = ChatSync.derive(password, "nut/2/" + identity);
        try {
            JSONObject cfg =
                    obj(
                            "provider",
                            "nut",
                            "paired",
                            true,
                            "space",
                            challenge("LightChat/nut/2/" + b64(key)),
                            "key",
                            b64(key));
            // Revisions and peer visibility belong to the old namespace.
            for (String field :
                    new String[] {"slot", "owner", "user", "appPassword", "auto", "replace"})
                if (source.has(field)) cfg.put(field, source.get(field));
            return cfg;
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    static boolean sawPeer(JSONObject cfg) {
        return cfg.has("phone".equals(cfg.optString("slot")) ? "seen_tablet" : "seen_phone");
    }

    static String status(JSONObject cfg, int count) {
        if (sawPeer(cfg)) return "已读取另一台设备，本机共 " + count + " 个对话";
        String peer = "phone".equals(cfg.optString("slot")) ? "平板" : "手机";
        return "本机 " + count + " 个对话，尚未读到" + peer + "文件";
    }

    private JSONObject read(String name) throws Exception {
        byte[] raw = store.get(prefix + name + ".bin");
        if (raw == null) return null;
        JSONObject data = ChatSync.unseal(raw, key);
        if (data.getInt("v") != 1 || !name.equals(data.getString("name")))
            throw new GeneralSecurityException();
        return data;
    }

    private void write(String name, JSONObject doc) throws Exception {
        doc.put("v", 1).put("name", name);
        store.put(prefix + name + ".bin", ChatSync.seal(doc, key));
    }

    private static JSONObject blank() throws JSONException {
        return obj(
                "index",
                new JSONObject(),
                "tail",
                new JSONObject(),
                "paths",
                new JSONArray(),
                "removedTurns",
                new JSONObject());
    }

    private static List<String> keys(JSONObject o) {
        List<String> list = new ArrayList<>();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) list.add(it.next());
        return list;
    }

    private static void collect(JSONObject threads, Map<String, JSONArray> pairs)
            throws JSONException {
        JSONArray list = threads.getJSONArray("threads");
        for (int i = 0; i < list.length(); i++) {
            JSONArray msgs = list.getJSONObject(i).getJSONArray("messages");
            for (int j = 1; j < msgs.length(); j += 2) {
                JSONObject a = msgs.getJSONObject(j);
                pairs.put(
                        a.getString("turnId"),
                        new JSONArray().put(msgs.getJSONObject(j - 1)).put(a));
            }
        }
    }

    private static JSONArray paths(JSONArray rows) throws JSONException {
        JSONArray result = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            JSONArray ids = new JSONArray(), messages = row.getJSONArray("messages");
            for (int j = 1; j < messages.length(); j += 2)
                ids.put(messages.getJSONObject(j).getString("turnId"));
            result.put(
                    obj(
                            "title",
                            row.getString("title"),
                            "changed",
                            row.getLong("changed"),
                            "ids",
                            ids));
        }
        return result;
    }

    // Work on a private copy. Callers commit only after the exchange succeeds.
    void exchange(JSONObject library) throws Exception {
        JSONObject local = ChatSync.portable(library);
        Map<String, JSONArray> pairs = new HashMap<>();
        collect(local, pairs);
        Set<String> tips = new HashSet<>();
        JSONArray existing = local.getJSONArray("threads");
        for (int i = 0; i < existing.length(); i++)
            tips.add(ChatSync.tip(existing.getJSONObject(i)));
        JSONObject mine = null, removed = new JSONObject();
        Map<String, String> locations = new HashMap<>();
        List<JSONObject> refs = new ArrayList<>();
        String previous = "";
        boolean claim = false;
        for (String which : new String[] {"phone", "tablet"}) {
            JSONObject head = read(which);
            String seen = "seen_" + which;
            if (head == null) {
                if (cfg.has(seen)) throw new Issue("坚果云同步索引缺失，已暂停写入。请检查 LightChat 文件夹或恢复云端文件。");
                if (which.equals(slot)) {
                    mine = blank();
                    claim = true;
                }
                continue;
            }
            long revision = head.getLong("revision");
            if (revision < cfg.optLong(seen)) throw new Issue("坚果云返回了旧版本，请稍后重试。");
            cfg.put(seen, revision);
            if (which.equals(slot)) {
                mine = head;
                previous = head.getString("stamp");
                if (!owner.equals(head.getString("owner"))) {
                    if (!cfg.optBoolean("replace"))
                        throw new Issue("此设备位置已被使用。请选择另一位置，换机时请先停用旧设备再勾选接替。");
                    claim = true;
                }
            }
            JSONObject index = head.getJSONObject("index"), tail = head.getJSONObject("tail");
            for (String id : keys(index))
                locations.put(ChatSync.id(id), ChatSync.id(index.getString(id)));
            for (String id : keys(tail)) {
                locations.put(ChatSync.id(id), "");
                pairs.putIfAbsent(id, tail.getJSONArray(id));
            }
            for (String id : keys(head.getJSONObject("removedTurns")))
                removed.put(ChatSync.id(id), true);
            JSONArray paths = head.getJSONArray("paths");
            for (int i = 0; i < paths.length(); i++) refs.add(paths.getJSONObject(i));
        }
        if (cfg.optBoolean("paired") && slot.equals("tablet") && !cfg.has("seen_phone")) {
            throw new Issue("未找到配对的手机文件。请先在手机按邮箱配对，再核对登录邮箱、坚果云账号和同步口令。");
        }
        boolean dirty = claim;
        for (String id : keys(local.getJSONObject("removedTurns"))) {
            if (!removed.has(id)) dirty = true;
            removed.put(id, true);
        }

        // Read old batches only for turns that this device doesn't already have.
        JSONArray incoming = new JSONArray();
        Set<String> loaded = new HashSet<>();
        long size = 0;
        for (JSONObject ref : refs) {
            JSONArray ids = ref.getJSONArray("ids"), messages = new JSONArray();
            String tip = ids.getString(ids.length() - 1);
            if (removed.has(tip) || !tips.add(tip)) continue;
            for (int i = 0; i < ids.length(); i++) {
                String id = ChatSync.id(ids.getString(i));
                if (!locations.containsKey(id)) throw new Issue("同步索引尚未完整，请稍后重试。");
                if (!pairs.containsKey(id)) {
                    String name = locations.get(id);
                    if (!loaded.add(name)) throw new GeneralSecurityException();
                    JSONObject block = read(name);
                    if (block == null) throw new Issue("坚果云缺少历史数据块，请稍后重试或恢复云端文件。");
                    JSONObject data = block.getJSONObject("pairs");
                    for (String turn : keys(data))
                        if (name.equals(locations.get(turn)))
                            pairs.putIfAbsent(turn, data.getJSONArray(turn));
                }
                JSONArray pair = pairs.get(id);
                if (pair == null
                        || pair.length() != 2
                        || !id.equals(pair.getJSONObject(1).getString("turnId")))
                    throw new GeneralSecurityException();
                size += pair.toString().getBytes(UTF_8).length;
                if (size > 2L * ChatSync.LIMIT_BYTES) throw new IOException("size");
                messages.put(pair.getJSONObject(0)).put(pair.getJSONObject(1));
            }
            incoming.put(
                    obj(
                            "title",
                            ref.getString("title"),
                            "changed",
                            ref.getLong("changed"),
                            "messages",
                            messages));
        }
        ChatSync.merge(
                library, ChatSync.portable(obj("threads", incoming, "removedTurns", removed)));
        JSONObject merged = ChatSync.portable(library);
        if (merged.toString().getBytes(UTF_8).length > ChatSync.LIMIT_BYTES - 36)
            throw new IOException("size");
        Map<String, JSONArray> live = new HashMap<>();
        collect(merged, live);
        JSONObject tail = mine.getJSONObject("tail");
        for (Map.Entry<String, JSONArray> e : live.entrySet())
            if (!locations.containsKey(e.getKey())) {
                tail.put(e.getKey(), e.getValue());
                dirty = true;
            }
        if (dirty) {
            // Recheck the writer before publishing. Never overwrite the other slot.
            JSONObject current = read(slot);
            if (current == null
                    ? !previous.isEmpty()
                    : !previous.equals(current.getString("stamp")))
                throw new Issue("坚果云记录刚刚发生变化，请重新同步。");
            if (tail.toString().getBytes(UTF_8).length >= BATCH) {
                String batch = random();
                write(batch, obj("pairs", tail));
                JSONObject index = mine.getJSONObject("index");
                for (String id : keys(tail)) index.put(id, batch);
                mine.put("tail", new JSONObject());
            }
            long revision = mine.optLong("revision") + 1;
            mine.put("paths", paths(merged.getJSONArray("threads")))
                    .put("removedTurns", removed)
                    .put("revision", revision)
                    .put("owner", owner)
                    .put("stamp", random());
            write(slot, mine);
            if (claim) {
                JSONObject saved = read(slot);
                if (saved == null || !mine.getString("stamp").equals(saved.getString("stamp")))
                    throw new Issue("无法确认坚果云写入结果，请检查文件夹权限并重试。");
            }
            cfg.put("seen_" + slot, revision);
        }
        cfg.remove("replace");
        cfg.put("last", System.currentTimeMillis());
    }
}
