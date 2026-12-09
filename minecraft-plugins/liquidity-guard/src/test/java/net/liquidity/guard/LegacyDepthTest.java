package net.liquidity.guard;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class LegacyDepthTest {

    static final class P {
        final UUID id = UUID.randomUUID();
        int protocol;
        boolean onGround = true;
        Location at;
        Location teleportedTo;
        float fall = 5f;
        final List<String> messages = new ArrayList<>();
        Player player;
        P(int protocol) { this.protocol = protocol; }
    }

    static World world(World.Environment env, int highest) {
        return (World) Proxy.newProxyInstance(LegacyDepthTest.class.getClassLoader(), new Class[]{World.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getEnvironment": return env;
                case "getHighestBlockYAt": return highest;
                case "getName": return env.name();
                case "hashCode": return System.identityHashCode(pr);
                case "equals": return pr == a[0];
                default: throw new UnsupportedOperationException("world." + m.getName());
            }
        });
    }

    static Player player(P f) {
        f.player = (Player) Proxy.newProxyInstance(LegacyDepthTest.class.getClassLoader(), new Class[]{Player.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getUniqueId": return f.id;
                case "getName": return "P" + f.protocol;
                case "isOnGround": return f.onGround;
                case "getLocation": return f.at.clone();
                case "sendMessage": if (a[0] instanceof String) f.messages.add((String) a[0]); return null;
                case "setFallDistance": f.fall = (Float) a[0]; return null;
                case "teleport": f.teleportedTo = (Location) a[0]; f.at = ((Location) a[0]).clone(); return true;
                case "hashCode": return f.id.hashCode();
                case "equals": return pr == a[0];
                default: throw new UnsupportedOperationException("player." + m.getName());
            }
        });
        return f.player;
    }

    static Block block(World w, int y) {
        return (Block) Proxy.newProxyInstance(LegacyDepthTest.class.getClassLoader(), new Class[]{Block.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getY": return y;
                case "getWorld": return w;
                case "hashCode": return 7;
                case "equals": return pr == a[0];
                default: throw new UnsupportedOperationException("block." + m.getName());
            }
        });
    }

    static void move(LegacyDepth d, P f, Location to) {
        Location from = f.at;
        f.at = to.clone();
        d.onMove(new PlayerMoveEvent(f.player, from, to));
    }

    static void run() {
        System.out.println("legacy depth (1.12/1.9 below y=0)");
        GuardTest.check("1.12 (340) and 1.9.4 (110) are legacy", LegacyDepth.isLegacyProtocol(340) && LegacyDepth.isLegacyProtocol(110));
        GuardTest.check("1.17+ and 26.3 are not; unknown (-1) is not", !LegacyDepth.isLegacyProtocol(755)
                && !LegacyDepth.isLegacyProtocol(775) && !LegacyDepth.isLegacyProtocol(-1) && !LegacyDepth.isLegacyProtocol(0));

        World over = world(World.Environment.NORMAL, 70), nether = world(World.Environment.NETHER, 120),
                end = world(World.Environment.THE_END, 60);
        Map<UUID, Integer> proto = new HashMap<>();
        boolean[] loggedIn = {true};
        LegacyDepth d = new LegacyDepth(p -> proto.get(p.getUniqueId()), p -> loggedIn[0]);
        P old = new P(340), modern = new P(775), nine = new P(110);
        for (P f : new P[]{old, modern, nine}) { player(f); proto.put(f.id, f.protocol); f.at = new Location(over, 10.5, 64, 10.5); }

        BlockBreakEvent e = new BlockBreakEvent(block(over, 0), old.player);
        d.onBreak(e);
        GuardTest.check("1.12: breaking a block at y=0 is cancelled + message", e.isCancelled() && old.messages.size() == 1
                && old.messages.get(0).contains("26.3"));
        e = new BlockBreakEvent(block(over, -30), nine.player);
        d.onBreak(e);
        GuardTest.check("1.9: breaking at y=-30 is cancelled", e.isCancelled());
        e = new BlockBreakEvent(block(over, 1), old.player);
        d.onBreak(e);
        GuardTest.check("1.12: y=1 and above still breaks normally", !e.isCancelled());
        e = new BlockBreakEvent(block(over, -40), modern.player);
        d.onBreak(e);
        GuardTest.check("26.3 players can mine below y=0", !e.isCancelled() && modern.messages.isEmpty());
        e = new BlockBreakEvent(block(nether, 0), old.player);
        d.onBreak(e);
        GuardTest.check("Nether bedrock-level blocks unaffected", !e.isCancelled());
        e = new BlockBreakEvent(block(over, -5), old.player);
        d.onBreak(e);
        GuardTest.check("message not spammed (one per 4 s)", e.isCancelled() && old.messages.size() == 1);

        move(d, old, new Location(over, 20.5, 5, 20.5));
        move(d, old, new Location(over, 21.5, -0.5, 20.5, 90f, 10f));
        GuardTest.check("1.12 dropping below y=0 is put back on the last safe spot", old.teleportedTo != null
                && old.teleportedTo.getY() == 5 && old.teleportedTo.getX() == 20.5 && old.fall == 0f);
        GuardTest.check("keeps the direction they were looking", old.teleportedTo.getYaw() == 90f && old.teleportedTo.getPitch() == 10f);

        P fresh = new P(340); player(fresh); proto.put(fresh.id, 340); fresh.at = new Location(over, 3.5, 70, 3.5);
        fresh.onGround = false;
        move(d, fresh, new Location(over, 3.5, -10, 3.5));
        GuardTest.check("no safe spot yet: lifted to the top block above", fresh.teleportedTo != null && fresh.teleportedTo.getY() == 71);

        modern.teleportedTo = null;
        move(d, modern, new Location(over, 0.5, -50, 0.5));
        GuardTest.check("26.3 players are never moved", modern.teleportedTo == null);

        P endP = new P(340); player(endP); proto.put(endP.id, 340); endP.at = new Location(end, 0.5, 50, 0.5);
        move(d, endP, new Location(end, 0.5, -10, 0.5));
        GuardTest.check("End void still kills old clients (no rescue there)", endP.teleportedTo == null);

        loggedIn[0] = false;
        P limbo = new P(340); player(limbo); proto.put(limbo.id, 340); limbo.at = new Location(over, 1.5, -20, 1.5);
        move(d, limbo, new Location(over, 1.5, -20.2, 1.5));
        GuardTest.check("not moved before AuthMe login", limbo.teleportedTo == null);
        loggedIn[0] = true;
        move(d, limbo, new Location(over, 1.5, -20.4, 1.5));
        GuardTest.check("moved once logged in", limbo.teleportedTo != null && limbo.teleportedTo.getY() >= 1);

        proto.put(old.id, 775);
        d.onQuit(new PlayerQuitEvent(old.player, "bye"));
        e = new BlockBreakEvent(block(over, -5), old.player);
        d.onBreak(e);
        GuardTest.check("version is re-read after rejoining (switched to 26.3)", !e.isCancelled());

        proto.remove(nine.id);
        LegacyDepth none = new LegacyDepth(p -> null, p -> true);
        e = new BlockBreakEvent(block(over, -5), nine.player);
        none.onBreak(e);
        GuardTest.check("no ViaVersion answer = treated as modern (never blocks by mistake)", !e.isCancelled());
        GuardTest.check("viaProtocol() without ViaVersion returns -1", LegacyDepth.viaProtocol().apply(nine.player) == -1);
    }
}
