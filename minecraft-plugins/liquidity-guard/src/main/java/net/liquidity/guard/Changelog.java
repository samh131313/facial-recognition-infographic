package net.liquidity.guard;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Update notes shown once per update, before the player loads into the world.
 *
 * The notes live in plugins/LiquidityGuard/changelog.json (newest version number wins). The first
 * time a returning player joins after a new version, the join is turned into the disconnect screen
 * showing the notes: no world behind it, and AuthMe's login timer hasn't started. They press
 * "Back to server list" and join again normally. Brand-new players skip it. /changelog shows the
 * latest notes in chat; /changelog reload re-reads the file (ops only).
 * The website's "SMP updates" page shows the same file (copied by smp_stats_export.py).
 */
final class Changelog implements Listener, CommandExecutor {

    static final class Entry {
        final int version;
        final String date;
        final String title;
        final List<String> changes;
        /** Short one-line versions for the in-game screen; the website shows the full changes. */
        final List<String> highlights;

        Entry(int version, String date, String title, List<String> changes, List<String> highlights) {
            this.version = version;
            this.date = date;
            this.title = title;
            this.changes = changes;
            this.highlights = highlights;
        }
    }

    private static final int SCREEN_ENTRIES = 2;
    private static final int SCREEN_LINES = 6;
    private static final String BULLET = "\u00bb "; // in Minecraft's default font, unlike a bullet point

    private final File file;
    private final File seenFile;
    private final Logger log;
    private final Predicate<UUID> playedBefore;
    private final YamlConfiguration seen;
    private volatile List<Entry> entries = new ArrayList<>();

    Changelog(File dataDir, Logger log, Predicate<UUID> playedBefore) {
        this.file = new File(dataDir, "changelog.json");
        this.seenFile = new File(dataDir, "changelog-seen.yml");
        this.log = log;
        this.playedBefore = playedBefore;
        this.seen = YamlConfiguration.loadConfiguration(seenFile);
        reload();
    }

    File file() {
        return file;
    }

    /** JSON is valid YAML, so Bukkit's YAML reader handles changelog.json. */
    void reload() {
        List<Entry> list = new ArrayList<>();
        if (file.exists()) {
            YamlConfiguration yml = new YamlConfiguration();
            try {
                yml.load(file);
                for (Map<?, ?> m : yml.getMapList("entries")) {
                    Object v = m.get("version");
                    if (!(v instanceof Number)) {
                        continue;
                    }
                    list.add(new Entry(((Number) v).intValue(), str(m.get("date")), str(m.get("title")),
                            strings(m.get("changes")), strings(m.get("highlights"))));
                }
            } catch (Exception ex) {
                log.log(Level.WARNING, "changelog.json couldn't be read; keeping the previous notes", ex);
                return;
            }
        }
        list.sort(Comparator.comparingInt((Entry e) -> e.version).reversed());
        entries = list;
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List) {
            for (Object x : (List<?>) o) {
                out.add(String.valueOf(x));
            }
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    int latest() {
        List<Entry> e = entries;
        return e.isEmpty() ? 0 : e.get(0).version;
    }

    synchronized int seenVersion(UUID id) {
        return seen.getInt(id.toString(), 0);
    }

    private synchronized void markSeen(UUID id, String name, int version) {
        seen.set(id.toString(), version);
        seen.set("names." + id, name);
        try {
            seen.save(seenFile);
        } catch (IOException ex) {
            log.log(Level.WARNING, "Couldn't save changelog-seen.yml", ex);
        }
    }

    static String prettyDate(String iso) {
        try {
            return LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH));
        } catch (Exception ex) {
            return iso;
        }
    }

    /** The disconnect-screen text for everything newer than {@code since}. */
    String screen(int since) {
        StringBuilder sb = new StringBuilder();
        sb.append(ChatColor.AQUA).append(ChatColor.BOLD).append("Liquidity SMP update").append(ChatColor.RESET).append('\n');
        int shown = 0;
        int hidden = 0;
        for (Entry e : entries) {
            if (e.version <= since) {
                break;
            }
            if (shown == SCREEN_ENTRIES) {
                hidden++;
                continue;
            }
            shown++;
            sb.append('\n').append(ChatColor.YELLOW).append(e.title.isEmpty() ? "Update " + e.version : e.title)
              .append(ChatColor.GRAY).append(e.date.isEmpty() ? "" : "  (" + prettyDate(e.date) + ")").append('\n');
            List<String> items = e.highlights.isEmpty() ? e.changes : e.highlights;
            int lines = shown == 1 ? SCREEN_LINES : 3;
            for (int i = 0; i < items.size() && i < lines; i++) {
                sb.append(ChatColor.WHITE).append(BULLET).append(items.get(i)).append('\n');
            }
            if (e.changes.size() > Math.min(lines, items.size()) || items.size() > lines) {
                sb.append(ChatColor.GRAY).append("Full details on the website").append('\n');
            }
        }
        if (hidden > 0) {
            sb.append(ChatColor.GRAY).append("+ ").append(hidden).append(" older update").append(hidden == 1 ? "" : "s").append(" on the website").append('\n');
        }
        sb.append('\n').append(ChatColor.GREEN).append(ChatColor.BOLD).append("Press \"Back to server list\" and join again to play.")
          .append('\n').append(ChatColor.GRAY).append("Every update: Liquidity website > SMP updates");
        return sb.toString();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return; // banned, full, etc.: don't use up their changelog
        }
        int latest = latest();
        if (latest == 0) {
            return;
        }
        UUID id = e.getUniqueId();
        int last = seenVersion(id);
        if (last >= latest) {
            return;
        }
        markSeen(id, e.getName(), latest);
        if (!playedBefore.test(id)) {
            return; // brand-new player: nothing "changed" for them
        }
        e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, screen(last));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload") && sender.hasPermission("liquidityguard.admin")) {
            reload();
            sender.sendMessage(ChatColor.GREEN + "Changelog reloaded. Latest version: " + latest());
            return true;
        }
        List<Entry> list = entries;
        if (list.isEmpty()) {
            sender.sendMessage(ChatColor.GRAY + "No updates posted yet.");
            return true;
        }
        Entry e = list.get(0);
        sender.sendMessage(ChatColor.AQUA + "" + ChatColor.BOLD + "Latest update: " + ChatColor.YELLOW + e.title
                + ChatColor.GRAY + (e.date.isEmpty() ? "" : " (" + prettyDate(e.date) + ")"));
        for (String c : e.changes) {
            sender.sendMessage(ChatColor.WHITE + BULLET + c);
        }
        sender.sendMessage(ChatColor.GRAY + "Older updates: Liquidity website > SMP updates");
        return true;
    }
}
