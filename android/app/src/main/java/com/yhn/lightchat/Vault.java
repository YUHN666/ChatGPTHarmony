package com.yhn.lightchat;

import static java.nio.charset.StandardCharsets.UTF_8;

import android.content.Context;
import android.security.keystore.*;
import android.util.AtomicFile;

import org.json.*;

import java.io.*;
import java.security.*;

import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

// Separate, authenticated records. No key or exported session is bundled with the APK.
final class Vault {
    final File root;
    final SecretKey key;

    Vault(Context c) throws Exception {
        root = c.getNoBackupFilesDir();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        String alias = "lightchat.local.v1";
        if (!ks.containsAlias(alias)) {
            KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            gen.init(
                    new KeyGenParameterSpec.Builder(
                                    alias,
                                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build());
            gen.generateKey();
        }
        key = (SecretKey) ks.getKey(alias, null);
    }

    static String name(String id) throws Exception {
        return Protocol.b64(MessageDigest.getInstance("SHA-256").digest(id.getBytes(UTF_8)));
    }

    synchronized JSONObject read(String id) throws Exception {
        AtomicFile f = new AtomicFile(new File(root, name(id)));
        if (!f.getBaseFile().exists() && !new File(f.getBaseFile() + ".bak").exists())
            return new JSONObject();
        byte[] all = f.readFully();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
        c.updateAAD(id.getBytes(UTF_8));
        return new JSONObject(new String(c.doFinal(all, 12, all.length - 12), UTF_8));
    }

    synchronized void save(String id, JSONObject doc) throws Exception {
        AtomicFile f = new AtomicFile(new File(root, name(id)));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        c.updateAAD(id.getBytes(UTF_8));
        byte[] iv = c.getIV();
        if (iv.length != 12) throw new GeneralSecurityException();
        byte[] body = c.doFinal(doc.toString().getBytes(UTF_8));
        FileOutputStream out = f.startWrite();
        try {
            out.write(iv);
            out.write(body);
            f.finishWrite(out);
        } catch (Exception ex) {
            f.failWrite(out);
            throw ex;
        }
    }

    synchronized void remove(String id) throws Exception {
        new AtomicFile(new File(root, name(id))).delete();
    }
}
