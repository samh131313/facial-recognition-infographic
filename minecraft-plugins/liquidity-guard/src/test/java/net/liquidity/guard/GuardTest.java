package net.liquidity.guard;

import fr.xephi.authme.events.LoginEvent;
import fr.xephi.authme.events.LogoutEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import org.bukkit.potion.PotionEffectType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Plain-JVM tests: fake players/inventories built with java.lang.reflect.Proxy, real Bukkit and
 * AuthMe event classes. Run: java -cp <api jars>:<classes> net.liquidity.guard.GuardTest
 */
public final class GuardTest {

    static int passed, failed;
    static final Map<UUID, Player> ONLINE = new HashMap<>();

    /** A fake player: inventory of 41 slots like 1.12 (36 storage + 4 armor + offhand). */
    static final class Fake {
        final UUID id = UUID.randomUUID();
        final String name;
        ItemStack[] slots = new ItemStack[41];
        boolean online = true;
        boolean bypass;
        final Set<String> perms = new HashSet<>();
        Location teleportedTo;
        final List<String> messages = new ArrayList<>();
        final List<ItemStack> dropped = new ArrayList<>();
        int fire, air = 300, food = 20, noDamageTicks;
        boolean sprinting;
        org.bukkit.util.Vector velocity = new org.bukkit.util.Vector(0, 0, 0);
        final List<String> effects2 = new ArrayList<>();
        ItemStack mainHand;
        float exhaustion;
        double x = 0, y = 64, z = 0;
        String worldName = "world";
        float fall;
        boolean onGround = true, dead;
        final Map<Integer, org.bukkit.potion.PotionEffect> effects = new HashMap<>();
        Player player;
        Fake(String name) { this.name = name; }
    }

    static Player make(Fake f) {
        PlayerInventory inv = (PlayerInventory) Proxy.newProxyInstance(GuardTest.class.getClassLoader(),
                new Class[]{PlayerInventory.class}, (pr, m, a) -> {
                    switch (m.getName()) {
                        case "getContents": return f.slots.clone();
                        case "getSize": return f.slots.length;
                        case "getItemInMainHand": return f.mainHand;
                        case "setContents": {
                            ItemStack[] in = (ItemStack[]) a[0];
                            if (in.length > f.slots.length) throw new IllegalArgumentException("too big");
                            ItemStack[] n = new ItemStack[f.slots.length];
                            System.arraycopy(in, 0, n, 0, in.length);
                            f.slots = n;
                            return null;
                        }
                        case "addItem": {
                            HashMap<Integer, ItemStack> left = new HashMap<>();
                            ItemStack[] items = (ItemStack[]) a[0];
                            for (int k = 0; k < items.length; k++) {
                                boolean placed = false;
                                for (int i = 0; i < 36; i++) {
                                    if (f.slots[i] == null) { f.slots[i] = items[k].clone(); placed = true; break; }
                                }
                                if (!placed) left.put(k, items[k]);
                            }
                            return left;
                        }
                        case "hashCode": return System.identityHashCode(pr);
                        case "equals": return pr == a[0];
                        default: throw new UnsupportedOperationException("inventory." + m.getName());
                    }
                });
        World world = (World) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{World.class}, (pr, m, a) -> {
            if (m.getName().equals("dropItemNaturally")) { f.dropped.add((ItemStack) a[1]); return null; }
            if (m.getName().equals("getName")) return f.worldName;
            if (m.getName().equals("playSound")) { f.effects2.add("sound:" + a[1]); return null; }
            if (m.getName().equals("hashCode")) return 1;
            if (m.getName().equals("equals")) return pr == a[0];
            throw new UnsupportedOperationException("world." + m.getName());
        });
        Player p = (Player) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{Player.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getUniqueId": return f.id;
                case "getName": case "getDisplayName": return f.name;
                case "getInventory": return inv;
                case "isOnline": return f.online;
                case "updateInventory": return null;
                case "sendMessage": f.messages.add(String.valueOf(a[0])); return null;
                case "hasPermission": return (f.bypass && CombatTag.BYPASS.equals(a[0])) || f.perms.contains(String.valueOf(a[0]));
                case "teleport": f.teleportedTo = (Location) a[0]; return true;
                case "getHealth": return 20.0;
                case "getWorld": return world;
                case "getLocation": return new Location(world, f.x, f.y, f.z);
                case "getFoodLevel": return f.food;
                case "getNoDamageTicks": return f.noDamageTicks;
                case "setNoDamageTicks": f.noDamageTicks = (Integer) a[0]; return null;
                case "getMaximumNoDamageTicks": return 20;
                case "getVelocity": return f.velocity.clone();
                case "setVelocity": f.velocity = (org.bukkit.util.Vector) a[0]; return null;
                case "playEffect": f.effects2.add(String.valueOf(a[0])); return null;
                case "isSprinting": return f.sprinting;
                case "setFoodLevel": f.food = (Integer) a[0]; return null;
                case "getExhaustion": return f.exhaustion;
                case "setExhaustion": f.exhaustion = (Float) a[0]; return null;
                case "getServer": return Bukkit.getServer();
                case "getFireTicks": return f.fire;
                case "setFireTicks": f.fire = (Integer) a[0]; return null;
                case "getRemainingAir": return f.air;
                case "setRemainingAir": f.air = (Integer) a[0]; return null;
                case "getMaximumAir": return 300;
                case "getFallDistance": return f.fall;
                case "setFallDistance": f.fall = (Float) a[0]; return null;
                case "isOnGround": return f.onGround;
                case "isDead": return f.dead;
                case "getActivePotionEffects": return new ArrayList<>(f.effects.values());
                case "addPotionEffect": { org.bukkit.potion.PotionEffect fx = (org.bukkit.potion.PotionEffect) a[0]; f.effects.put(fx.getType().getId(), fx); return true; }
                case "removePotionEffect": f.effects.remove(((org.bukkit.potion.PotionEffectType) a[0]).getId()); return null;
                case "hashCode": return f.id.hashCode();
                case "equals": return pr == a[0];
                case "toString": return "Fake(" + f.name + ")";
                default: throw new UnsupportedOperationException("player." + m.getName());
            }
        });
        f.player = p;
        ONLINE.put(f.id, p);
        return p;
    }

    /** Fake overworld for random teleport: column type decided by x (see terrain()). */
    static World TERRAIN_WORLD;
    static java.util.function.IntFunction<Material[]> TERRAIN; // x -> {ground, feet, head} at the surface
    static boolean MODERN_HEIGHT = false;

    static final java.util.Set<String> LOADED_CHUNKS = new java.util.HashSet<>();
    static final boolean[] CHECKED_BEFORE_LOADED = {false};

    static World makeTerrain() {
        World[] self = new World[1];
        self[0] = (World) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{World.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getName": return "world";
                case "getMaxHeight": return 320;
                case "getChunkAt": LOADED_CHUNKS.add(a[0] + "," + a[1]); return null;
                case "getHighestBlockYAt": {
                    for (int[] c : RandomTeleport.neighbourChunks((Integer) a[0], (Integer) a[1])) {
                        if (!LOADED_CHUNKS.contains(c[0] + "," + c[1])) CHECKED_BEFORE_LOADED[0] = true;
                    }
                    return MODERN_HEIGHT ? 69 : 70;
                }
                case "getBlockAt": {
                    int x = (Integer) a[0], y = (Integer) a[1];
                    Material[] col = TERRAIN.apply(x);
                    Material type = y <= 68 ? Material.STONE : y == 69 ? col[0] : y == 70 ? col[1] : y == 71 ? col[2] : Material.AIR;
                    return Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{org.bukkit.block.Block.class}, (bp, bm, ba) -> {
                        switch (bm.getName()) {
                            case "getType": return type;
                            case "getY": return y;
                            case "hashCode": return y;
                            case "equals": return bp == ba[0];
                            default: throw new UnsupportedOperationException("block." + bm.getName());
                        }
                    });
                }
                case "hashCode": return 5;
                case "toString": return "TerrainWorld";
                case "equals": return pr == a[0];
                default: throw new UnsupportedOperationException("terrainWorld." + m.getName());
            }
        });
        return self[0];
    }

    static void installServer() {
        org.bukkit.inventory.ItemFactory items = (org.bukkit.inventory.ItemFactory) Proxy.newProxyInstance(
                GuardTest.class.getClassLoader(), new Class[]{org.bukkit.inventory.ItemFactory.class}, (pr, m, a) -> {
                    switch (m.getName()) {
                        case "equals": return a.length == 2 ? java.util.Objects.equals(a[0], a[1]) : pr == a[0];
                        case "getItemMeta": return null;
                        case "hashCode": return 11;
                        default: throw new UnsupportedOperationException("itemFactory." + m.getName());
                    }
                });
        Server s = (Server) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{Server.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getName": return "FakeServer";
                case "getVersion": case "getBukkitVersion": return "test";
                case "getLogger": return Logger.getLogger("fake");
                case "isPrimaryThread": return true;
                case "getItemFactory": return items;
                case "getOnlinePlayers": return new ArrayList<>(ONLINE.values());
                case "getWorld": return TERRAIN_WORLD;
                case "getPlayerExact": for (Player op : ONLINE.values()) if (op.getName().equalsIgnoreCase(String.valueOf(a[0]))) return op; return null;
                case "getPlayer": return a[0] instanceof UUID ? ONLINE.get(a[0]) : null;
                case "hashCode": return 7;
                case "equals": return pr == a[0];
                default: throw new UnsupportedOperationException("server." + m.getName());
            }
        });
        Bukkit.setServer(s);
    }

    static void check(String what, boolean ok, String detail) {
        check(what + (ok ? "" : " (" + detail + ")"), ok);
    }

    static void check(String what, boolean ok) {
        if (ok) { passed++; System.out.println("  PASS " + what); }
        else { failed++; System.out.println("  FAIL " + what); }
    }

    static ItemStack it(Material m, int n) { return new ItemStack(m, n); }

    static boolean empty(Fake f) {
        for (ItemStack i : f.slots) if (i != null && i.getType() != Material.AIR) return false;
        return true;
    }

    static int count(Fake f, Material m) {
        int c = 0;
        for (ItemStack i : f.slots) if (i != null && i.getType() == m) c += i.getAmount();
        for (ItemStack i : f.dropped) if (i.getType() == m) c += i.getAmount();
        return c;
    }

    static Fake loaded(String name) {
        Fake f = new Fake(name);
        f.slots[0] = it(Material.DIAMOND_SWORD, 1);
        f.slots[5] = it(Material.DIAMOND, 30);
        f.slots[35] = it(Material.GOLDEN_APPLE, 3);
        f.slots[39] = it(Material.DIAMOND_HELMET, 1);   // armor slot
        f.slots[40] = it(Material.SHIELD, 1);           // offhand
        make(f);
        return f;
    }

    static boolean original(Fake f) {
        return f.slots[0] != null && f.slots[0].getType() == Material.DIAMOND_SWORD
                && f.slots[5] != null && f.slots[5].getType() == Material.DIAMOND && f.slots[5].getAmount() == 30
                && f.slots[35] != null && f.slots[35].getType() == Material.GOLDEN_APPLE
                && f.slots[39] != null && f.slots[39].getType() == Material.DIAMOND_HELMET
                && f.slots[40] != null && f.slots[40].getType() == Material.SHIELD;
    }

    static void dragonAndPingTests() throws Exception {
        System.out.println("Dragon guard");
        Map<String, Material> endBlocks = new HashMap<>();
        List<Entity> dragons = new ArrayList<>();
        World[] endRef = new World[1];
        endRef[0] = (World) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{World.class}, (pr, m, a) -> {
            switch (m.getName()) {
                case "getEnvironment": return World.Environment.THE_END;
                case "getName": return "world_the_end";
                case "getEntitiesByClass": { List<Entity> live = new ArrayList<>(); for (Entity en : dragons) if (!((boolean) en.isDead())) live.add(en); return live; }
                case "getBlockAt": {
                    String k = a[0] + "," + a[1] + "," + a[2];
                    return Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{org.bukkit.block.Block.class}, (bp, bm, ba) -> {
                        switch (bm.getName()) {
                            case "getType": return endBlocks.getOrDefault(k, Material.AIR);
                            case "setType": endBlocks.put(k, (Material) ba[0]); return null;
                            case "hashCode": return k.hashCode();
                            case "equals": return bp == ba[0];
                            default: throw new UnsupportedOperationException("endBlock." + bm.getName());
                        }
                    });
                }
                case "hashCode": return 9;
                case "equals": return pr == a[0];
                case "toString": return "End";
                default: throw new UnsupportedOperationException("end." + m.getName());
            }
        });
        World end = endRef[0];
        java.util.function.Supplier<org.bukkit.entity.EnderDragon> newDragon = () -> {
            UUID id = UUID.randomUUID(); boolean[] dead = {false};
            org.bukkit.entity.EnderDragon d = (org.bukkit.entity.EnderDragon) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{org.bukkit.entity.EnderDragon.class}, (pr, m, a) -> {
                switch (m.getName()) {
                    case "getUniqueId": return id;
                    case "getWorld": return end;
                    case "remove": dead[0] = true; return null;
                    case "isDead": return dead[0];
                    case "getType": return org.bukkit.entity.EntityType.ENDER_DRAGON;
                    case "getLocation": return new Location(end, 0, 80, 0);
                    case "hashCode": return id.hashCode();
                    case "equals": return pr == a[0];
                    case "toString": return "Dragon(" + id + ")";
                    default: throw new UnsupportedOperationException("dragon." + m.getName());
                }
            });
            dragons.add(d); return d;
        };
        File ddir = Files.createTempDirectory("ldragon").toFile();
        DragonGuard dg = new DragonGuard(null, ddir, Logger.getLogger("dragon"), true);
        check("starts out knowing the dragon was already beaten", dg.beaten());
        org.bukkit.entity.EnderDragon lost = newDragon.get();
        dg.onSpawn(new CreatureSpawnEvent(lost, CreatureSpawnEvent.SpawnReason.DEFAULT));
        org.bukkit.entity.EnderDragon replacement = newDragon.get();
        dg.onSpawn(new CreatureSpawnEvent(replacement, CreatureSpawnEvent.SpawnReason.DEFAULT));
        check("a replacement dragon removes the older loaded one (no duplicates)", lost.isDead() && !replacement.isDead());
        org.bukkit.entity.EnderDragon ghost = newDragon.get(); // an old copy saved in an unloaded chunk
        org.bukkit.Chunk chunk = (org.bukkit.Chunk) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{org.bukkit.Chunk.class}, (pr, m, a) -> {
            if (m.getName().equals("getEntities")) return new Entity[]{ghost, replacement};
            if (m.getName().equals("getWorld")) return end;
            if (m.getName().equals("hashCode")) return 1;
            if (m.getName().equals("equals")) return pr == a[0];
            throw new UnsupportedOperationException("chunk." + m.getName());
        });
        dg.onChunkLoad(new org.bukkit.event.world.ChunkLoadEvent(chunk, false));
        check("an old duplicate saved in a chunk is removed when it loads", ghost.isDead() && !replacement.isDead());
        check("the newest dragon is remembered across restarts", replacement.getUniqueId().equals(new DragonGuard(null, ddir, Logger.getLogger("dragon"), false).latest()));
        endBlocks.put("0,64,0", Material.DRAGON_EGG); // someone's display egg already on the portal
        java.util.Set<Location> before = DragonGuard.eggs(end);
        dg.onDeath(new EntityDeathEvent(replacement, new ArrayList<>()));
        endBlocks.put("0,63,0", Material.DRAGON_EGG); // what the 1.12 bug places at the end of the death animation
        int removedEggs = dg.removeNewEggs(end, before);
        check("an extra egg after a later kill is removed", removedEggs == 1 && endBlocks.get("0,63,0") == Material.AIR);
        check("...but an egg that was already there is left alone", endBlocks.get("0,64,0") == Material.DRAGON_EGG);
        File fdir = Files.createTempDirectory("lfirst").toFile();
        DragonGuard firstWorld = new DragonGuard(null, fdir, Logger.getLogger("dragon"), false);
        org.bukkit.entity.EnderDragon firstDragon = newDragon.get();
        firstWorld.onDeath(new EntityDeathEvent(firstDragon, new ArrayList<>()));
        check("in a world where it's never been beaten, the first kill keeps its egg (and is remembered)", firstWorld.beaten());

        System.out.println("/ping");
        Ping pinger = new Ping(pl -> pl.getName().equals("Laggy") ? 240 : 42);
        Fake pp = new Fake("Pinger"); make(pp);
        Fake laggy = new Fake("Laggy"); make(laggy);
        PlayerCommandPreprocessEvent pe = new PlayerCommandPreprocessEvent(pp.player, "/ping");
        pinger.onCommand(pe);
        check("/ping shows your ping in ms", pe.isCancelled() && pp.messages.get(pp.messages.size() - 1).contains("42 ms"));
        pinger.onCommand(new PlayerCommandPreprocessEvent(pp.player, "/ping laggy"));
        check("/ping <name> shows someone else's ping", pp.messages.get(pp.messages.size() - 1).contains("Laggy's ping") && pp.messages.get(pp.messages.size() - 1).contains("240 ms"));
        pinger.onCommand(new PlayerCommandPreprocessEvent(pp.player, "/essentials:ping nobody"));
        check("/ping for someone offline says so", pp.messages.get(pp.messages.size() - 1).contains("isn't online"));
        check("colors: green under 80 ms, red at 300+", Ping.describe(42).startsWith(org.bukkit.ChatColor.GREEN.toString()) && Ping.describe(320).startsWith(org.bukkit.ChatColor.RED.toString()));
        PlayerCommandPreprocessEvent np2 = new PlayerCommandPreprocessEvent(pp.player, "/pingpong");
        pinger.onCommand(np2);
        check("other commands are left alone", !np2.isCancelled());

    }

    static void linkTests() {
        System.out.println("Account links");
        check("'.' names refused for Java/web players", BedrockNames.refused(".Gamer", java.util.UUID.nameUUIDFromBytes("OfflinePlayer:.Gamer".getBytes())));
        check("'.' names allowed for Floodgate (Bedrock) players", !BedrockNames.refused(".Gamer", new java.util.UUID(0L, 12345L)));
        check("normal names unaffected", !BedrockNames.refused("Salami", java.util.UUID.nameUUIDFromBytes("OfflinePlayer:Salami".getBytes())));
            LinkBook b = new LinkBook(); java.util.Random r = new java.util.Random(1); long now = 1000;
            String c = b.newCode("Salami", now, r);
            check("link code is 6 chars", c.length() == 6);
            check("wrong code refused", !b.redeem("DiamondMiner3k", "ZZZZZZ", false, now).ok);
            check("code can't be used on the same account", !b.redeem("salami", c, false, now).ok);
            check("registered alias refused", !b.redeem("Bob", c, true, now).ok);
            check("expired code refused", !b.redeem("DiamondMiner3k", c, false, now + LinkBook.CODE_MS + 1).ok);
            c = b.newCode("Salami", now, r);
            LinkBook.Result ok = b.redeem("DiamondMiner3k", c.toLowerCase(), false, now);
            check("valid code links (case-insensitive) and kicks to rejoin", ok.ok && ok.kick && "Salami".equals(b.target("diamondminer3k")));
            check("code is one-use", !b.redeem("OtherAlt", c, false, now).ok);
            String c2 = b.newCode("Bob", now, r);
            check("a target can't become an alias (no chains)", !b.redeem("Salami", c2, false, now).ok);
            for (int i = 0; i < 4; i++) b.redeem("Guesser", "AAAAAA", false, now);
            check("5 wrong codes kicks", b.redeem("Guesser", "AAAAAA", false, now).kick);
            check("names with dots (Bedrock) can't link yet", !b.redeem(".Gamer", b.newCode("Bob", now, r), false, now).ok);
            try {
                java.io.File f = java.io.File.createTempFile("links", ".properties");
                b.save(f); LinkBook b2 = new LinkBook(); b2.load(f);
                check("links save and load", "Salami".equals(b2.target("DIAMONDMINER3K")));
                check("unlink removes all aliases of target", b2.unlink("salami").size() == 1 && b2.target("diamondminer3k") == null);
                f.delete();
            } catch (java.io.IOException e) { check("links file io: " + e, false); }
            }

    static void obbyPvpTests(YamlConfiguration cfg) {
        System.out.println("Obby: knockback-only PvP without armor wear");
        SpawnZone zone = new SpawnZone(null, cfg.getConfigurationSection("spawn-zone"));
        Fake hitter = new Fake("Hitter"); make(hitter); hitter.x = 48; hitter.y = 70; hitter.z = -134;
        Fake target = new Fake("Target"); make(target); target.x = 50; target.y = 70; target.z = -134;
        EntityDamageByEntityEvent hit = new EntityDamageByEntityEvent(hitter.player, target.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 7.0);
        zone.onPvp(hit);
        check("a hit inside the obby is cancelled (no damage, so no armor wear)", hit.isCancelled());
        check("...but the target is knocked back, away from the hitter", target.velocity.getX() > 0.35 && target.velocity.getY() > 0.3 && Math.abs(target.velocity.getZ()) < 1e-9,
                target.velocity.toString());
        check("...with the red hurt flash and hurt sound", target.effects2.contains("HURT") && target.effects2.contains("sound:ENTITY_PLAYER_HURT"));
        org.bukkit.util.Vector first = target.velocity.clone();
        EntityDamageByEntityEvent spam = new EntityDamageByEntityEvent(hitter.player, target.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 7.0);
        zone.onPvp(spam);
        check("spam-clicking doesn't stack knockback (vanilla half-second between hits)", spam.isCancelled() && target.velocity.equals(first));
        target.noDamageTicks = 0; target.velocity = new org.bukkit.util.Vector(0, 0, 0); hitter.sprinting = true;
        zone.onPvp(new EntityDamageByEntityEvent(hitter.player, target.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 7.0));
        check("sprint-hits knock back further, like vanilla", target.velocity.getX() > 0.85, target.velocity.toString());
        Fake outside = new Fake("Outside"); make(outside); outside.x = 80; outside.y = 70; outside.z = -134;
        Fake outHitter = new Fake("OutHitter"); make(outHitter); outHitter.x = 79; outHitter.y = 70; outHitter.z = -134;
        EntityDamageByEntityEvent normal = new EntityDamageByEntityEvent(outHitter.player, outside.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 7.0);
        zone.onPvp(normal);
        check("outside the obby, fights are normal (not cancelled)", !normal.isCancelled() && outside.velocity.length() == 0);
        Fake shooter = new Fake("Archer"); make(shooter); shooter.x = 44; shooter.y = 70; shooter.z = -134;
        Fake shot = new Fake("Shot"); make(shot); shot.x = 49; shot.y = 70; shot.z = -134;
        Arrow arrow = (Arrow) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{Arrow.class}, (pr, m, a) -> {
            if (m.getName().equals("getShooter")) return shooter.player;
            if (m.getName().equals("getLocation")) return new Location(null, 47, 71, -134);
            if (m.getName().equals("hashCode")) return 4;
            if (m.getName().equals("equals")) return pr == a[0];
            throw new UnsupportedOperationException("arrow." + m.getName());
        });
        EntityDamageByEntityEvent arrowHit = new EntityDamageByEntityEvent(arrow, shot.player, EntityDamageEvent.DamageCause.PROJECTILE, 6.0);
        zone.onPvp(arrowHit);
        check("arrows inside the obby: knockback, no damage", arrowHit.isCancelled() && shot.velocity.getX() > 0.35);
        CombatTag tag = new CombatTag(null, cfg.getConfigurationSection("combat"));
        tag.onHit(hit);
        PlayerCommandPreprocessEvent sp = new PlayerCommandPreprocessEvent(target.player, "/spawn");
        tag.onCommand(sp);
        check("obby hits still don't start combat", !sp.isCancelled());
        for (Material material : new Material[]{Material.DIAMOND_PICKAXE, Material.DIAMOND_SWORD,
                Material.DIAMOND_CHESTPLATE, Material.BOW, Material.ELYTRA, Material.SHIELD,
                Material.FISHING_ROD, Material.FLINT_AND_STEEL, Material.SHEARS}) {
            org.bukkit.event.player.PlayerItemDamageEvent wear = new org.bukkit.event.player.PlayerItemDamageEvent(target.player, it(material, 1), 1);
            zone.onItemDamage(wear);
            check("inner obby prevents durability loss: " + material, wear.isCancelled());
        }
        org.bukkit.event.player.PlayerItemDamageEvent normalWear = new org.bukkit.event.player.PlayerItemDamageEvent(outside.player, it(Material.DIAMOND_PICKAXE, 1), 1);
        zone.onItemDamage(normalWear);
        check("survival durability remains normal", !normalWear.isCancelled());
        outside.x = 41;
        normalWear = new org.bukkit.event.player.PlayerItemDamageEvent(outside.player, it(Material.DIAMOND_PICKAXE, 1), 1);
        zone.onItemDamage(normalWear);
        check("outer buffer does not receive free durability", !normalWear.isCancelled());
        YamlConfiguration disabled = new YamlConfiguration();
        disabled.set("enabled", false);
        SpawnZone disabledZone = new SpawnZone(null, disabled);
        org.bukkit.event.player.PlayerItemDamageEvent disabledWear = new org.bukkit.event.player.PlayerItemDamageEvent(target.player, it(Material.DIAMOND_SWORD, 1), 1);
        disabledZone.onItemDamage(disabledWear);
        check("disabled spawn zone does not cancel durability", !disabledWear.isCancelled());
        disabled.set("enabled", true); disabled.set("no-durability-loss", false);
        SpawnZone optedOut = new SpawnZone(null, disabled);
        disabledWear = new org.bukkit.event.player.PlayerItemDamageEvent(target.player, it(Material.DIAMOND_SWORD, 1), 1);
        optedOut.onItemDamage(disabledWear);
        check("durability protection can be disabled explicitly", !disabledWear.isCancelled());
    }

    static void backupTests() throws Exception {
        System.out.println("Nightly backup");
        java.time.LocalTime at = WorldBackup.parseTime("09:30");
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 6);
        check("not due before the set time", !WorldBackup.due(java.time.LocalDateTime.of(2026, 12, 6, 9, 29), at, today.minusDays(1)));
        check("due at the set time", WorldBackup.due(java.time.LocalDateTime.of(2026, 12, 6, 9, 30), at, today.minusDays(1)));
        check("only once a day", !WorldBackup.due(java.time.LocalDateTime.of(2026, 12, 6, 23, 0), at, today));
        check("a missed time (server was down) still runs later that day", WorldBackup.due(java.time.LocalDateTime.of(2026, 12, 6, 15, 0), at, today.minusDays(1)));
        check("\"4:30\" and junk times are understood", WorldBackup.parseTime("4:30").equals(java.time.LocalTime.of(4, 30))
                && WorldBackup.parseTime("nope").equals(java.time.LocalTime.of(4, 30)));
        File root = Files.createTempDirectory("lgbackup").toFile();
        File region = new File(root, "world/region"); region.mkdirs();
        Files.write(new File(region, "r.0.0.mca").toPath(), new byte[5000]);
        Files.write(new File(root, "world/level.dat").toPath(), "level".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(root, "world/session.lock").toPath(), "lock".getBytes(StandardCharsets.UTF_8));
        new File(root, "plugins/AuthMe").mkdirs();
        Files.write(new File(root, "plugins/AuthMe/authme.db").toPath(), "db".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(root, "plugins/Some.jar").toPath(), "jar".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(root, "plugins/AuthMe/inner.jar").toPath(), "jar".getBytes(StandardCharsets.UTF_8));
        YamlConfiguration bc = new YamlConfiguration();
        bc.set("worlds", java.util.Arrays.asList("world", "world_nether"));
        WorldBackup wb = new WorldBackup(null, bc, root);
        List<File> src = wb.sources();
        check("backs up the world folders that exist plus each plugin data folder",
                src.size() == 2 && src.get(0).getName().equals("world") && src.get(1).getName().equals("AuthMe"), src.toString());
        File zipFile = new File(root, "backups/smp-2026-12-06_0930.zip");
        WorldBackup.zip(root, src, zipFile);
        java.util.Set<String> names = new java.util.TreeSet<>();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(zipFile)) {
            z.stream().forEach(e -> names.add(e.getName()));
        }
        check("the zip has the region files, level.dat and plugin data, with paths from the server folder",
                names.contains("world/region/r.0.0.mca") && names.contains("world/level.dat") && names.contains("plugins/AuthMe/authme.db"), names.toString());
        check("...but no session.lock and no jars", !names.contains("world/session.lock") && names.stream().noneMatch(n -> n.endsWith(".jar")));
        check("no half-written .tmp is left behind", !new File(zipFile.getPath() + ".tmp").exists());
        for (int d = 1; d <= 9; d++) {
            Files.write(new File(root, "backups/smp-2026-11-0" + d + "_0930.zip").toPath(), new byte[1]);
        }
        Files.write(new File(root, "backups/keep-me.txt").toPath(), new byte[1]);
        List<File> removed = WorldBackup.prune(new File(root, "backups"), 7);
        String[] left = new File(root, "backups").list((dd, n) -> n.endsWith(".zip"));
        java.util.Arrays.sort(left);
        check("keeps only the newest 7 backups (oldest removed first)", removed.size() == 3 && left.length == 7
                && left[0].equals("smp-2026-11-04_0930.zip") && left[6].equals("smp-2026-12-06_0930.zip"), java.util.Arrays.toString(left));
        check("other files in the folder are left alone", new File(root, "backups/keep-me.txt").exists());
        File empty = Files.createTempDirectory("lgempty").toFile();
        check("with no backups yet, today's backup still runs after a restart", WorldBackup.lastBackupDay(empty).isBefore(java.time.LocalDate.now()));
        File one = Files.createTempDirectory("lgone").toFile();
        String todayIso = java.time.LocalDate.now().toString();
        Files.write(new File(one, "smp-" + todayIso + "_0930.zip").toPath(), new byte[1]);
        check("a restart after today's backup doesn't make a second one", WorldBackup.lastBackupDay(one).equals(java.time.LocalDate.now()));
        File old = Files.createTempDirectory("lgold").toFile();
        java.time.LocalDate recent = java.time.LocalDate.now().minusDays(1);
        Files.write(new File(old, "smp-" + recent + "_0124.zip").toPath(), new byte[1]);
        Files.write(new File(old, "smp-" + recent.minusDays(1) + "_0930.zip").toPath(), new byte[1]);
        check("the newest backup date is used (restarts can't skip a day)", WorldBackup.lastBackupDay(old).equals(recent));
    }

    /** Modern-server shape: a Player that also has Paper's playHurtAnimation(float). */
    public interface ModernHurt { void playHurtAnimation(float yaw); }

    static void portingTests() {
        System.out.println("26.3 porting");
        final List<String> calls = new ArrayList<>();
        Player legacy = (Player) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{Player.class}, (pr, m, a) -> {
            calls.add("legacy:" + m.getName());
            return null;
        });
        SpawnZone.playHurt(legacy);
        check("1.12 server: hurt flash uses EntityEffect.HURT", calls.size() == 1 && calls.get(0).equals("legacy:playEffect"), calls.toString());
        calls.clear();
        Player modern = (Player) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{Player.class, ModernHurt.class}, (pr, m, a) -> {
            calls.add("modern:" + m.getName());
            return null;
        });
        SpawnZone.playHurt(modern);
        check("26.x server: hurt flash uses playHurtAnimation, not the deprecated EntityEffect", calls.size() == 1 && calls.get(0).equals("modern:playHurtAnimation"), calls.toString());

        check("relog effect: junk token is skipped, not thrown", RelogState.effectType("not-an-effect") == null);
        check("relog effect: unknown numeric id is skipped", RelogState.effectType("9999") == null);
        PotionEffectType fake = null;
        try {
            fake = new PotionEffectType(25) {
                @Override public double getDurationModifier() { return 1; }
                @Override public String getName() { return "LQ_TEST_EFFECT"; }
                @Override public boolean isInstant() { return false; }
                @Override public org.bukkit.Color getColor() { return org.bukkit.Color.WHITE; }
            };
            PotionEffectType.registerPotionEffectType(fake);
        } catch (RuntimeException | AbstractMethodError ex) {
            System.out.println("  (could not register a fake effect on this API: " + ex + ")");
        }
        if (fake != null && PotionEffectType.getById(25) == fake) {
            check("relog effect: legacy numeric id from a 1.12 file resolves", RelogState.effectType("25") == fake);
            check("relog effect: name fallback resolves", RelogState.effectType("LQ_TEST_EFFECT") == fake);
        }
    }

    public static void main(String[] args) throws Exception {
        installServer();
        File dir = Files.createTempDirectory("lguard").toFile();
        Set<UUID> authed = new HashSet<>();
        LoginInventoryGuard g = new LoginInventoryGuard(null, dir, Logger.getLogger("guard"), p -> authed.contains(p.getUniqueId()));

        System.out.println("Inventory guard");
        Fake a = loaded("Salami");
        g.onJoin(new PlayerJoinEvent(a.player, ""));
        check("impostor sees an empty inventory after join (incl. armor + offhand)", empty(a));
        check("items saved to a file", g.heldFile(a.player).exists());
        authed.add(a.id);
        g.onLogin(new LoginEvent(a.player));
        check("after AuthMe login every item is back in the same slot", original(a));
        check("held file gone after restore", !g.heldFile(a.player).exists());
        check("a copy is kept in restored/", new File(dir, "restored").listFiles().length == 1);
        g.onLogin(new LoginEvent(a.player));
        check("a second login event doesn't duplicate anything", count(a, Material.DIAMOND) == 30);

        Fake b = loaded("Imposter");
        g.onJoin(new PlayerJoinEvent(b.player, ""));
        g.onQuit(new PlayerQuitEvent(b.player, ""));
        check("leaving without logging in puts items back before the server saves", original(b));

        Fake c = loaded("Crash");
        g.onJoin(new PlayerJoinEvent(c.player, ""));
        c.slots = new ItemStack[41];   // server crashed: saved player file was empty
        g.simulateRestart();           // memory is gone; only the file on disk is left
        g.onJoin(new PlayerJoinEvent(c.player, ""));
        check("after a crash, rejoining doesn't overwrite the saved file", g.heldFile(c.player).exists());
        authed.add(c.id);
        g.onLogin(new LoginEvent(c.player));
        check("after a crash, login still gives everything back (read from the file)", original(c));

        Fake d = loaded("Kit");
        g.onJoin(new PlayerJoinEvent(d.player, ""));
        d.slots[3] = it(Material.BREAD, 16);    // e.g. a first-join kit given after our join handler
        g.check(d.player);
        check("items given before login are hidden too", empty(d));
        check("...and both the original items and the kit are in the file", g.heldFile(d.player).exists());
        authed.add(d.id);
        g.check(d.player);
        check("the 1-second check restores after login (no event needed)", original(d));
        check("...and the kit items are kept", count(d, Material.BREAD) == 16);

        Fake e = loaded("Already");
        authed.add(e.id);
        g.onJoin(new PlayerJoinEvent(e.player, ""));
        check("a player already logged in (session) is left alone", original(e) && !g.heldFile(e.player).exists());

        Fake f = loaded("LogoutCmd");
        authed.add(f.id);
        authed.remove(f.id);
        g.onLogout(new LogoutEvent(f.player));
        check("/logout hides the inventory again", empty(f));
        authed.add(f.id);
        g.onLogin(new LoginEvent(f.player));
        check("and logging back in restores it", original(f));

        Fake h = loaded("Corrupt");
        Files.write(g.heldFile(h.player).toPath(), "slots: [[[ not yaml".getBytes(StandardCharsets.UTF_8));
        ItemStack[] before = h.slots.clone();
        g.onJoin(new PlayerJoinEvent(h.player, ""));
        check("an unreadable file means the inventory is left alone (nothing lost)", Arrays.equals(before, h.slots));

        Fake k = loaded("Full");
        g.onJoin(new PlayerJoinEvent(k.player, ""));
        for (int i = 0; i < 36; i++) k.slots[i] = it(Material.DIRT, 64);   // inventory somehow filled
        authed.add(k.id);
        g.restore(k.player);
        check("if the inventory got filled, saved items win and extras drop at the feet", original(k)
                && count(k, Material.DIRT) == 36 * 64);

        Fake m = loaded("Everyone");
        g.onJoin(new PlayerJoinEvent(m.player, ""));
        g.restoreEveryone();
        check("plugin shutdown gives items back to players still logging in", original(m));

        System.out.println("Combat tag");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new InputStreamReader(
                GuardTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        CombatTag ct = new CombatTag(null, cfg.getConfigurationSection("combat"));
        Fake x = new Fake("Attacker"); make(x);
        Fake y = new Fake("Victim"); make(y);
        Fake z = new Fake("Bystander"); make(z);

        PlayerCommandPreprocessEvent pre = new PlayerCommandPreprocessEvent(x.player, "/spawn");
        ct.onCommand(pre);
        check("not in combat: /spawn allowed", !pre.isCancelled());

        ct.onHit(new EntityDamageByEntityEvent(x.player, y.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0));
        check("both players told they're in combat", !x.messages.isEmpty() && !y.messages.isEmpty());
        String[] blockedCmds = {"/spawn", "/home base", "/tpa Bob", "/tpahere Bob", "/tpaccept", "/tpyes",
                "/tpr", "/rtp", "/wild", "/back", "/warp shop", "/tp 0 64 0", "/essentials:tpa Bob", "/ESSENTIALS:SPAWN",
                "/ehome", "/etpr", "/minecraft:tp Bob", "/top", "/jump"};
        boolean allBlocked = true;
        for (String cmd : blockedCmds) {
            PlayerCommandPreprocessEvent ev = new PlayerCommandPreprocessEvent(y.player, cmd);
            ct.onCommand(ev);
            if (!ev.isCancelled()) { allBlocked = false; System.out.println("    not blocked: " + cmd); }
        }
        check("victim: all " + blockedCmds.length + " teleport commands blocked", allBlocked);
        PlayerCommandPreprocessEvent atk = new PlayerCommandPreprocessEvent(x.player, "/home");
        ct.onCommand(atk);
        check("attacker is blocked too", atk.isCancelled());

        String[] allowed = {"/msg Bob hi", "/sethome base", "/homes", "/tpdeny", "/tpacancel", "/list", "/login x", "/r hi", "/tps", "/spawnmob"};
        boolean noneBlocked = true;
        for (String cmd : allowed) {
            PlayerCommandPreprocessEvent ev = new PlayerCommandPreprocessEvent(y.player, cmd);
            ct.onCommand(ev);
            if (ev.isCancelled()) { noneBlocked = false; System.out.println("    wrongly blocked: " + cmd); }
        }
        check("other commands still work in combat (" + allowed.length + " checked)", noneBlocked);

        PlayerCommandPreprocessEvent by = new PlayerCommandPreprocessEvent(z.player, "/spawn");
        ct.onCommand(by);
        check("bystander not affected", !by.isCancelled());

        Location from = new Location(null, 0, 64, 0), to = new Location(null, 100, 64, 100);
        PlayerTeleportEvent warm = new PlayerTeleportEvent(x.player, from, to, PlayerTeleportEvent.TeleportCause.COMMAND);
        ct.onTeleport(warm);
        check("an Essentials warmup that finishes during combat is cancelled", warm.isCancelled());
        PlayerTeleportEvent pearl = new PlayerTeleportEvent(x.player, from, to, PlayerTeleportEvent.TeleportCause.ENDER_PEARL);
        ct.onTeleport(pearl);
        check("ender pearls still work", !pearl.isCancelled());
        PlayerTeleportEvent plug = new PlayerTeleportEvent(x.player, from, to, PlayerTeleportEvent.TeleportCause.PLUGIN);
        ct.onTeleport(plug);
        check("plugin teleports (AuthMe etc.) still work", !plug.isCancelled());

        Fake s = new Fake("Shooter"); make(s);
        Fake t = new Fake("Target"); make(t);
        Arrow arrow = (Arrow) Proxy.newProxyInstance(GuardTest.class.getClassLoader(), new Class[]{Arrow.class}, (pr, mm, aa) -> {
            if (mm.getName().equals("getShooter")) return s.player;
            if (mm.getName().equals("hashCode")) return 3;
            if (mm.getName().equals("equals")) return pr == aa[0];
            throw new UnsupportedOperationException("arrow." + mm.getName());
        });
        ct.onHit(new EntityDamageByEntityEvent(arrow, t.player, EntityDamageEvent.DamageCause.PROJECTILE, 3.0));
        PlayerCommandPreprocessEvent sh = new PlayerCommandPreprocessEvent(s.player, "/spawn");
        ct.onCommand(sh);
        check("bow shots tag the shooter", sh.isCancelled());

        Fake self = new Fake("Self"); make(self);
        ct.onHit(new EntityDamageByEntityEvent(self.player, self.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1.0));
        PlayerCommandPreprocessEvent se = new PlayerCommandPreprocessEvent(self.player, "/spawn");
        ct.onCommand(se);
        check("hurting yourself doesn't tag you", !se.isCancelled());

        Fake op = new Fake("Op"); op.bypass = true; make(op);
        ct.onHit(new EntityDamageByEntityEvent(op.player, z.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1.0));
        PlayerCommandPreprocessEvent opc = new PlayerCommandPreprocessEvent(op.player, "/spawn");
        ct.onCommand(opc);
        check("bypass permission is never tagged", !opc.isCancelled());

        Fake ko1 = new Fake("Obby1"); make(ko1);
        Fake ko2 = new Fake("Obby2"); make(ko2);
        ct.onHit(new EntityDamageByEntityEvent(ko1.player, ko2.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 0.0));
        PlayerCommandPreprocessEvent kb = new PlayerCommandPreprocessEvent(ko2.player, "/spawn");
        ct.onCommand(kb);
        check("knockback-only hits (0 damage, e.g. the obby) don't start combat", !kb.isCancelled() && ko1.messages.isEmpty());
        boolean escapesBlocked = true;
        for (String cmd : new String[]{"/logout", "/authme:logout", "/suicide", "/essentials:suicide", "/esuicide"}) {
            PlayerCommandPreprocessEvent ev = new PlayerCommandPreprocessEvent(y.player, cmd);
            ct.onCommand(ev);
            if (!ev.isCancelled()) { escapesBlocked = false; System.out.println("    not blocked: " + cmd); }
        }
        check("/logout and /suicide are blocked in combat", escapesBlocked);
        check("combat lasts 10 seconds by default", y.messages.stream().anyMatch(msg -> msg.contains("10s")));
        ct.onDeath(new PlayerDeathEvent(y.player, new ArrayList<>(), 0, ""));
        PlayerCommandPreprocessEvent dead = new PlayerCommandPreprocessEvent(y.player, "/home");
        ct.onCommand(dead);
        check("dying ends combat", !dead.isCancelled());

        x.messages.clear();
        ct.endNow(x.player);
        ct.expire();
        PlayerCommandPreprocessEvent later = new PlayerCommandPreprocessEvent(x.player, "/spawn");
        ct.onCommand(later);
        check("after the timer runs out, teleports work again", !later.isCancelled());
        check("and the player is told they're out of combat", x.messages.size() == 1 && x.messages.get(0).contains("out of combat"));

        System.out.println("Relog state");
        for (int[] pt : new int[][]{{19, 0}, {1, 0}}) {
            final int id = pt[0];
            if (org.bukkit.potion.PotionEffectType.getById(id) == null) {
                org.bukkit.potion.PotionEffectType.registerPotionEffectType(new org.bukkit.potion.PotionEffectType(id) {
                    public double getDurationModifier() { return 1; }
                    public String getName() { return id == 19 ? "POISON" : "SPEED"; }
                    public boolean isInstant() { return false; }
                    public org.bukkit.Color getColor() { return org.bukkit.Color.GREEN; }
                });
            }
        }
        Set<UUID> online = new HashSet<>();
        RelogState rs = new RelogState(null, dir, Logger.getLogger("relog"), p -> online.contains(p.getUniqueId()));
        Fake burn = new Fake("Burner"); make(burn); online.add(burn.id);
        burn.fire = 160; burn.air = 40; burn.fall = 18f; burn.onGround = false;
        burn.effects.put(19, new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.getById(19), 400, 1, false, true));
        rs.onQuit(new PlayerQuitEvent(burn.player, ""));
        check("leaving while burning/drowning/falling/poisoned saves that state", rs.file(burn.id).exists());
        // AuthMe's login screen: moved to spawn, fire burned out, air refilled, fall reset, effects ticked down.
        burn.fire = 0; burn.air = 300; burn.fall = 0f; burn.effects.put(19, new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.getById(19), 20, 1, false, true));
        burn.onGround = false; // AuthMe put them back mid-air where they left
        rs.onLogin(new LoginEvent(burn.player));
        check("after login they're still on fire", burn.fire == 160, String.valueOf(burn.fire));
        check("...still short on air", burn.air == 40, String.valueOf(burn.air));
        check("...and their fall continues (18 blocks so far)", Math.abs(burn.fall - 18f) < 0.01, String.valueOf(burn.fall));
        org.bukkit.potion.PotionEffect poison = burn.effects.get(19);
        check("...and poison is back at its full remaining time", poison != null && poison.getDuration() == 400 && poison.getAmplifier() == 1);
        check("the saved state is used only once", !rs.file(burn.id).exists());
        burn.fire = 0; rs.onLogin(new LoginEvent(burn.player));
        check("logging in again doesn't re-apply it", burn.fire == 0);

        Fake calm = new Fake("Calm"); make(calm); online.add(calm.id);
        rs.onQuit(new PlayerQuitEvent(calm.player, ""));
        check("nothing is saved for a normal logout", !rs.file(calm.id).exists());

        Fake ground = new Fake("Grounded"); make(ground); online.add(ground.id);
        ground.fall = 9f; ground.onGround = false; rs.onQuit(new PlayerQuitEvent(ground.player, ""));
        ground.fall = 0f; ground.onGround = true; rs.onLogin(new LoginEvent(ground.player));
        check("a fall isn't applied if they're standing on the ground after login", ground.fall == 0f);

        Fake guest = new Fake("NotLoggedIn"); make(guest);
        guest.fire = 100; rs.onQuit(new PlayerQuitEvent(guest.player, ""));
        check("leaving from the login screen saves nothing (that state isn't real)", !rs.file(guest.id).exists());

        Fake corpse = new Fake("Dead"); make(corpse); online.add(corpse.id);
        corpse.fire = 100; corpse.dead = true; rs.onQuit(new PlayerQuitEvent(corpse.player, ""));
        check("leaving while dead saves nothing", !rs.file(corpse.id).exists());

        Fake water = new Fake("Diver"); make(water); online.add(water.id);
        water.air = 10; rs.onQuit(new PlayerQuitEvent(water.player, ""));
        water.air = 120; rs.onLogin(new LoginEvent(water.player));
        check("air is only ever lowered, never raised", water.air == 10);

        System.out.println("Spawn zone (obby): frozen hunger + sprint");
        SpawnZone zone = new SpawnZone(null, cfg.getConfigurationSection("spawn-zone"));
        Fake hungry = new Fake("Hungry"); make(hungry);
        hungry.food = 3; hungry.x = 49.5; hungry.y = 68; hungry.z = -133.5;
        zone.update(hungry.player);
        check("entering with 1.5 drumsticks: shown 3.5 so they can sprint", hungry.food == 7, String.valueOf(hungry.food));
        check("...their real hunger is remembered", Integer.valueOf(3).equals(zone.realFood(hungry.player)));
        org.bukkit.event.entity.FoodLevelChangeEvent drop = new org.bukkit.event.entity.FoodLevelChangeEvent(hungry.player, 6);
        zone.onFood(drop);
        check("hunger can't go down inside", drop.isCancelled());
        hungry.exhaustion = 3.5f; zone.update(hungry.player);
        check("sprinting/jumping inside doesn't build up exhaustion", hungry.exhaustion == 0f);
        org.bukkit.event.entity.FoodLevelChangeEvent eat = new org.bukkit.event.entity.FoodLevelChangeEvent(hungry.player, 12);
        zone.onFood(eat);
        check("eating inside counts toward real hunger (3 + 5 = 8)", !eat.isCancelled() && Integer.valueOf(8).equals(zone.realFood(hungry.player)) && eat.getFoodLevel() == 8,
                zone.realFood(hungry.player) + "/" + eat.getFoodLevel());
        hungry.food = eat.getFoodLevel();
        hungry.x = 80; zone.update(hungry.player);
        check("leaving puts back their real hunger (8), no free refill", hungry.food == 8, String.valueOf(hungry.food));
        check("...and they're no longer tracked", zone.realFood(hungry.player) == null);
        Fake full = new Fake("Full"); make(full);
        full.food = 18; full.x = 50; full.y = 100; full.z = -130;
        zone.update(full.player);
        check("a well-fed player's hunger isn't changed inside", full.food == 18);
        full.x = 50; full.z = -200; zone.update(full.player);
        check("...and is still 18 after leaving", full.food == 18);
        Fake outside = new Fake("Outside"); make(outside);
        outside.food = 2; outside.x = 70; outside.y = 68; outside.z = -134; zone.update(outside.player);
        check("the 15-block buffer outside the walls isn't part of it", outside.food == 2);
        Fake nether = new Fake("OtherWorld"); make(nether);
        nether.food = 2; nether.worldName = "world_nether"; nether.x = 49; nether.y = 68; nether.z = -134; zone.update(nether.player);
        check("same coordinates in another world don't count", nether.food == 2);
        Fake leaver = new Fake("Leaver"); make(leaver);
        leaver.food = 4; leaver.x = 49; leaver.y = 70; leaver.z = -134; zone.update(leaver.player);
        zone.onQuit(new PlayerQuitEvent(leaver.player, ""));
        check("logging out inside saves their real hunger (4), not the boosted 7", leaver.food == 4);
        Fake dies = new Fake("Dies"); make(dies);
        dies.food = 2; dies.x = 49; dies.y = 70; dies.z = -134; zone.update(dies.player);
        zone.onDeath(new PlayerDeathEvent(dies.player, new ArrayList<>(), 0, ""));
        check("dying inside forgets the stored hunger (respawn is full anyway)", zone.realFood(dies.player) == null);

        System.out.println("Safe random teleport");
        check("solid grass with air above is safe", RandomTeleport.safe(Material.GRASS, Material.AIR, Material.AIR));
        check("tall grass at the feet is fine", RandomTeleport.safe(Material.DIRT, Material.LONG_GRASS, Material.AIR));
        check("water is never a landing spot", !RandomTeleport.safe(Material.STATIONARY_WATER, Material.AIR, Material.AIR)
                && !RandomTeleport.safe(Material.SAND, Material.STATIONARY_WATER, Material.AIR));
        check("lava, cactus, magma, melting ice and cobwebs are rejected", !RandomTeleport.safe(Material.STATIONARY_LAVA, Material.AIR, Material.AIR)
                && !RandomTeleport.safe(Material.CACTUS, Material.AIR, Material.AIR) && !RandomTeleport.safe(Material.MAGMA, Material.AIR, Material.AIR)
                && !RandomTeleport.safe(Material.FROSTED_ICE, Material.AIR, Material.AIR) && !RandomTeleport.safe(Material.WEB, Material.AIR, Material.AIR));
        check("treetops (both leaf types), ice and packed ice are allowed", RandomTeleport.safe(Material.LEAVES, Material.AIR, Material.AIR)
                && RandomTeleport.safe(Material.LEAVES_2, Material.AIR, Material.AIR) && RandomTeleport.safe(Material.ICE, Material.AIR, Material.AIR)
                && RandomTeleport.safe(Material.PACKED_ICE, Material.AIR, Material.AIR));
        check("never inside the ground (solid block at feet or head)", !RandomTeleport.safe(Material.STONE, Material.STONE, Material.AIR)
                && !RandomTeleport.safe(Material.STONE, Material.AIR, Material.DIRT));
        TERRAIN_WORLD = makeTerrain();
        YamlConfiguration tpCfg = new YamlConfiguration();
        tpCfg.set("min-range", 7500); tpCfg.set("max-range", 100000); tpCfg.set("warmup-seconds", 0); tpCfg.set("cooldown-seconds", 30); tpCfg.set("tries", 40);
        RandomTeleport rtp = new RandomTeleport(null, tpCfg, new java.util.Random(42));
        boolean inRange = true;
        int far = 0, n = 4000;
        int[] quadrant = new int[4];
        for (int i = 0; i < n; i++) {
            int[] xz = rtp.pick();
            double dist = Math.hypot(xz[0] - 49, xz[1] + 134);
            if (dist < 7498 || dist > 100002) { inRange = false; break; }
            if (dist > 70000) far++;
            quadrant[(xz[0] >= 49 ? 1 : 0) + (xz[1] >= -134 ? 2 : 0)]++;
        }
        check("random spots are 7,500-100,000 blocks from spawn", inRange);
        // Distance is uniform between 7,500 and 100,000: beyond 70k is (100k-70k)/(100k-7.5k) = 32.4% of picks.
        double share = far / (double) n;
        check("every distance is equally likely (about 32% beyond 70k)", share > 0.29 && share < 0.36, String.format("%.1f%%", share * 100));
        int[][] around = RandomTeleport.neighbourChunks(-17, 40);
        check("the 3x3 chunks around a spot are found (block -17,40 is in chunk -2,2)", around.length == 9 && around[4][0] == -2 && around[4][1] == 2
                && around[0][0] == -3 && around[0][1] == 1 && around[8][0] == -1 && around[8][1] == 3);
        boolean balanced = true;
        for (int q : quadrant) if (q < n * 0.21 || q > n * 0.29) balanced = false;
        check("all four directions are equally likely", balanced, java.util.Arrays.toString(quadrant));
        // Mostly ocean: only x divisible by 7 is land. The search must skip all the water.
        TERRAIN = cx -> Math.floorMod(cx, 7) == 0 ? new Material[]{Material.GRASS, Material.AIR, Material.AIR}
                : new Material[]{Material.STATIONARY_WATER, Material.AIR, Material.AIR};
        Location spot = rtp.find(TERRAIN_WORLD);
        check("in a mostly-ocean area it still finds dry land", spot != null && Math.floorMod(spot.getBlockX(), 7) == 0 && spot.getBlockY() == 70,
                String.valueOf(spot));
        TERRAIN = cx -> new Material[]{Material.STATIONARY_WATER, Material.AIR, Material.AIR};
        check("if there's no land anywhere it gives up instead of dropping you in water", rtp.find(TERRAIN_WORLD) == null);
        check("every spot is checked only after its 3x3 chunks are loaded (so trees are already there)", !CHECKED_BEFORE_LOADED[0] && LOADED_CHUNKS.size() >= 9,
                LOADED_CHUNKS.size() + " chunks loaded");
        TERRAIN = cx -> new Material[]{Material.LEAVES, Material.AIR, Material.AIR};
        Location tree = rtp.find(TERRAIN_WORLD);
        check("a forest of treetops is a valid landing area", tree != null && tree.getBlockY() == 70);
        MODERN_HEIGHT = true;
        Location modernTree = rtp.find(TERRAIN_WORLD);
        check("modern highest-block semantics land above the block", modernTree != null && modernTree.getBlockY() == 70);
        MODERN_HEIGHT = false;
        TERRAIN = cx -> new Material[]{Material.DIRT, Material.LONG_GRASS, Material.AIR};
        Location grassy = rtp.find(TERRAIN_WORLD);
        check("lands on top of the ground, centered on the block", grassy != null && grassy.getBlockY() == 70 && Math.abs(grassy.getX() % 1) == 0.5);
        Fake roamer = new Fake("Roamer"); make(roamer); roamer.perms.add("essentials.tpr");
        PlayerCommandPreprocessEvent tpr = new PlayerCommandPreprocessEvent(roamer.player, "/tpr");
        rtp.onCommand(tpr);
        check("/tpr is handled here (Essentials' version never runs)", tpr.isCancelled());
        check("...and teleports to the safe spot", roamer.teleportedTo != null && roamer.teleportedTo.getBlockY() == 70);
        roamer.teleportedTo = null; roamer.messages.clear();
        rtp.onCommand(new PlayerCommandPreprocessEvent(roamer.player, "/essentials:rtp"));
        check("30-second cooldown applies (any alias)", roamer.teleportedTo == null && roamer.messages.stream().anyMatch(msg -> msg.contains("cooldown")));
        Fake noperm = new Fake("NoPerm"); make(noperm);
        PlayerCommandPreprocessEvent np = new PlayerCommandPreprocessEvent(noperm.player, "/wild");
        rtp.onCommand(np);
        check("needs the essentials.tpr permission", np.isCancelled() && noperm.teleportedTo == null);
        Fake fighter = new Fake("Fighter"); make(fighter); fighter.perms.add("essentials.tpr");
        Fake foe = new Fake("Foe"); make(foe);
        ct.onHit(new EntityDamageByEntityEvent(foe.player, fighter.player, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 3.0));
        PlayerCommandPreprocessEvent ftp = new PlayerCommandPreprocessEvent(fighter.player, "/tpr");
        ct.onCommand(ftp);
        if (!ftp.isCancelled()) rtp.onCommand(ftp);
        check("still blocked during combat", ftp.isCancelled() && fighter.teleportedTo == null);
        PlayerCommandPreprocessEvent other = new PlayerCommandPreprocessEvent(roamer.player, "/tpa Bob");
        rtp.onCommand(other);
        check("other commands are left alone", !other.isCancelled());

        System.out.println("Changelog");
        File cdir = Files.createTempDirectory("lchange").toFile();
        Files.copy(GuardTest.class.getResourceAsStream("/changelog.json"), new File(cdir, "changelog.json").toPath());
        Set<UUID> veterans = new HashSet<>();
        Changelog cl = new Changelog(cdir, Logger.getLogger("changelog"), veterans::contains);
        int shipped = cl.latest();
        check("the drafted changelog.json loads (latest version " + shipped + ")", shipped >= 1);
        UUID vet = UUID.randomUUID(); veterans.add(vet);
        java.net.InetAddress ip = java.net.InetAddress.getLoopbackAddress();
        org.bukkit.event.player.AsyncPlayerPreLoginEvent first = new org.bukkit.event.player.AsyncPlayerPreLoginEvent("Vet", ip, vet);
        cl.onPreLogin(first);
        String shown = first.getKickMessage();
        check("a returning player sees the notes before loading in", first.getLoginResult() == org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result.KICK_OTHER);
        check("...newest first, with titles and dates", shown.contains("Liquidity SMP update") && shown.matches("(?s).*(January|February|March|April|May|June|July|August|September|October|November|December) \\d{1,2}, \\d{4}.*"));
        check("...and how to continue + where to see everything", shown.contains("Back to server list") && shown.contains("SMP updates") && shown.contains("Full details on the website"));
        int lines = shown.split("\n").length;
        check("the screen stays short enough to fit (" + lines + " lines)", lines <= 17);
        int widest = 0; for (String ln : shown.replaceAll("\u00a7.", "").split("\n")) widest = Math.max(widest, ln.length());
        check("in-game lines are short (longest " + widest + " chars)", widest <= 72);
        org.bukkit.event.player.AsyncPlayerPreLoginEvent again = new org.bukkit.event.player.AsyncPlayerPreLoginEvent("Vet", ip, vet);
        cl.onPreLogin(again);
        check("joining again goes straight in (shown only once)", again.getLoginResult() == org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result.ALLOWED);
        UUID rookie = UUID.randomUUID();
        org.bukkit.event.player.AsyncPlayerPreLoginEvent fresh = new org.bukkit.event.player.AsyncPlayerPreLoginEvent("New", ip, rookie);
        cl.onPreLogin(fresh);
        check("brand-new players aren't shown old notes", fresh.getLoginResult() == org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result.ALLOWED && cl.seenVersion(rookie) == shipped);
        UUID banned = UUID.randomUUID(); veterans.add(banned);
        org.bukkit.event.player.AsyncPlayerPreLoginEvent ban = new org.bukkit.event.player.AsyncPlayerPreLoginEvent("Banned", ip, banned);
        ban.disallow(org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result.KICK_BANNED, "banned");
        cl.onPreLogin(ban);
        check("a refused join (ban, full server) doesn't use up the notes", ban.getKickMessage().equals("banned") && cl.seenVersion(banned) == 0);
        // Publish version 2: the veteran sees only the new notes; seen-state survives a restart.
        Files.write(new File(cdir, "changelog.json").toPath(), ("{\"entries\":[{\"version\":" + (shipped + 1) + ",\"date\":\"2026-12-08\",\"title\":\"Winter update\",\"changes\":[\"Snow everywhere\"]},"
                + "{\"version\":1,\"date\":\"2026-12-01\",\"title\":\"Safer teleports\",\"changes\":[\"x\"]}]}").getBytes(StandardCharsets.UTF_8));
        Changelog restarted = new Changelog(cdir, Logger.getLogger("changelog"), veterans::contains);
        org.bukkit.event.player.AsyncPlayerPreLoginEvent v2 = new org.bukkit.event.player.AsyncPlayerPreLoginEvent("Vet", ip, vet);
        restarted.onPreLogin(v2);
        check("a new update is shown once more after a restart", v2.getLoginResult() == org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result.KICK_OTHER
                && v2.getKickMessage().contains("Winter update") && !v2.getKickMessage().contains("Safer teleports"));
        UUID away = UUID.randomUUID(); veterans.add(away);
        org.bukkit.event.player.AsyncPlayerPreLoginEvent missed = new org.bukkit.event.player.AsyncPlayerPreLoginEvent("Away", ip, away);
        restarted.onPreLogin(missed);
        check("someone who missed several updates sees them all, newest first", missed.getKickMessage().indexOf("Winter update") < missed.getKickMessage().indexOf("Safer teleports")
                && missed.getKickMessage().contains("Safer teleports"));
        Files.write(new File(cdir, "changelog.json").toPath(), "{ not json".getBytes(StandardCharsets.UTF_8));
        restarted.reload();
        check("a broken changelog.json keeps the previous notes", restarted.latest() == shipped + 1);

        dragonAndPingTests();
        portingTests();
        obbyPvpTests(cfg);
        backupTests();

        System.out.println();
        CoordsTest.run();
        FullbrightTest.run();
        LegacyDepthTest.run();
        TradeTest.run();
        TradeTest.menu();
        linkTests();
        System.out.println("Obby ender chest");
        check("/ec: works inside the obby when logged in", ObbyEnderChest.refusal(true, false, false, true) == null);
        check("/ec: refused outside the obby", ObbyEnderChest.refusal(true, false, false, false).contains("inside the spawn obby"));
        check("/ec: refused before login", ObbyEnderChest.refusal(false, false, false, true).contains("Log in"));
        check("/ec: refused when dead or spectating", ObbyEnderChest.refusal(true, true, false, true) != null && ObbyEnderChest.refusal(true, false, true, true) != null);
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
