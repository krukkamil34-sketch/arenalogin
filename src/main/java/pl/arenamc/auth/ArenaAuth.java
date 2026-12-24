package pl.arenamc.auth;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class ArenaAuth extends JavaPlugin {
    enum Stage { PASSWORD, PIN, DONE }

    static final class Session {
        Stage stage = Stage.PASSWORD;
        BossBar bar;
        int seconds;
        boolean busy, premium;
    }

    private static final class Fails {
        int count;
        long until;
    }

    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.builder().character('&').hexColors().build();

    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<String, Fails> fails = new ConcurrentHashMap<>();
    private final Set<String> fastLoginVerified = ConcurrentHashMap.newKeySet();
    Store store;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new Store(getDataFolder());
        getServer().getPluginManager().registerEvents(new Protection(this), this);
        if (getConfig().getBoolean("premium-auto-login")) hookFastLogin();
        getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
        Bukkit.getOnlinePlayers().forEach(this::start);
    }

    @Override
    public void onDisable() {
        sessions.forEach((id, s) -> {
            Player p = Bukkit.getPlayer(id);
            if (p != null && s.bar != null) p.hideBossBar(s.bar);
        });
    }

    // ---------- teksty ----------
    static Component color(String s) {
        return LEGACY.deserialize(s.replaceAll("<#([A-Fa-f0-9]{6})>", "&#$1"));
    }

    private String text(String path) { return getConfig().getString(path, path); }

    Component message(String key, String... replace) {
        String m = text("messages." + key);
        for (int i = 0; i + 1 < replace.length; i += 2) m = m.replace("{" + replace[i] + "}", replace[i + 1]);
        return color(text("prefix") + text("separator") + m);
    }

    void send(CommandSender to, String key, String... replace) { to.sendMessage(message(key, replace)); }

    private void title(Player p, String sub) {
        p.showTitle(Title.title(color(text("titles.main")), color(text("titles." + sub)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(500))));
    }

    // ---------- sesje ----------
    Session session(Player p) { return sessions.get(p.getUniqueId()); }

    boolean locked(Player p) {
        if (p.hasMetadata("NPC")) return false;
        Session s = session(p);
        return s == null || s.stage != Stage.DONE;
    }

    private static String key(String name, String ip) { return name.toLowerCase(Locale.ROOT) + "|" + ip; }

    private static String key(Player p) {
        return key(p.getName(), p.getAddress() == null ? "?" : p.getAddress().getAddress().getHostAddress());
    }

    boolean isLockedOut(String name, String ip) {
        Fails f = fails.get(key(name, ip));
        return f != null && f.until > System.currentTimeMillis();
    }

    void start(Player p) {
        Session s = new Session();
        sessions.put(p.getUniqueId(), s);
        s.seconds = getConfig().getInt("timeout-seconds", 60);

        // UUID w wersji 4 = konto potwierdzone przez Mojang (online-mode lub zaufane proxy)
        boolean premium = getConfig().getBoolean("premium-auto-login")
                && (p.getUniqueId().version() == 4
                || fastLoginVerified.contains(p.getName().toLowerCase(Locale.ROOT)));
        if (premium) {
            premiumLogin(p);
            return;
        }
        s.bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        p.showBossBar(s.bar);
        updateBar(s);
        prompt(p, s);
    }

    void end(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        if (s != null && s.bar != null) p.hideBossBar(s.bar);
        fastLoginVerified.remove(p.getName().toLowerCase(Locale.ROOT));
    }

    private void premiumLogin(Player p) {
        Session s = session(p);
        if (s == null || s.stage != Stage.PASSWORD) return;
        s.premium = true;
        Store.Account a = store.create(p.getName());
        a.premium = true;
        store.save();
        send(p, "premium");
        passwordPassed(p, s);
    }

    private void passwordPassed(Player p, Session s) {
        fails.remove(key(p));
        if (p.hasPermission("arenaauth.admin")) {
            s.stage = Stage.PIN;
            if (s.bar == null) {
                s.bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
                p.showBossBar(s.bar);
            }
            s.seconds = getConfig().getInt("timeout-seconds", 60);
            updateBar(s);
            prompt(p, s);
        } else {
            finish(p, s);
        }
    }

    private void finish(Player p, Session s) {
        s.stage = Stage.DONE;
        fails.remove(key(p));
        if (s.bar != null) p.hideBossBar(s.bar);
        if (!s.premium) send(p, "success");
        title(p, "success");
        p.updateCommands();
    }

    private void prompt(Player p, Session s) {
        Store.Account a = store.get(p.getName());
        if (s.stage == Stage.PIN) {
            send(p, a == null || a.pin == null ? "pin-set" : "pin");
            title(p, "pin");
        } else if (a != null && a.password == null) {
            send(p, "premium-wait");
        } else {
            String k = a == null ? "register" : "login";
            send(p, k);
            title(p, k);
        }
    }

    private void updateBar(Session s) {
        int max = Math.max(1, getConfig().getInt("timeout-seconds", 60));
        s.bar.progress(Math.max(0f, Math.min(1f, (float) s.seconds / max)));
        s.bar.name(color(text("titles.bossbar").replace("{time}", String.valueOf(s.seconds))));
    }

    private void tick() {
        for (Player p : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            Session s = session(p);
            if (s == null || s.stage == Stage.DONE) continue;
            if (--s.seconds <= 0) {
                p.kick(message("timeout"));
                continue;
            }
            updateBar(s);
            if (s.seconds % 10 == 0) prompt(p, s);
        }
    }

    private void fail(Player p, String messageKey) {
        Fails f = fails.computeIfAbsent(key(p), k -> new Fails());
        int max = getConfig().getInt("max-attempts", 3);
        if (++f.count >= max) {
            f.count = 0;
            f.until = System.currentTimeMillis() + getConfig().getLong("lockout-minutes", 5) * 60_000L;
            p.kick(message("locked"));
        } else {
            send(p, messageKey, "left", String.valueOf(max - f.count));
        }
    }

    /** Liczy hash poza głównym wątkiem, a wynik obsługuje na głównym. */
    private <T> void async(Player p, Session s, java.util.function.Supplier<T> work, java.util.function.Consumer<T> then) {
        s.busy = true;
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            T result = work.get();
            Bukkit.getScheduler().runTask(this, () -> {
                s.busy = false;
                if (p.isOnline() && session(p) == s) then.accept(result);
            });
        });
    }

    // ---------- komendy ----------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equals("auth")) return admin(sender, args);
        if (!(sender instanceof Player p)) return true;
        Session s = session(p);
        if (s == null) return true;
        if (s.busy) { send(p, "busy"); return true; }
        Store.Account a = store.get(p.getName());

        switch (cmd.getName()) {
            case "register" -> {
                if (s.stage != Stage.PASSWORD || a != null) { prompt(p, s); return true; }
                if (args.length != 2) { send(p, "register"); return true; }
                if (!args[0].equals(args[1])) { send(p, "mismatch"); return true; }
                if (tooShort(p, args[0])) return true;
                async(p, s, () -> Store.hash(args[0]), hash -> {
                    store.create(p.getName()).password = hash;
                    store.save();
                    passwordPassed(p, s);
                });
            }
            case "login" -> {
                if (s.stage != Stage.PASSWORD || a == null || a.password == null) { prompt(p, s); return true; }
                if (args.length != 1) { send(p, "login"); return true; }
                async(p, s, () -> Store.verify(args[0], a.password), ok -> {
                    if (s.stage != Stage.PASSWORD) return;
                    if (ok) passwordPassed(p, s); else fail(p, "wrong-password");
                });
            }
            case "pin" -> {
                if (s.stage != Stage.PIN || a == null) { if (s.stage != Stage.DONE) prompt(p, s); return true; }
                boolean setting = a.pin == null;
                if (args.length != (setting ? 2 : 1)) { prompt(p, s); return true; }
                if (!args[0].matches("\\d{4,8}")) { send(p, "bad-pin"); return true; }
                if (setting) {
                    if (!args[0].equals(args[1])) { send(p, "mismatch"); return true; }
                    async(p, s, () -> Store.hash(args[0]), hash -> {
                        a.pin = hash;
                        store.save();
                        finish(p, s);
                    });
                } else {
                    async(p, s, () -> Store.verify(args[0], a.pin), ok -> {
                        if (ok) finish(p, s); else fail(p, "wrong-pin");
                    });
                }
            }
            case "changepassword" -> {
                if (s.stage != Stage.DONE || a == null || a.password == null || args.length != 2) return false;
                if (tooShort(p, args[1])) return true;
                async(p, s, () -> Store.verify(args[0], a.password) ? Store.hash(args[1]) : null, hash -> {
                    if (hash == null) { fail(p, "wrong-password"); return; }
                    a.password = hash;
                    store.save();
                    send(p, "changed");
                });
            }
            default -> { return false; }
        }
        return true;
    }

    private boolean tooShort(Player p, String password) {
        int min = getConfig().getInt("min-password-length", 6);
        if (password.length() >= min) return false;
        send(p, "short-password", "min", String.valueOf(min));
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            sender.sendMessage(color("&aPrzeładowano konfigurację."));
            return true;
        }
        if (args.length != 2) return false;
        Store.Account a = store.get(args[1]);
        if (a == null) { sender.sendMessage(color("&cNie ma takiego konta.")); return true; }
        if (args[0].equalsIgnoreCase("unregister")) {
            store.remove(args[1]);
        } else if (args[0].equalsIgnoreCase("resetpin")) {
            a.pin = null;
            store.save();
        } else {
            return false;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target != null) target.kick(color("&eTwoje konto zostało zresetowane."));
        sender.sendMessage(color("&aGotowe."));
        return true;
    }

    // ---------- FastLogin (opcjonalnie, przez refleksję) ----------
    private void hookFastLogin() {
        Plugin fl = getServer().getPluginManager().getPlugin("FastLogin");
        if (fl == null) return;
        try {
            Object core = fl.getClass().getMethod("getCore").invoke(fl);
            Method setter = Arrays.stream(core.getClass().getMethods())
                    .filter(m -> m.getName().equals("setAuthPluginHook") && m.getParameterCount() == 1)
                    .findFirst().orElseThrow();
            Class<?> type = setter.getParameterTypes()[0];
            Object hook = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, m, args) ->
                    switch (m.getName()) {
                        case "forceLogin", "forceRegister" -> {
                            Player p = (Player) args[0];
                            fastLoginVerified.add(p.getName().toLowerCase(Locale.ROOT));
                            Bukkit.getScheduler().runTask(this, () -> premiumLogin(p));
                            yield true;
                        }
                        case "isRegistered" -> store.get((String) args[0]) != null;
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "ArenaAuthHook";
                        default -> null;
                    });
            setter.invoke(core, hook);
            getLogger().info("Podpięto FastLogin.");
        } catch (Exception e) {
            getLogger().warning("Nie udało się podpiąć FastLogin: " + e);
        }
    }
}
