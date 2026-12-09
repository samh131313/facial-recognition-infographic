package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Opt-in coordinates, keyed by UUID and independent of player/world files. */
final class Coords implements CommandExecutor {
    static final long PERIOD_TICKS = 2L; // ~10 checks/s; a packet goes out only when the text changes
    static final int KEEPALIVE_PASSES = 10; // resend unchanged text ~1/s so the action bar never fades
    private final java.util.Map<UUID, String> lastText = new java.util.HashMap<>();
    private final java.util.Map<UUID, Integer> idle = new java.util.HashMap<>();
    private static final String[] FACING = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
    private final File file;
    private final Logger logger;
    private final Predicate<Player> authenticated;
    private final BiConsumer<Player, String> actionBar;
    private final Set<UUID> enabled = new HashSet<>();
    private BukkitTask task;
    private boolean loadFailed;

    Coords(File folder, Logger logger, Predicate<Player> authenticated, BiConsumer<Player, String> actionBar) {
        this.file = new File(folder, "coords.yml");
        this.logger = logger;
        this.authenticated = authenticated;
        this.actionBar = actionBar;
        if (file.exists()) {
            // Fail closed rather than overwrite unreadable preferences on the next toggle.
            YamlConfiguration config = new YamlConfiguration();
            try {
                config.load(file);
                if (config.contains("enabled") && !config.isList("enabled")) throw new IOException("enabled must be a list");
                for (String id : config.getStringList("enabled")) enabled.add(UUID.fromString(id));
            } catch (Exception e) {
                enabled.clear();
                loadFailed = true;
                logger.log(Level.WARNING, "Cannot load coords.yml; preferences preserved and coordinate toggles disabled", e);
            }
        }
    }

    /** Paper's native action-bar API; reflection keeps the existing Spigot 1.12 test suite compilable. */
    static BiConsumer<Player, String> paperActionBar() {
        final Method send;
        try {
            send = Player.class.getMethod("sendActionBar", String.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Paper action-bar API unavailable", e);
        }
        return (player, text) -> {
            try { send.invoke(player, text); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot send coordinates", e); }
        };
    }

    void start(JavaPlugin plugin) {
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> refresh(Bukkit.getOnlinePlayers()), 1L, PERIOD_TICKS);
    }

    void stop() {
        if (task != null) task.cancel();
    }

    boolean enabled(UUID id) { return enabled.contains(id); }

    static String format(Location location) {
        int direction = Math.floorMod(Math.round(location.getYaw() / 45.0f), FACING.length);
        return "X: " + location.getBlockX() + " Y: " + location.getBlockY() + " Z: " + location.getBlockZ()
                + " | " + FACING[direction];
    }

    void refresh(Iterable<? extends Player> players) {
        for (Player player : players) {
            if (enabled(player.getUniqueId()) && player.isOnline() && authenticated.test(player)) {
                String text = format(player.getLocation());
                UUID id = player.getUniqueId();
                int quiet = idle.merge(id, 1, Integer::sum);
                if (!text.equals(lastText.get(id)) || quiet >= KEEPALIVE_PASSES) {
                    lastText.put(id, text);
                    idle.put(id, 0);
                    actionBar.accept(player, text);
                }
            } else {
                lastText.remove(player.getUniqueId());
                idle.remove(player.getUniqueId());
            }
        }
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Only players can toggle coordinates.");
            return true;
        }
        if (args.length != 0) { sender.sendMessage("Usage: /coords"); return true; }
        Player player = (Player) sender;
        if (!authenticated.test(player)) { sender.sendMessage("Log in before using /coords."); return true; }
        UUID id = player.getUniqueId();
        boolean wasEnabled = enabled(id);
        if (wasEnabled) enabled.remove(id); else enabled.add(id);
        try { save(); }
        catch (IOException e) {
            if (wasEnabled) enabled.add(id); else enabled.remove(id);
            logger.log(Level.WARNING, "Could not save coordinate preference", e);
            sender.sendMessage("Could not save your coordinate setting. Please try again.");
            return true;
        }
        lastText.remove(id); idle.remove(id);
        actionBar.accept(player, wasEnabled ? "" : format(player.getLocation()));
        sender.sendMessage("Coordinates " + (wasEnabled ? "off." : "on."));
        return true;
    }

    private void save() throws IOException {
        if (loadFailed) throw new IOException("coords.yml could not be loaded; original file preserved");
        Files.createDirectories(file.toPath().getParent());
        YamlConfiguration config = new YamlConfiguration();
        ArrayList<String> ids = new ArrayList<>();
        for (UUID id : enabled) ids.add(id.toString());
        Collections.sort(ids);
        config.set("enabled", ids);
        File temp = new File(file.getParentFile(), "coords.yml.tmp");
        config.save(temp);
        if (file.exists()) Files.copy(file.toPath(), new File(file.getParentFile(), "coords.yml.bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
        try { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING); }
    }
}
