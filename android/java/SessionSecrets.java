package app.local.yandexmusicbld;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Ключи входа не покидают Android Keystore. В настройках лежат только зашифрованные значения. */
final class SessionSecrets {
    private static String alias(String name) {
        if (!"token".equals(name) && !"refresh".equals(name)) throw new IllegalArgumentException();
        return "music.session.v1." + name;
    }

    // Only the opaque Android Keystore handle is shared across requests.
    // Cipher state, decrypted tokens and IVs stay local to each operation.
    private static SecretKey sessionHandle;
    private static synchronized SecretKey resolve(String name) throws Exception {
        String entry = alias(name);
        if (!"token".equals(name)) return (SecretKey) store().getKey(entry, null);
        if (sessionHandle == null) sessionHandle = (SecretKey) store().getKey(entry, null);
        return sessionHandle;
    }
    private static synchronized void invalidate(SecretKey used) {
        if (sessionHandle == used) sessionHandle = null;
    }
    private static KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    static synchronized String seal(String name, String secret) throws Exception {
        String alias = alias(name);
        if (secret == null || secret.isEmpty() || secret.getBytes(StandardCharsets.UTF_8).length > 16384)
            throw new IllegalArgumentException("Invalid session value");
        SecretKey key = (SecretKey) store().getKey(alias, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] ciphertext = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
        if ("token".equals(name)) sessionHandle = key;
        return "v1:" + name + ":" + Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
                + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP);
    }

    // The destination chooses the key. A refresh envelope in the access
    // slot (or the reverse) must never be accepted as a bearer token.
    static String open(String name, String value) throws Exception {
        alias(name);
        if (value == null || value.length() > 22000 || !value.startsWith("v1:" + name + ":")) return null;
        String[] parts = value.split(":", -1);
        if (parts.length != 4 || parts[2].length() != 16) return null;
        byte[] iv, ciphertext;
        try {
            iv = Base64.decode(parts[2], Base64.NO_WRAP);
            ciphertext = Base64.decode(parts[3], Base64.NO_WRAP);
        } catch (IllegalArgumentException badEnvelope) {return null;}
        if (iv.length != 12 || ciphertext.length <= 16 || ciphertext.length > 16400) return null;
        SecretKey key = resolve(name);
        if (key == null) return null;
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (java.security.GeneralSecurityException | java.security.ProviderException failure) {
            invalidate(key);
            throw failure;
        }
    }

    static synchronized void forgetAfterLogout(int expected)throws Exception{
        if(expected!=Net.epoch||Net.signed())return;
        sessionHandle = null;
        forget("token");forget("refresh");
    }
    private static void forget(String name) throws Exception {
        store().deleteEntry(alias(name));
    }
}
