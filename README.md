# ArenaAuth (Paper 1.21.1, Java 21)

## Budowanie
`mvn package` -> `target/ArenaAuth-1.0.0.jar`.
Bez Mavena: wrzuć projekt do repo na GitHubie, zakładka Actions, pobierz artefakt `ArenaAuth`.

## Komendy
- /register <hasło> <hasło>, /login <hasło>, /changepassword <stare> <nowe>
- /pin <pin> (pierwszy raz: /pin <pin> <pin>)
- /auth reload | unregister <nick> | resetpin <nick>

Administracja = OP lub uprawnienie `arenaauth.admin`. Ustawcie PIN od razu po instalacji.

## Sieć z Velocity (premium + non-premium)

Gracz -> Velocity (port 25565) -> Paper 1.21.1 (port 25566, niedostępny z zewnątrz)

Jary:
- `ArenaAuth-Velocity-1.0.0.jar` -> `plugins/` na Velocity (Velocity 4.x, Java 25)
- `ArenaAuth-1.0.0.jar` -> `plugins/` na Paper (Java 21)
FastLogin i ProtocolLib nie są potrzebne w tym układzie.

### 1. Velocity: velocity.toml (zmień te linie, resztę zostaw)
```toml
bind = "0.0.0.0:25565"
online-mode = false
player-info-forwarding-mode = "modern"

[servers]
arena = "127.0.0.1:25566"
try = ["arena"]

[forced-hosts]
```

### 2. Paper: server.properties
```properties
online-mode=false
server-port=25566
server-ip=127.0.0.1
```

### 3. Paper: config/paper-global.yml
```yaml
proxies:
  velocity:
    enabled: true
    online-mode: false
    secret: "ZAWARTOSC_PLIKU_forwarding.secret"
```

### 4. Paper: spigot.yml
```yaml
settings:
  bungeecord: false
commands:
  log: false
```

`server-ip=127.0.0.1` działa, gdy oba serwery są na jednej maszynie. Na osobnych
maszynach (lub w kontenerach) ustaw właściwy adres i przepuść port 25566 w firewallu
tylko z IP proxy.

### Jak działa logowanie
- Nick istniejący w Mojang: proxy wymaga prawdziwego konta, gracz dostaje UUID v4 i loguje się sam.
- Pozostałe nicki: /register i /login.
- Administracja: zawsze dodatkowo PIN.
- Gracz non-premium nie wejdzie na nick należący do konta premium.
- Jeśli serwer już działał jako offline, gracze premium dostaną nowe UUID
  (ekwipunek i rangi trzeba przenieść). Zrób kopię zapasową.

### Test
1. Konto premium: wchodzi i pokazuje się komunikat o auto-logowaniu premium.
2. Nick, którego nie ma w Mojang: prosi o /register.
3. Nick premium z launchera non-premium: nie wpuszcza.

