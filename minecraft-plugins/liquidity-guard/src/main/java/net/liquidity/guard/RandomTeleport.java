package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * A safe /tpr (also /rtp, /wild, ...) that replaces EssentialsX's random teleport.
 *
 * Lands only in the overworld, on a solid block (treetops and ice included), with two free blocks
 * above it, never in or on water, lava, cactus, fire, magma or cobwebs, and never inside the ground.
 * The distance is a plain random number between min-range and max-range (near and far equally likely),
 * in a random direction. Keeps a
 * stand-still warmup and a cooldown like Essentials, needs the same permission (essentials.tpr),
 * and the combat tag still blocks it (it runs after CombatTag's command check).
 */
final class RandomTeleport implements Listener {

    // Treetops (leaves) and ice are fine to stand on; these would hurt, trap or drop you.
    static final Set<Material> BAD_GROUND = materials("WATER", "STATIONARY_WATER", "LAVA",
            "STATIONARY_LAVA", "CACTUS", "FIRE", "SOUL_FIRE", "MAGMA", "MAGMA_BLOCK",
            "WEB", "COBWEB", "FROSTED_ICE", "BARRIER", "CAMPFIRE", "SOUL_CAMPFIRE",
            "POWDER_SNOW", "SWEET_BERRY_BUSH", "POINTED_DRIPSTONE", "WITHER_ROSE");
    static final Set<Material> BAD_SPACE = materials("WATER", "STATIONARY_WATER", "LAVA",
            "STATIONARY_LAVA", "FIRE", "SOUL_FIRE", "WEB", "COBWEB", "CACTUS", "PORTAL", "ENDER_PORTAL",
            "NETHER_PORTAL", "END_PORTAL", "END_GATEWAY", "POWDER_SNOW", "SWEET_BERRY_BUSH",
            "WITHER_ROSE", "POINTED_DRIPSTONE", "CAMPFIRE", "SOUL_CAMPFIRE");

    // Resolve enum names without Bukkit's legacy-name remapping, which needs a running server.
    // This also keeps the existing 1.12 regression suite usable while testing modern Paper.
    static Set<Material> materials(String... names) {
        Set<Material> result = EnumSet.noneOf(Material.class);
        for (String name : names) {
            try { result.add(Material.valueOf(name)); }
            catch (IllegalArgumentException ignored) { /* absent in this Minecraft version */ }
        }
        return result;
    }

    private final Plugin plugin;
    private final boolean enabled;
    private final String worldName;
    private final int centerX, centerZ, minRange, maxRange, tries, warmupTicks;
    private final long cooldownMs;
    private final Set<String> commands = new HashSet<>();
    private final Random random;
    private final Map<UUID, Long> lastUse = new HashMap<>();
    private final Map<UUID, Integer> pending = new HashMap<>();

    RandomTeleport(Plugin plugin, ConfigurationSection cfg, Random random) {
        this.plugin = plugin;
        this.random = random;
        this.enabled = cfg == null || cfg.getBoolean("enabled", true);
        this.worldName = cfg == null ? "world" : cfg.getString("world", "world");
        this.centerX = cfg == null ? 49 : cfg.getInt("center-x", 49);
        this.centerZ = cfg == null ? -134 : cfg.getInt("center-z", -134);
        int lo = cfg == null ? 7500 : cfg.getInt("min-range", 7500);
        int hi = cfg == null ? 100000 : cfg.getInt("max-range", 100000);
        this.minRange = Math.max(0, Math.min(lo, hi));
        this.maxRange = Math.max(this.minRange + 1, Math.max(lo, hi));
        this.tries = cfg == null ? 12 : Math.max(1, Math.min(40, cfg.getInt("tries", 12)));
        this.warmupTicks = (cfg == null ? 5 : Math.max(0, cfg.getInt("warmup-seconds", 5))) * 20;
        this.cooldownMs = (cfg == null ? 30 : Math.max(0, cfg.getInt("cooldown-seconds", 30))) * 1000L;
        List<String> list = cfg == null ? null : cfg.getStringList("commands");
        if (list == null || list.isEmpty()) {
            list = java.util.Arrays.asList("tpr", "etpr", "rtp", "ertp", "wild", "tprandom", "etprandom", "randomtp");
        }
        for (String c : list) {
            commands.add(c.toLowerCase(Locale.ROOT).replaceFirst("^/", ""));
        }
    }

    /** Is this a spot a player can safely stand on? ground = block under the feet. */
    static boolean safe(Material ground, Material feet, Material head) {
        return ground != null && ground.isSolid() && !BAD_GROUND.contains(ground)
                && feet != null && !feet.isSolid() && !BAD_SPACE.contains(feet)
                && head != null && !head.isSolid() && !BAD_SPACE.contains(head);
    }

    /** A random x,z at least minRange and at most maxRange blocks from the center. */
    int[] pick() {
        double angle = random.nextDouble() * Math.PI * 2;
        // Distance is a plain random number between min and max, so every distance is equally likely
        // (as near as far). The direction is random too.
        double dist = minRange + random.nextDouble() * (maxRange - minRange);
        return new int[]{(int) Math.floor(centerX + Math.cos(angle) * dist), (int) Math.floor(centerZ + Math.sin(angle) * dist)};
    }

    /** The 3x3 chunks around block x,z: once all are loaded, the middle chunk is fully decorated (trees included). */
    static int[][] neighbourChunks(int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        int[][] out = new int[9][];
        int i = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                out[i++] = new int[]{cx + dx, cz + dz};
            }
        }
        return out;
    }

    /** Finds a safe landing spot, or null after the configured number of tries. */
    Location find(World world) {
        for (int i = 0; i < tries; i++) {
            int[] xz = pick();
            // Load the chunks around the spot first. Minecraft only adds trees (and other decorations) to a
            // chunk once its neighbours exist, so checking a brand-new chunk on its own could approve a spot
            // that a tree then grows into while the player arrives (they'd suffocate in it).
            for (int[] c : neighbourChunks(xz[0], xz[1])) {
                world.getChunkAt(c[0], c[1]);
            }
            // Modern Bukkit returns the top block, while legacy Bukkit returned the air above it.
            // Start one block higher and let the existing downward scan normalize both cases.
            int y = world.getHighestBlockYAt(xz[0], xz[1]) + 1;
            if (y < 2 || y >= Math.max(256, world.getMaxHeight()) - 1) {
                continue;
            }
            // Step down past anything that isn't solid ground (tall grass, snow layers, flowers...).
            Block feet = world.getBlockAt(xz[0], y, xz[1]);
            Block ground = world.getBlockAt(xz[0], y - 1, xz[1]);
            int guard = 0;
            while (!ground.getType().isSolid() && !BAD_GROUND.contains(ground.getType()) && ground.getY() > 1 && guard++ < 8) {
                feet = ground;
                ground = world.getBlockAt(xz[0], ground.getY() - 1, xz[1]);
            }
            Block head = world.getBlockAt(xz[0], feet.getY() + 1, xz[1]);
            if (safe(ground.getType(), feet.getType(), head.getType())) {
                return new Location(world, xz[0] + 0.5, feet.getY(), xz[1] + 0.5);
            }
        }
        return null;
    }

    static boolean matches(String message, Set<String> commands) {
        return CombatTag.isBlockedCommand(message, commands);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!enabled || !matches(e.getMessage(), commands)) {
            return;
        }
        e.setCancelled(true); // Essentials' own /tpr never runs
        Player p = e.getPlayer();
        if (!p.hasPermission("essentials.tpr")) {
            p.sendMessage(ChatColor.RED + "You don't have permission to use random teleport.");
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastUse.get(p.getUniqueId());
        if (last != null && now - last < cooldownMs) {
            p.sendMessage(ChatColor.RED + "Random teleport is on cooldown for " + ((cooldownMs - (now - last) + 999) / 1000) + "s.");
            return;
        }
        if (pending.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "You're already waiting for a random teleport.");
            return;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            p.sendMessage(ChatColor.RED + "Random teleport is unavailable right now.");
            return;
        }
        lastUse.put(p.getUniqueId(), now);
        if (warmupTicks == 0) {
            go(p, world);
            return;
        }
        p.sendMessage(ChatColor.GOLD + "Finding a safe spot. Don't move for " + (warmupTicks / 20) + " seconds.");
        Location start = p.getLocation();
        double health = p.getHealth();
        int[] task = new int[1];
        task[0] = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int waited;

            @Override
            public void run() {
                if (!p.isOnline() || !pending.containsKey(p.getUniqueId())) {
                    stop();
                    return;
                }
                Location l = p.getLocation();
                if (l.getWorld() != start.getWorld() || l.distanceSquared(start) > 0.25 || p.getHealth() < health) {
                    p.sendMessage(ChatColor.RED + "Random teleport cancelled because you moved or got hurt.");
                    lastUse.remove(p.getUniqueId());
                    stop();
                    return;
                }
                waited += 5;
                if (waited >= warmupTicks) {
                    stop();
                    go(p, world);
                }
            }

            private void stop() {
                pending.remove(p.getUniqueId());
                Bukkit.getScheduler().cancelTask(task[0]);
            }
        }, 5L, 5L).getTaskId();
        pending.put(p.getUniqueId(), task[0]);
    }

    void go(Player p, World world) {
        Location to = find(world);
        if (to == null) {
            lastUse.remove(p.getUniqueId());
            p.sendMessage(ChatColor.RED + "Couldn't find a safe spot this time. Try again.");
            return;
        }
        to.setYaw(p.getLocation().getYaw());
        to.setPitch(p.getLocation().getPitch());
        p.setFallDistance(0);
        // COMMAND cause: the combat tag still cancels it if a fight started during the warmup.
        if (p.teleport(to, PlayerTeleportEvent.TeleportCause.COMMAND)) {
            p.sendMessage(ChatColor.GREEN + "Teleported to " + to.getBlockX() + ", " + to.getBlockY() + ", " + to.getBlockZ() + ".");
            Material under = to.getWorld().getBlockAt(to.getBlockX(), to.getBlockY() - 1, to.getBlockZ()).getType();
            if (under.name().equals("LEAVES") || under.name().equals("LEAVES_2") || under.name().endsWith("_LEAVES")) {
                p.sendMessage(ChatColor.YELLOW + "You landed on a treetop. Careful getting down!");
            }
        } else {
            lastUse.remove(p.getUniqueId());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Integer task = pending.remove(e.getPlayer().getUniqueId());
        if (task != null) {
            Bukkit.getScheduler().cancelTask(task);
        }
    }
}
