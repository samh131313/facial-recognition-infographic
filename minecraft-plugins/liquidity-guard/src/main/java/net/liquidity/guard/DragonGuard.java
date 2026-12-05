package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Works around 1.12's dragon-fight bugs.
 *
 * 1. Extra eggs: on every restart 1.12 re-scans the End and, while a (respawned) dragon is alive, wrongly
 *    decides the dragon was never killed, so the next kill places another egg. We remember ourselves
 *    that the dragon has been beaten, and remove an egg that appears at the exit portal after a later kill.
 * 2. Duplicate dragons: when the tracked dragon flies into unloaded chunks the game can spawn a
 *    replacement, and the old one comes back when its chunk loads. Only the newest dragon is kept.
 *
 * Crystal respawns, the fight itself, gateways and XP are untouched. State: plugins/LiquidityGuard/dragon.yml.
 */
final class DragonGuard implements Listener {

    private final Plugin plugin;
    private final Logger log;
    private final File file;
    private boolean beaten;
    private UUID latest;

    DragonGuard(Plugin plugin, File dataDir, Logger log, boolean alreadyBeaten) {
        this.plugin = plugin;
        this.log = log;
        this.file = new File(dataDir, "dragon.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        this.beaten = yml.getBoolean("beaten", alreadyBeaten);
        String id = yml.getString("latest-dragon", "");
        try {
            this.latest = id.isEmpty() ? null : UUID.fromString(id);
        } catch (IllegalArgumentException ex) {
            this.latest = null;
        }
    }

    boolean beaten() {
        return beaten;
    }

    UUID latest() {
        return latest;
    }

    private void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("beaten", beaten);
        yml.set("latest-dragon", latest == null ? "" : latest.toString());
        try {
            yml.save(file);
        } catch (IOException ex) {
            log.warning("Couldn't save dragon.yml: " + ex.getMessage());
        }
    }

    private static boolean isEnd(World w) {
        return w != null && w.getEnvironment() == World.Environment.THE_END;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!(e.getEntity() instanceof EnderDragon) || !isEnd(e.getEntity().getWorld())) {
            return;
        }
        latest = e.getEntity().getUniqueId();
        save();
        int removed = 0;
        for (Entity other : e.getEntity().getWorld().getEntitiesByClass(EnderDragon.class)) {
            if (!other.getUniqueId().equals(latest)) {
                other.remove();
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Removed " + removed + " duplicate ender dragon(s); kept the newest one.");
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        if (latest == null || !isEnd(e.getWorld())) {
            return;
        }
        for (Entity en : e.getChunk().getEntities()) {
            if (en instanceof EnderDragon && !en.getUniqueId().equals(latest)) {
                en.remove();
                log.info("Removed an old duplicate ender dragon that was saved in a chunk.");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        if (!(e.getEntity() instanceof EnderDragon) || !isEnd(e.getEntity().getWorld())) {
            return;
        }
        boolean wasBeaten = beaten;
        beaten = true;
        save();
        if (!wasBeaten) {
            return; // the world's first kill keeps its egg, like vanilla
        }
        World w = e.getEntity().getWorld();
        Set<Location> before = eggs(w);
        if (plugin == null) {
            return;
        }
        // The egg is placed when the ~10 s death animation ends. Watch for ~30 s.
        final int[] runs = {0};
        final int[] task = new int[1];
        task[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            removeNewEggs(w, before);
            if (++runs[0] >= 15) {
                Bukkit.getScheduler().cancelTask(task[0]);
            }
        }, 40L, 40L).getTaskId();
    }

    /** Dragon eggs on and around the exit portal (x/z within 4 of 0,0, y 40-120). */
    static Set<Location> eggs(World w) {
        Set<Location> out = new HashSet<>();
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int y = 40; y <= 120; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType() == Material.DRAGON_EGG) {
                        out.add(new Location(w, x, y, z));
                    }
                }
            }
        }
        return out;
    }

    /** Removes eggs that weren't there when the dragon died; returns how many. */
    int removeNewEggs(World w, Set<Location> before) {
        int n = 0;
        for (Location l : eggs(w)) {
            if (!before.contains(l)) {
                w.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ()).setType(Material.AIR);
                n++;
                log.info("Removed an extra dragon egg at " + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ()
                        + " (1.12 bug: only the first kill gives an egg).");
            }
        }
        return n;
    }
}
