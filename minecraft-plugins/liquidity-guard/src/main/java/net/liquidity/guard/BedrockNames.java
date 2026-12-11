package net.liquidity.guard;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.util.UUID;

/**
 * Names starting with "." are Floodgate's Bedrock names. Only real Bedrock players (Floodgate UUIDs, whose top
 * 64 bits are 0) may use them, so nobody on Java or the website can squat a Bedrock player's name.
 */
final class BedrockNames implements Listener {

    static boolean refused(String name, UUID id) {
        return name.startsWith(".") && id.getMostSignificantBits() != 0;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (refused(e.getName(), e.getUniqueId()))
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Names starting with . are only for Bedrock players.");
    }
}
