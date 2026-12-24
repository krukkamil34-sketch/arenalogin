package pl.arenamc.proxy;

import com.google.inject.Inject;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.plugin.Plugin;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Nick premium -> wymuszona weryfikacja Mojang. Pozostałe wchodzą jako non-premium. */
@Plugin(id = "arenaauth", name = "ArenaAuth-Velocity", version = "1.0.0")
public final class ArenaAuthVelocity {
    private record Cached(boolean premium, long until) {}

    private final Logger logger;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Inject
    public ArenaAuthVelocity(Logger logger) {
        this.logger = logger;
    }

    @Subscribe
    public EventTask preLogin(PreLoginEvent event) {
        return EventTask.async(() -> {
            if (!event.getResult().isAllowed()) return;
            String name = event.getUsername();
            if (!name.matches("^[A-Za-z0-9_]{3,16}$")) {
                deny(event, "Niedozwolony nick!");
                return;
            }
            try {
                if (isPremium(name)) {
                    event.setResult(PreLoginEvent.PreLoginComponentResult.forceOnlineMode());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                deny(event, "Spróbuj ponownie.");
            } catch (Exception e) {
                // bez odpowiedzi Mojang nie wpuszczamy, żeby nikt nie przejął konta premium
                logger.warn("Nie można sprawdzić nicku {}: {}", name, e.toString());
                deny(event, "Nie można sprawdzić konta. Spróbuj za chwilę.");
            }
        });
    }

    private boolean isPremium(String name) throws Exception {
        String key = name.toLowerCase(Locale.ROOT);
        Cached c = cache.get(key);
        if (c != null && c.until() > System.currentTimeMillis()) return c.premium();

        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("https://api.mojang.com/users/profiles/minecraft/" + name))
                .timeout(Duration.ofSeconds(4)).build();
        int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status != 200 && status != 204 && status != 404) {
            throw new IllegalStateException("HTTP " + status);
        }
        boolean premium = status == 200;
        cache.put(key, new Cached(premium, System.currentTimeMillis() + 600_000L));
        return premium;
    }

    private void deny(PreLoginEvent event, String reason) {
        event.setResult(PreLoginEvent.PreLoginComponentResult.denied(Component.text(reason)));
    }
}
