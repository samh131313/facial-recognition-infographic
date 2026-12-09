package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * /fullbright (/fb, /nv): opt-in, saved per player. Holds an infinite, particle-less, icon-less Night Vision
 * on the player and puts it back after anything removes it. A real (potion-given) Night Vision is never
 * overwritten: ours waits until it ends.
 */
final class Fullbright implements CommandExecutor, Listener {
    static final long PERIOD_TICKS = 10L;
    /** Bukkit/Paper report an infinite effect as -1. Real potions are always finite, so -1 marks ours. */
    static final int INFINITE = -1;
    private final JavaPlugin plugin; // null in unit tests: events then refresh immediately
    private final File file;
    private final Logger logger;
    private final Predicate<Player> authenticated;
    private final Set<UUID> enabled = new HashSet<>();
    private BukkitTask task;
    private boolean loadFailed;

    Fullbright(JavaPlugin plugin, File folder, Logger logger, Predicate<Player> authenticated) {
        this.plugin = plugin;
        this.file = new File(folder, "fullbright.yml");
        this.logger = logger;
        this.authenticated = authenticated;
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
                logger.log(Level.WARNING, "Cannot load fullbright.yml; preferences preserved and fullbright toggles disabled", e);
            }
        }
    }

    void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> refresh(Bukkit.getOnlinePlayers()), 20L, PERIOD_TICKS);
    }

    void stop() {
        if (task != null) task.cancel();
    }

    boolean enabled(UUID id) { return enabled.contains(id); }

    private static PotionEffectType nightVision() {
        PotionEffectType type = PotionEffectType.getByName("NIGHT_VISION");
        return type != null ? type : PotionEffectType.NIGHT_VISION;
    }

    /** Our effect: infinite + ambient + no particles. */
    static boolean isOurs(PotionEffect effect) {
        return effect != null && effect.getDuration() == INFINITE && effect.isAmbient() && !effect.hasParticles();
    }

    private static PotionEffect find(Player player) {
        PotionEffectType type = nightVision();
        for (PotionEffect effect : player.getActivePotionEffects()) {
            if (effect.getType() != null && effect.getType().equals(type)) return effect;
        }
        return null;
    }

    /** Builds the effect; the 6-argument constructor (with the HUD-icon flag) exists on Paper 1.19.4+ / 26.3. */
    static PotionEffect create() {
        PotionEffectType type = nightVision();
        try {
            Constructor<PotionEffect> c = PotionEffect.class.getConstructor(PotionEffectType.class, int.class, int.class,
                    boolean.class, boolean.class, boolean.class);
            return c.newInstance(type, INFINITE, 0, true, false, false);
        } catch (ReflectiveOperationException e) {
            return new PotionEffect(type, INFINITE, 0, true, false);
        }
    }

    /** Make one player's night vision match their saved choice. */
    void refresh(Player player) {
        if (player == null || !player.isOnline() || !authenticated.test(player)) return;
        PotionEffect current = find(player);
        if (enabled(player.getUniqueId())) {
            if (current == null) player.addPotionEffect(create());
            // else: ours is already there, or a real potion is running; it is never overwritten.
        } else if (isOurs(current)) {
            player.removePotionEffect(nightVision()); // stale copy (relog file, toggled off elsewhere)
        }
    }

    void refresh(Iterable<? extends Player> players) {
        for (Player player : players) refresh(player);
    }

    private void soon(Player player) {
        if (plugin == null) refresh(player);
        else Bukkit.getScheduler().runTaskLater(plugin, () -> refresh(player), 2L);
    }

    @EventHandler(priority = EventPriority.MONITOR) public void onRespawn(PlayerRespawnEvent e) { soon(e.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR) public void onWorld(PlayerChangedWorldEvent e) { soon(e.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR) public void onJoin(PlayerJoinEvent e) { soon(e.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR) public void onConsume(PlayerItemConsumeEvent e) { soon(e.getPlayer()); } // milk
    @EventHandler(priority = EventPriority.MONITOR) public void onCommand(PlayerCommandPreprocessEvent e) {
        String m = e.getMessage().toLowerCase();
        if (m.startsWith("/effect") || m.startsWith("/minecraft:effect")) soon(e.getPlayer());
    }
    @EventHandler(priority = EventPriority.MONITOR) public void onTotem(EntityResurrectEvent e) {
        Entity entity = e.getEntity();
        if (entity instanceof Player) soon((Player) entity);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Only players can toggle fullbright.");
            return true;
        }
        if (args.length != 0) { sender.sendMessage("Usage: /fullbright"); return true; }
        Player player = (Player) sender;
        if (!authenticated.test(player)) { sender.sendMessage("Log in before using /fullbright."); return true; }
        UUID id = player.getUniqueId();
        boolean wasEnabled = enabled(id);
        if (wasEnabled) enabled.remove(id); else enabled.add(id);
        try { save(); }
        catch (IOException e) {
            if (wasEnabled) enabled.add(id); else enabled.remove(id);
            logger.log(Level.WARNING, "Could not save fullbright preference", e);
            sender.sendMessage("Could not save your fullbright setting. Please try again.");
            return true;
        }
        refresh(player);
        sender.sendMessage("Fullbright " + (wasEnabled ? "OFF" : "ON"));
        return true;
    }

    private void save() throws IOException {
        if (loadFailed) throw new IOException("fullbright.yml could not be loaded; original file preserved");
        Files.createDirectories(file.toPath().getParent());
        YamlConfiguration config = new YamlConfiguration();
        ArrayList<String> ids = new ArrayList<>();
        for (UUID id : enabled) ids.add(id.toString());
        Collections.sort(ids);
        config.set("enabled", ids);
        File temp = new File(file.getParentFile(), "fullbright.yml.tmp");
        config.save(temp);
        if (file.exists()) Files.copy(file.toPath(), new File(file.getParentFile(), "fullbright.yml.bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
        try { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING); }
    }
}
