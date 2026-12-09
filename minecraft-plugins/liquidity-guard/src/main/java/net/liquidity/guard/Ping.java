package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * /ping and /ping <player> for everyone: the connection latency the server measures (keep-alive), in ms.
 * Replaces EssentialsX's /ping, which only answers "Pong!". Eaglercraft players' ping includes the
 * website relay, so it's what they actually feel.
 */
final class Ping implements Listener {

    static final Set<String> COMMANDS = new HashSet<>(Arrays.asList("ping", "eping", "pong", "epong"));
    private final ToIntFunction<Player> ping;

    Ping(ToIntFunction<Player> ping) {
        this.ping = ping;
    }

    /**
     * The player's round-trip time in ms. Modern Paper: Player#getPing(). Behind Velocity this is still the
     * player's own latency, because Velocity relays the server's keep-alives to the client and back.
     * Fallback (1.12 had no API): EntityPlayer.ping through CraftPlayer.getHandle().
     */
    static int reflectPing(Player p) {
        try {
            int ms = (Integer) Player.class.getMethod("getPing").invoke(p);
            if (ms >= 0) {
                return ms;
            }
        } catch (Throwable ignored) {
            // older API without getPing(): fall through
        }
        try {
            Method handle = p.getClass().getMethod("getHandle");
            Object nms = handle.invoke(p);
            Field f = nms.getClass().getField("ping");
            return f.getInt(nms);
        } catch (Exception ex) {
            return -1;
        }
    }

    static String describe(int ms) {
        if (ms < 0) {
            return ChatColor.GRAY + "unknown";
        }
        ChatColor c = ms < 80 ? ChatColor.GREEN : ms < 150 ? ChatColor.YELLOW : ms < 300 ? ChatColor.GOLD : ChatColor.RED;
        return c + "" + ms + " ms";
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!CombatTag.isBlockedCommand(e.getMessage(), COMMANDS)) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        String[] parts = e.getMessage().trim().split("\\s+");
        if (parts.length >= 2) {
            Player target = Bukkit.getPlayerExact(parts[1]);
            if (target == null) {
                p.sendMessage(ChatColor.RED + parts[1] + " isn't online.");
                return;
            }
            p.sendMessage(ChatColor.AQUA + target.getName() + "'s ping: " + describe(ping.applyAsInt(target)));
            return;
        }
        p.sendMessage(ChatColor.AQUA + "Your ping: " + describe(ping.applyAsInt(p))
                + ChatColor.GRAY + " (it updates every few seconds)");
    }
}
