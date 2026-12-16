package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.json.*;

import java.io.*;
import java.security.*;
import java.util.*;

import javax.crypto.*;
import javax.crypto.spec.*;

/** Portable encrypted chat format. No session, local preferences or attachment data. */
final class ChatSync {
    static final int LIMIT_BYTES = 16 * 1024 * 1024;
    private static final byte[] MAGIC = "LCCHAT01".getBytes(UTF_8);
    private static final String TURN = "turnId";
    private static final String REMOVED = "removedTurns";

    // A verified OpenAI subject, unlike the OAuth client ID, can be shared across installs.
    static byte[] derive(char[] password, String subject) throws Exception {
        if (subject.isEmpty() || password.length < 12) throw new GeneralSecurityException();
        byte[] salt =
                MessageDigest.getInstance("SHA-256")
                        .digest(("LightChat/1/" + subject).getBytes(UTF_8));
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    static byte[] encrypt(JSONObject library, byte[] key) throws Exception {
        return seal(portable(library), key);
    }

    static byte[] seal(JSONObject data, byte[] key) throws Exception {
        byte[] raw = data.toString().getBytes(UTF_8);
        if (raw.length > LIMIT_BYTES - 36) throw new IOException("size");
        byte[] nonce = new byte[12];
        rng.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
                Cipher.ENCRYPT_MODE,
                new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce));
        cipher.updateAAD(MAGIC);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(MAGIC);
        out.write(nonce);
        out.write(cipher.doFinal(raw));
        return out.toByteArray();
    }

    static JSONObject decrypt(byte[] data, byte[] key) throws Exception {
        JSONObject doc = unseal(data, key);
        if (doc.getInt("version") != 1) throw new IOException("version");
        return portable(doc);
    }

    static JSONObject unseal(byte[] data, byte[] key) throws Exception {
        if (data.length < 36
                || data.length > LIMIT_BYTES
                || !Arrays.equals(MAGIC, Arrays.copyOf(data, 8)))
            throw new GeneralSecurityException();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(
                Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, data, 8, 12));
        c.updateAAD(MAGIC);
        String raw = new String(c.doFinal(data, 20, data.length - 20), UTF_8);
        return new JSONObject(raw);
    }

    // Migrate existing chats once. Each assistant answer identifies an immutable turn.
    static boolean prepare(JSONObject library) throws JSONException {
        boolean changed = false;
        JSONArray threads = library.getJSONArray("threads");
        long now = System.currentTimeMillis();
        for (int i = 0; i < threads.length(); i++) {
            JSONObject row = threads.getJSONObject(i);
            if (!row.has("changed")) {
                row.put("changed", now - i);
                changed = true;
            }
            JSONArray messages = row.getJSONArray("messages");
            for (int j = 1; j < messages.length(); j += 2) {
                JSONObject a = messages.getJSONObject(j);
                if (!a.has(TURN)) {
                    a.put(TURN, random());
                    changed = true;
                }
            }
        }
        return changed;
    }

    static void stamp(JSONObject item) throws JSONException {
        item.put("changed", System.currentTimeMillis());
        JSONArray messages = item.getJSONArray("messages");
        messages.getJSONObject(messages.length() - 1).put(TURN, random());
    }

    static String tip(JSONObject item) {
        if (item == null) return "";
        JSONArray m = item.optJSONArray("messages");
        return m.optJSONObject(m.length() - 1).optString(TURN);
    }

    static boolean contains(JSONObject item, String turn) {
        if (turn.isEmpty()) return false;
        JSONArray m = item.optJSONArray("messages");
        for (int i = 1; i < m.length(); i += 2)
            if (turn.equals(m.optJSONObject(i).optString(TURN))) return true;
        return false;
    }

    static void forget(JSONObject library, JSONObject item) throws JSONException {
        JSONObject deleted = library.optJSONObject(REMOVED);
        if (deleted == null) {
            deleted = new JSONObject();
            library.put(REMOVED, deleted);
        }
        JSONArray m = item.getJSONArray("messages");
        for (int i = 1; i < m.length(); i += 2)
            deleted.put(m.getJSONObject(i).getString(TURN), true);
    }

    static String id(String value) throws JSONException {
        if (!value.matches("[A-Za-z0-9_-]{43}")) throw new JSONException("turn");
        return value;
    }

    static JSONObject portable(JSONObject library) throws JSONException {
        JSONArray threads = library.getJSONArray("threads"), out = new JSONArray();
        for (int i = 0; i < threads.length(); i++) {
            JSONObject row = threads.getJSONObject(i);
            JSONArray messages = row.getJSONArray("messages"), safe = new JSONArray();
            if (messages.length() == 0 || messages.length() % 2 != 0)
                throw new JSONException("pair");
            for (int j = 0; j < messages.length(); j++) {
                JSONObject m = messages.getJSONObject(j);
                String role = j % 2 == 0 ? "user" : "assistant";
                if (!role.equals(m.getString("role"))) throw new JSONException("role");
                JSONObject clean = obj("role", role, "content", m.getString("content"));
                if (j % 2 == 1) {
                    clean.put(TURN, id(m.getString(TURN)));
                    JSONArray refs = m.optJSONArray("citations");
                    if (refs != null) clean.put("citations", WebSearch.clean(refs));
                    for (String name : new String[] {"model", "effort", "summary", "webStatus"})
                        if (m.has(name)) clean.put(name, m.getString(name));
                    if (m.has("first")) clean.put("first", m.optLong("first"));
                    JSONObject usage = m.optJSONObject("usage");
                    if (usage != null)
                        clean.put(
                                "usage",
                                obj(
                                        "input_tokens",
                                        usage.optLong("input_tokens"),
                                        "output_tokens",
                                        usage.optLong("output_tokens")));
                }
                safe.put(clean);
            }
            out.put(
                    obj(
                            "title",
                            row.getString("title"),
                            "changed",
                            row.getLong("changed"),
                            "messages",
                            safe));
        }
        JSONObject removed = new JSONObject(), old = library.optJSONObject(REMOVED);
        if (old != null)
            for (Iterator<String> it = old.keys(); it.hasNext(); ) removed.put(id(it.next()), true);
        return obj("version", 1, "threads", out, REMOVED, removed);
    }

    // Union by turn ID. Keep every distinct leaf, so concurrent replies become separate
    // conversations. A deletion only suppresses tips the deleting device had seen.
    static void merge(JSONObject local, JSONObject remote) throws JSONException {
        JSONObject removed = local.optJSONObject(REMOVED);
        if (removed == null) {
            removed = new JSONObject();
            local.put(REMOVED, removed);
        }
        JSONObject tombstones = remote.getJSONObject(REMOVED);
        for (Iterator<String> it = tombstones.keys(); it.hasNext(); ) removed.put(it.next(), true);
        Map<String, JSONObject> leaves = new LinkedHashMap<>();
        Set<String> ancestors = new HashSet<>();
        for (JSONObject doc : Arrays.asList(local, remote)) {
            JSONArray list = doc.getJSONArray("threads");
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                JSONArray m = item.getJSONArray("messages");
                for (int j = 1; j < m.length() - 1; j += 2)
                    ancestors.add(m.getJSONObject(j).getString(TURN));
                String tip = tip(item);
                if (!removed.has(tip)) leaves.putIfAbsent(tip, item);
            }
        }
        for (String ancestor : ancestors) leaves.remove(ancestor);
        List<JSONObject> sorted = new ArrayList<>(leaves.values());
        sorted.sort(
                (a, b) -> {
                    int cmp = Long.compare(b.optLong("changed"), a.optLong("changed"));
                    return cmp == 0 ? tip(a).compareTo(tip(b)) : cmp;
                });
        JSONArray result = new JSONArray();
        for (JSONObject item : sorted) result.put(item);
        local.put("threads", result);
    }
}
