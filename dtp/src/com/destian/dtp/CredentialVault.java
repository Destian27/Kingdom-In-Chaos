package com.destian.dtp;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * v1.1.6: menyimpan nama pengguna + kata sandi akun DTP secara TERENKRIPSI (AES-GCM, kunci di Android Keystore,
 * tidak bisa diekspor) agar sesi yang hilang/kedaluwarsa bisa dipulihkan otomatis (login ulang tanpa mengetik).
 * Dihapus saat Keluar / Ganti Akun. Bila Keystore tidak tersedia, tidak ada yang disimpan (tidak pernah plaintext).
 */
final class CredentialVault {
    private static final String PREFS = "kic_vault_v1";
    private static final String ALIAS = "kic_dtp_vault_key_v1";
    private static final String K_USER = "u";
    private static final String K_PASS = "p";

    private CredentialVault() { }

    static void save(Context context, String user, String pass) {
        if (context == null || user == null || user.isEmpty() || pass == null || pass.isEmpty()) return;
        try {
            SharedPreferences.Editor e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
            e.putString(K_USER, encrypt(user)).putString(K_PASS, encrypt(pass)).apply();
        } catch (Exception ignored) { }
    }

    /** @return {nama, kata sandi} atau null bila tidak ada / gagal didekripsi. */
    static String[] load(Context context) {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String u = p.getString(K_USER, null), s = p.getString(K_PASS, null);
            if (u == null || s == null) return null;
            String user = decrypt(u), pass = decrypt(s);
            return user.isEmpty() || pass.isEmpty() ? null : new String[]{user, pass};
        } catch (Exception e) {
            return null;
        }
    }

    static void clear(Context context) {
        try { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit(); } catch (RuntimeException ignored) { }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }

    private static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private static String decrypt(String b64) throws Exception {
        byte[] all = Base64.decode(b64, Base64.NO_WRAP);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
        return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
    }
}
