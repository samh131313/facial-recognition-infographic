package net.liquidity.link;

import com.google.inject.Inject;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.GameProfileRequestEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.util.GameProfile;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Reads the links file LiquidityGuard writes (alias=Target) and, at login, gives a linked alias the target's
 * offline profile (name + UUID). The backend and AuthMe only ever see the target, so the target's password is
 * still required. Bedrock (Floodgate) profiles are never touched. Read-only: this plugin never writes the file.
 */
public final class LiquidityLink {

    static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private final Logger log;
    private final Path dataDir;
    private Path linksFile;
    private long loadedMtime = Long.MIN_VALUE;
    private Map<String, String> links = new HashMap<>();

    @Inject
    public LiquidityLink(Logger log, @DataDirectory Path dataDir) {
        this.log = log;
        this.dataDir = dataDir;
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent e) throws IOException {
        Files.createDirectories(dataDir);
        Path cfg = dataDir.resolve("config.properties");
        if (!Files.exists(cfg)) {
            Files.write(cfg, ("# Path to LiquidityGuard's links file\nlinks-file=/opt/minecraft26/server/plugins/LiquidityGuard/links.properties\n").getBytes(StandardCharsets.UTF_8));
        }
        Properties p = new Properties();
        try (java.io.Reader r = Files.newBufferedReader(cfg, StandardCharsets.UTF_8)) { p.load(r); }
        linksFile = Paths.get(p.getProperty("links-file", "links.properties").trim());
        reload();
        log.info("Account links from {} ({} linked)", linksFile, links.size());
    }

    static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private synchronized void reload() {
        try {
            if (linksFile == null || !Files.isRegularFile(linksFile)) { links = new HashMap<>(); loadedMtime = Long.MIN_VALUE; return; }
            long m = Files.getLastModifiedTime(linksFile).toMillis();
            if (m == loadedMtime) return;
            Map<String, String> next = new HashMap<>();
            for (String line : Files.readAllLines(linksFile, StandardCharsets.UTF_8)) {
                line = line.trim();
                int eq = line.indexOf('=');
                if (line.startsWith("#") || eq <= 0) continue;
                String a = line.substring(0, eq).trim(), t = line.substring(eq + 1).trim();
                if (NAME.matcher(a).matches() && NAME.matcher(t).matches()) next.put(a.toLowerCase(Locale.ROOT), t);
            }
            links = next;
            loadedMtime = m;
        } catch (IOException ex) {
            log.warn("Couldn't read links file: {}", ex.toString());
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public void onProfile(GameProfileRequestEvent e) {
        GameProfile cur = e.getGameProfile();
        if (cur.getId().getMostSignificantBits() == 0) return; // Floodgate/Bedrock profile: leave alone
        reload();
        String target = links.get(cur.getName().toLowerCase(Locale.ROOT));
        if (target == null || target.equalsIgnoreCase(cur.getName())) return;
        e.setGameProfile(new GameProfile(offlineUuid(target), target, cur.getProperties()));
        log.info("{} is linked, joining as {}", cur.getName(), target);
    }
}
