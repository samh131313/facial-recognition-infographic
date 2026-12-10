package net.liquidity.guard;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import fr.xephi.authme.events.LoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Old clients (1.12 / 1.9 through ViaBackwards) can't see anything below y=0 in a 26.3 overworld: the client
 * thinks it's void, the server says it's solid, and the player falls in an endless loop. For clients older than
 * 1.17 only, in the overworld only:
 * - breaking a block at y<=0 is cancelled (that would open the invisible layer underneath),
 * - a player who still ends up below y=0 (caves cross y=0) is put back on the last safe spot above it,
 * - both show "Use the 26.3 tab to mine below y=0."
 * - placing blocks or pouring buckets above y=255 is cancelled (also invisible to them),
 * - after AuthMe login they get a short tip about these limits, once per server run.
 * 26.3 players and the Nether/End are never affected.
 */
final class LegacyDepth implements Listener {

    static final int PROTOCOL_1_17 = 755;
    static final String MESSAGE = ChatColor.YELLOW + "Your version (1.12/1.9) can't show blocks below y=0. "
            + "Use the 26.3 tab on the website to mine deeper.";
    static final String MESSAGE_HIGH = ChatColor.YELLOW + "Your version (1.12/1.9) can't show blocks above y=255. "
            + "Use the 26.3 tab on the website to build higher.";
    static final String TIP = ChatColor.GOLD + "You're on an old version (1.12/1.9). " + ChatColor.YELLOW
            + "On this server you can't see blocks below y=0 or above y=255, copper ore looks like iron ore, "
            + "and some newer blocks look like older ones. For the full game, use the 26.3 tab on the website.";
    static final long MESSAGE_GAP_MS = 4000;

    private final Function<Player, Integer> protocol;
    private final Predicate<Player> loggedIn;
    private final Map<UUID, Boolean> legacy = new HashMap<>();
    private final Map<UUID, Location> lastSafe = new HashMap<>();
    private final Map<UUID, Long> lastMessage = new HashMap<>();
    private final Set<UUID> tipped = new HashSet<>();

    LegacyDepth(Function<Player, Integer> protocol, Predicate<Player> loggedIn) {
        this.protocol = protocol;
        this.loggedIn = loggedIn;
    }

    /** Known protocol below 1.17. Unknown (-1, no ViaVersion) counts as modern, so nobody is blocked by mistake. */
    static boolean isLegacyProtocol(int protocol) {
        return protocol > 0 && protocol < PROTOCOL_1_17;
    }

    static boolean blocksBreak(int blockY, World.Environment env) {
        return env == World.Environment.NORMAL && blockY <= 0;
    }

    static boolean blocksPlace(int blockY, World.Environment env) {
        return env == World.Environment.NORMAL && blockY >= 256;
    }

    static boolean belowZero(double y, World.Environment env) {
        return env == World.Environment.NORMAL && y < 0;
    }

    /** Standing on something solid at y>=1 in the overworld: a spot we can safely send them back to. */
    static boolean safeSpot(double y, boolean onGround, World.Environment env) {
        return env == World.Environment.NORMAL && onGround && y >= 1;
    }

    boolean legacy(Player p) {
        Boolean b = legacy.get(p.getUniqueId());
        if (b == null) {
            Integer v = protocol.apply(p);
            b = isLegacyProtocol(v == null ? -1 : v);
            legacy.put(p.getUniqueId(), b);
        }
        return b;
    }

    private void tell(Player p) {
        tell(p, MESSAGE);
    }

    private void tell(Player p, String message) {
        long now = System.currentTimeMillis();
        Long last = lastMessage.get(p.getUniqueId());
        if (last == null || now - last >= MESSAGE_GAP_MS) {
            lastMessage.put(p.getUniqueId(), now);
            p.sendMessage(message);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        Player p = e.getPlayer();
        if (blocksBreak(b.getY(), b.getWorld().getEnvironment()) && legacy(p)) {
            e.setCancelled(true);
            tell(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Block b = e.getBlockPlaced();
        if (blocksPlace(b.getY(), b.getWorld().getEnvironment()) && legacy(e.getPlayer())) {
            e.setCancelled(true);
            tell(e.getPlayer(), MESSAGE_HIGH);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        Block b = e.getBlockClicked().getRelative(e.getBlockFace());
        if (blocksPlace(b.getY(), b.getWorld().getEnvironment()) && legacy(e.getPlayer())) {
            e.setCancelled(true);
            tell(e.getPlayer(), MESSAGE_HIGH);
        }
    }

    @EventHandler
    public void onLogin(LoginEvent e) {
        Player p = e.getPlayer();
        if (legacy(p) && tipped.add(p.getUniqueId())) p.sendMessage(TIP);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to == null) return;
        Player p = e.getPlayer();
        World.Environment env = to.getWorld().getEnvironment();
        if (belowZero(to.getY(), env)) {
            if (legacy(p) && loggedIn.test(p)) lift(p);
            return;
        }
        if (safeSpot(to.getY(), p.isOnGround(), env) && legacy(p)) {
            lastSafe.put(p.getUniqueId(), to.clone());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        legacy.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        legacy.remove(id);
        lastSafe.remove(id);
        lastMessage.remove(id);
    }

    /** Back to the last safe spot in the same world; otherwise the highest block straight above. */
    void lift(Player p) {
        Location here = p.getLocation();
        Location target = lastSafe.get(p.getUniqueId());
        if (target == null || target.getWorld() == null || !target.getWorld().equals(here.getWorld())) {
            World w = here.getWorld();
            int top = w.getHighestBlockYAt(here.getBlockX(), here.getBlockZ());
            target = new Location(w, here.getBlockX() + 0.5, Math.max(1, top) + 1, here.getBlockZ() + 0.5,
                    here.getYaw(), here.getPitch());
        } else {
            target = target.clone();
            target.setYaw(here.getYaw());
            target.setPitch(here.getPitch());
        }
        p.setFallDistance(0f);
        p.teleport(target);
        tell(p);
    }

    /** ViaVersion's player protocol via reflection (no compile dependency); -1 when Via isn't there. */
    static Function<Player, Integer> viaProtocol() {
        try {
            Class<?> via = Class.forName("com.viaversion.viaversion.api.Via");
            Object api = via.getMethod("getAPI").invoke(null);
            Method get = api.getClass().getMethod("getPlayerVersion", UUID.class);
            get.setAccessible(true);
            return p -> {
                try {
                    return (Integer) get.invoke(api, p.getUniqueId());
                } catch (Exception ex) {
                    return -1;
                }
            };
        } catch (Throwable t) {
            return p -> -1;
        }
    }
}
