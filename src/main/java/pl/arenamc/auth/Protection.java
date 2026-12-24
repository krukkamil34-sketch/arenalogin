package pl.arenamc.auth;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class Protection implements Listener {
    private static final Set<String> ALLOWED = Set.of("login", "l", "register", "reg", "pin");
    private final ArenaAuth plugin;
    // chat jest asynchroniczny, więc trzymamy osobny, bezpieczny wątkowo zbiór
    private final Set<UUID> chatAllowed = ConcurrentHashMap.newKeySet();

    Protection(ArenaAuth plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Set<UUID> ok = new HashSet<>();
            Bukkit.getOnlinePlayers().stream().filter(p -> !plugin.locked(p)).forEach(p -> ok.add(p.getUniqueId()));
            chatAllowed.retainAll(ok);
            chatAllowed.addAll(ok);
        }, 1L, 5L);
    }

    private void block(Entity e, Cancellable event) {
        if (e instanceof Player p && plugin.locked(p)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void preLogin(AsyncPlayerPreLoginEvent e) {
        String name = e.getName();
        Store.Account a = plugin.store.get(name);
        String key = null;
        String[] replace = {};
        if (!name.matches(plugin.getConfig().getString("name-regex", "^[A-Za-z0-9_]{3,16}$"))) key = "bad-name";
        else if (plugin.isLockedOut(name, e.getAddress().getHostAddress())) key = "locked";
        else if (a != null && !a.name.equals(name) && e.getUniqueId().version() != 4) {
            key = "bad-case";
            replace = new String[]{"name", a.name};
        }
        if (key != null) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, plugin.message(key, replace));
    }

    // blokuje wyrzucenie gracza przez drugie połączenie z tym samym nickiem
    @EventHandler
    public void connect(AsyncPlayerPreLoginEvent e) {
        String lower = e.getName().toLowerCase(Locale.ROOT);
        try {
            boolean online = Bukkit.getScheduler().callSyncMethod(plugin, () -> Bukkit.getOnlinePlayers().stream()
                    .anyMatch(p -> p.getName().toLowerCase(Locale.ROOT).equals(lower))).get();
            if (online) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, plugin.message("online"));
        } catch (Exception ex) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, plugin.message("online"));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void join(PlayerJoinEvent e) { plugin.start(e.getPlayer()); }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        chatAllowed.remove(e.getPlayer().getUniqueId());
        plugin.end(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void command(PlayerCommandPreprocessEvent e) {
        if (!plugin.locked(e.getPlayer())) return;
        String cmd = e.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT);
        if (cmd.startsWith("arenaauth:")) cmd = cmd.substring(10);
        if (!ALLOWED.contains(cmd)) {
            e.setCancelled(true);
            plugin.send(e.getPlayer(), "blocked");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void chat(AsyncChatEvent e) {
        if (!chatAllowed.contains(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void move(PlayerMoveEvent e) {
        if (!plugin.locked(e.getPlayer())) return;
        Location from = e.getFrom(), to = e.getTo();
        boolean moved = from.getX() != to.getX() || from.getZ() != to.getZ() || to.getY() > from.getY();
        if (!moved) return;
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        e.setTo(back);
    }

    @EventHandler(priority = EventPriority.LOWEST) public void a(PlayerInteractEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void b(PlayerInteractEntityEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void c(PlayerInteractAtEntityEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void d(BlockBreakEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void f(BlockPlaceEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void g(PlayerDropItemEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void h(EntityPickupItemEvent e) { block(e.getEntity(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void i(InventoryClickEvent e) { block(e.getWhoClicked(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void j(InventoryDragEvent e) { block(e.getWhoClicked(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void k(InventoryOpenEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void m(PlayerSwapHandItemsEvent e) { block(e.getPlayer(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void n(FoodLevelChangeEvent e) { block(e.getEntity(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void o(EntityTargetLivingEntityEvent e) { block(e.getTarget(), e); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void damage(EntityDamageEvent e) {
        block(e.getEntity(), e);
        if (e instanceof EntityDamageByEntityEvent by) block(by.getDamager(), e);
    }
}
