package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Player-vs-player hits put both players "in combat" for a few seconds. While in combat, listed
 * teleport commands are refused, and any teleport caused by a command is cancelled. Nothing else
 * (ender pearls, portals, respawning, plugin teleports such as AuthMe's) is affected.
 */
final class CombatTag implements Listener {

    static final String BYPASS = "liquidityguard.combat.bypass";

    private final Plugin plugin;
    private final long millis;
    private final Set<String> blocked = new HashSet<>();
    private final String msgTagged;
    private final String msgBlocked;
    private final String msgExpired;
    private final Map<UUID, Long> until = new HashMap<>();

    /** cfg is the "combat" section of config.yml. */
    CombatTag(Plugin plugin, ConfigurationSection cfg) {
        this.plugin = plugin;
        int seconds = Math.max(1, cfg.getInt("seconds", 10));
        this.millis = seconds * 1000L;
        for (String c : cfg.getStringList("blocked-commands")) {
            blocked.add(c.toLowerCase(Locale.ROOT).replaceFirst("^/", ""));
        }
        this.msgTagged = color(cfg.getString("messages.tagged", "")).replace("{seconds}", String.valueOf(seconds));
        this.msgBlocked = color(cfg.getString("messages.blocked", ""));
        this.msgExpired = color(cfg.getString("messages.expired", ""));
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 20L, 20L);
    }

    /** Ends combat for anyone whose time is up. */
    void expire() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Long>> it = until.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> e = it.next();
            if (e.getValue() <= now) {
                it.remove();
                Player p = Bukkit.getPlayer(e.getKey());
                if (p != null && !msgExpired.isEmpty()) {
                    p.sendMessage(msgExpired);
                }
            }
        }
    }

    /** Test hook: pretend this player's combat ends now. */
    void endNow(Player p) {
        if (until.containsKey(p.getUniqueId())) {
            until.put(p.getUniqueId(), 0L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.isCancelled() || !(e.getEntity() instanceof Player)) {
            return;
        }
        Player victim = (Player) e.getEntity();
        Player attacker = playerBehind(e.getDamager());
        if (attacker == null || attacker.equals(victim)) {
            return;
        }
        // Knockback-only hits (e.g. Resistance V in the spawn obby) aren't combat.
        if (e.getFinalDamage() <= 0) {
            return;
        }
        tag(victim);
        tag(attacker);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        long left = secondsLeft(p);
        if (left <= 0) {
            return;
        }
        if (isBlockedCommand(e.getMessage(), blocked)) {
            e.setCancelled(true);
            p.sendMessage(msgBlocked.replace("{left}", String.valueOf(left)));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getCause() != PlayerTeleportEvent.TeleportCause.COMMAND) {
            return;
        }
        long left = secondsLeft(e.getPlayer());
        if (left > 0) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(msgBlocked.replace("{left}", String.valueOf(left)));
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        until.remove(e.getEntity().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        until.remove(e.getPlayer().getUniqueId());
    }

    private void tag(Player p) {
        if (p.hasPermission(BYPASS)) {
            return;
        }
        Long old = until.put(p.getUniqueId(), System.currentTimeMillis() + millis);
        if ((old == null || old <= System.currentTimeMillis()) && !msgTagged.isEmpty()) {
            p.sendMessage(msgTagged);
        }
    }

    private long secondsLeft(Player p) {
        Long t = until.get(p.getUniqueId());
        if (t == null || p.hasPermission(BYPASS)) {
            return 0;
        }
        long ms = t - System.currentTimeMillis();
        return ms <= 0 ? 0 : (ms + 999) / 1000;
    }

    private static Player playerBehind(Entity damager) {
        if (damager instanceof Player) {
            return (Player) damager;
        }
        if (damager instanceof Projectile && ((Projectile) damager).getShooter() instanceof Player) {
            return (Player) ((Projectile) damager).getShooter();
        }
        return null;
    }

    /** "/Essentials:TPA bob" -> "tpa". Package-private and static so it can be unit-tested. */
    static boolean isBlockedCommand(String message, Set<String> blocked) {
        String s = message.trim();
        if (s.startsWith("/")) {
            s = s.substring(1);
        }
        int space = s.indexOf(' ');
        String label = (space < 0 ? s : s.substring(0, space)).toLowerCase(Locale.ROOT);
        int colon = label.lastIndexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        return blocked.contains(label);
    }

    private static String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s);
    }
}
