package pl.arenamc.auth;

import org.bukkit.configuration.file.YamlConfiguration;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class Store {
    static final class Account {
        String name, password, pin;
        boolean premium;
    }

    private static final int ITERATIONS = 210_000;
    private final File file;
    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    Store(File folder) {
        file = new File(folder, "data.yml");
        if (!file.exists()) return;
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.load(file);
        } catch (Exception e) {
            // nie startujemy z pustą bazą, bo nadpisalibyśmy konta
            throw new IllegalStateException("Uszkodzony data.yml", e);
        }
        for (String key : y.getKeys(false)) {
            Account a = new Account();
            a.name = y.getString(key + ".name", key);
            a.password = y.getString(key + ".password");
            a.pin = y.getString(key + ".pin");
            a.premium = y.getBoolean(key + ".premium");
            accounts.put(key, a);
        }
    }

    Account get(String name) { return accounts.get(name.toLowerCase(Locale.ROOT)); }

    Account create(String name) {
        return accounts.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> {
            Account a = new Account();
            a.name = name;
            return a;
        });
    }

    void remove(String name) {
        accounts.remove(name.toLowerCase(Locale.ROOT));
        save();
    }

    synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        accounts.forEach((k, a) -> {
            y.set(k + ".name", a.name);
            y.set(k + ".password", a.password);
            y.set(k + ".pin", a.pin);
            y.set(k + ".premium", a.premium);
        });
        try {
            y.save(file);
        } catch (IOException e) {
            throw new IllegalStateException("Nie można zapisać data.yml", e);
        }
    }

    static String hash(String secret) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        Base64.Encoder b = Base64.getEncoder();
        return b.encodeToString(salt) + ":" + b.encodeToString(derive(secret, salt));
    }

    static boolean verify(String secret, String stored) {
        String[] p = stored.split(":");
        Base64.Decoder b = Base64.getDecoder();
        return MessageDigest.isEqual(derive(secret, b.decode(p[0])), b.decode(p[1]));
    }

    private static byte[] derive(String secret, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
