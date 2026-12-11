package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * /ec opens your own ender chest, but only inside the spawn obby (the {@link SpawnZone} box, bottom to top).
 * Step outside and it closes. Spawn protection itself is untouched. It's the player's own ender chest, the
 * same inventory a real ender chest shows, so nothing new can be duped.
 */
final class ObbyEnderChest implements CommandExecutor, Listener {

    static final String PERM = "liquidityguard.ec";
    private final Plugin plugin;
    private final SpawnZone zone;
    private final Predicate<Player> authenticated;
    private final Set<UUID> open = new HashSet<>();

    ObbyEnderChest(Plugin plugin, SpawnZone zone, Predicate<Player> authenticated) {
        this.plugin = plugin;
        this.zone = zone;
        this.authenticated = authenticated;
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 10L, 10L);
    }

    /** Why this player can't open it right now, or null. Pure, for tests. */
    static String refusal(boolean loggedIn, boolean dead, boolean spectator, boolean insideObby) {
        if (!loggedIn) return "Log in first.";
        if (dead || spectator) return "You can't open your ender chest right now.";
        if (!insideObby) return "You can only open your ender chest inside the spawn obby (/ec).";
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) { sender.sendMessage("Players only."); return true; }
        Player p = (Player) sender;
        String no = refusal(authenticated.test(p), p.isDead(), p.getGameMode() == GameMode.SPECTATOR, zone.inside(p.getLocation()));
        if (no != null) { p.sendMessage(ChatColor.RED + no); return true; }
        p.openInventory(p.getEnderChest());
        open.add(p.getUniqueId());
        return true;
    }

    /** Closes it for anyone who has left the obby. */
    void tick() {
        for (UUID id : new HashSet<>(open)) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) { open.remove(id); continue; }
            if (p.isDead() || !zone.inside(p.getLocation())) {
                open.remove(id);
                p.closeInventory();
                p.sendMessage(ChatColor.YELLOW + "You left the obby, so your ender chest closed.");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) { open.remove(e.getPlayer().getUniqueId()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) { open.remove(e.getPlayer().getUniqueId()); }

    boolean tracking(UUID id) { return open.contains(id); }
}
