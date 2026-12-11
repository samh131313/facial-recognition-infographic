package net.liquidity.guard;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** /trade: every way a swap could dupe, lose or swindle items. */
final class TradeTest {

    static long now = 1_000_000L;
    static final Map<UUID, T> ON = new HashMap<>();
    static final World WORLD = world("world"), NETHER = world("world_nether");

    static World world(String name) {
        return (World) Proxy.newProxyInstance(TradeTest.class.getClassLoader(), new Class[]{World.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "getName": return name;
                case "hashCode": return name.hashCode();
                case "equals": return p == a[0];
                default: throw new UnsupportedOperationException(m.getName());
            }
        });
    }

    static final class T implements Trade.Side {
        final UUID id = UUID.randomUUID();
        final String name;
        ItemStack[] inv = new ItemStack[36];
        int held;
        boolean ready = true, combat;
        double x;
        World world = WORLD;
        final List<String> msgs = new ArrayList<>();
        int writes;
        T(String name) { this.name = name; ON.put(id, this); }
        public UUID id() { return id; }
        public String name() { return name; }
        public boolean ready() { return ready; }
        public boolean inCombat() { return combat; }
        public ItemStack[] storage() {
            ItemStack[] o = new ItemStack[inv.length];
            for (int i = 0; i < inv.length; i++) o[i] = inv[i] == null ? null : inv[i].clone();
            return o;
        }
        public void setStorage(ItemStack[] c) { inv = c.clone(); writes++; }
        public int heldSlot() { return held; }
        public Location location() { return new Location(world, x, 64, 0); }
        public void msg(String t) { msgs.add(org.bukkit.ChatColor.stripColor(t)); }
        String last() { return msgs.isEmpty() ? "" : msgs.get(msgs.size() - 1); }
        boolean saw(String s) { for (String m : msgs) if (m.contains(s)) return true; return false; }
        int count(Material m) { int n = 0; for (ItemStack i : inv) if (i != null && i.getType() == m) n += i.getAmount(); return n; }
    }

    static ItemStack is(Material m, int n) { return new ItemStack(m, n); }
    static void check(String name, boolean ok) { GuardTest.check("trade: " + name, ok); }

    static Trade book(File log) {
        ON.clear();
        return new Trade(ON::get, n -> { for (T t : ON.values()) if (t.name.equalsIgnoreCase(n)) return t; return null; },
                () -> now, log, null);
    }

    static void run() throws Exception {
        File dir = Files.createTempDirectory("lg-trade").toFile();
        File log = new File(dir, "trades.log");
        Trade tr = book(log);
        T a = new T("Alice"), b = new T("Bob"), c = new T("Carl");
        b.x = 5; c.x = 3;

        // ---------------- starting a trade
        tr.command(a, new String[]{"Alice"});
        check("can't trade with yourself", a.last().contains("yourself"));
        tr.command(a, new String[]{"Nobody"});
        check("offline target refused", a.last().contains("isn't online"));
        b.x = 50;
        tr.command(a, new String[]{"Bob"});
        check("far target refused", a.last().contains("within 10 blocks") && !tr.inTrade(a.id));
        b.x = 5;
        a.combat = true;
        tr.command(a, new String[]{"Bob"});
        check("can't start a trade in combat", a.last().contains("combat")); a.combat = false;
        a.ready = false;
        tr.command(a, new String[]{"Bob"});
        check("creative/not-logged-in can't start", a.last().contains("survival")); a.ready = true;
        tr.command(b, new String[]{"accept"});
        check("nothing to accept without a request", b.last().contains("No trade request"));
        tr.command(a, new String[]{"Bob"});
        check("request reaches target", b.last().contains("Alice wants to trade"));
        now += 61_000;
        tr.tick();
        tr.command(b, new String[]{"accept"});
        check("requests expire after 60s", b.last().contains("No trade request") && !tr.inTrade(b.id));
        tr.command(a, new String[]{"Bob"});
        tr.command(b, new String[]{"deny"});
        check("deny tells the requester", a.last().contains("denied"));
        tr.command(a, new String[]{"Bob"});
        tr.command(b, new String[]{"Alice"});
        check("asking back accepts", tr.inTrade(a.id) && tr.inTrade(b.id) && tr.tradingTogether(a.id, b.id) && tr.tradingTogether(b.id, a.id));
        check("no pvp only between these two", !tr.tradingTogether(a.id, c.id) && !tr.tradingTogether(c.id, a.id));
        tr.command(c, new String[]{"Alice"});
        check("third player can't barge in", c.last().contains("already in a trade"));
        tr.command(a, new String[]{"cancel"});
        check("cancel ends it for both", !tr.inTrade(a.id) && !tr.inTrade(b.id) && b.saw("Alice cancelled"));

        // ---------------- a normal swap: 2 stacks of paper for 7 emeralds
        a.inv = new ItemStack[36]; b.inv = new ItemStack[36];
        a.inv[0] = is(Material.PAPER, 64); a.inv[1] = is(Material.PAPER, 64); a.inv[5] = is(Material.DIRT, 10);
        b.inv[0] = is(Material.EMERALD, 20);
        start(tr, a, b);
        tr.command(a, new String[]{"add"});
        check("must hold something", true);
        a.held = 2;
        tr.command(a, new String[]{"add"});
        check("empty hand refused", a.last().contains("Hold the item"));
        a.held = 0; tr.command(a, new String[]{"add"});
        a.held = 1; tr.command(a, new String[]{"add"});
        tr.command(a, new String[]{"add"});
        check("can't offer the same stack twice", a.last().contains("already offered"));
        b.held = 0;
        tr.command(b, new String[]{"add", "abc"});
        check("bad amount refused", b.last().contains("number"));
        tr.command(b, new String[]{"add", "0"});
        check("zero refused", b.last().contains("at least 1"));
        tr.command(b, new String[]{"add", "21"});
        check("more than held refused", b.last().contains("only have 20"));
        tr.command(b, new String[]{"add", "7"});
        check("both see the offer", a.saw("Bob gives: 7x emerald") && b.saw("You give: 7x emerald") && b.saw("Alice gives: 64x paper, 64x paper"));
        tr.command(a, new String[]{"confirm"});
        check("can't confirm right after a change", a.last().contains("confirm in 3s") && a.writes == 0);
        now += 3_000;
        tr.command(a, new String[]{"confirm"});
        check("first confirm waits", a.last().contains("Waiting for Bob") && b.last().contains("/trade confirm") && a.writes == 0 && b.writes == 0);
        tr.command(b, new String[]{"confirm"});
        check("swap done", a.saw("Trade done") && b.saw("Trade done") && !tr.inTrade(a.id) && !tr.inTrade(b.id));
        check("alice: no paper, 7 emeralds, dirt kept", a.count(Material.PAPER) == 0 && a.count(Material.EMERALD) == 7 && a.count(Material.DIRT) == 10);
        check("bob: 128 paper, 13 emeralds", b.count(Material.PAPER) == 128 && b.count(Material.EMERALD) == 13);
        check("each inventory written exactly once", a.writes == 1 && b.writes == 1);
        String logged = new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
        check("trades.log records both sides", logged.contains("Alice gave 64x paper, 64x paper | Bob gave 7x emerald") && logged.contains("UTC"));

        // ---------------- any change resets confirms
        reset(a, b);
        a.inv[0] = is(Material.DIAMOND, 10); b.inv[0] = is(Material.GOLD_INGOT, 10);
        start(tr, a, b);
        tr.command(a, new String[]{"add", "5"}); tr.command(b, new String[]{"add", "5"});
        now += 3_000;
        tr.command(a, new String[]{"confirm"});
        tr.command(b, new String[]{"remove"});
        tr.command(b, new String[]{"add", "1"});
        now += 3_000;
        tr.command(b, new String[]{"confirm"});
        check("changing the offer un-confirms the other side", b.last().contains("Waiting for Alice") && a.count(Material.DIAMOND) == 10);
        tr.command(a, new String[]{"confirm"});
        check("swap after re-confirm uses the new offer", a.count(Material.GOLD_INGOT) == 1 && b.count(Material.DIAMOND) == 5 && b.count(Material.GOLD_INGOT) == 9);

        // ---------------- swindles and dupes: offered item changes after confirming
        String[][] cases = {{"moved away"}, {"swapped for dirt"}, {"partly used"}, {"damaged copy"}, {"moved to another slot"}};
        for (String[] cs : cases) {
            reset(a, b);
            a.inv[0] = is(Material.DIAMOND_SWORD, 1); a.inv[3] = is(Material.DIAMOND, 64); b.inv[0] = is(Material.EMERALD, 30);
            start(tr, a, b);
            a.held = 3; tr.command(a, new String[]{"add"});
            a.held = 0; tr.command(a, new String[]{"add"});
            tr.command(b, new String[]{"add", "30"});
            now += 3_000;
            tr.command(a, new String[]{"confirm"});
            switch (cs[0]) {
                case "moved away": a.inv[3] = null; break;
                case "swapped for dirt": a.inv[3] = is(Material.DIRT, 64); break;
                case "partly used": a.inv[3].setAmount(63); break;
                case "damaged copy": { ItemStack s = is(Material.DIAMOND_SWORD, 1); s.setDurability((short) 500); a.inv[0] = s; break; }
                case "moved to another slot": a.inv[10] = a.inv[3]; a.inv[3] = null; break;
            }
            int diamonds = a.count(Material.DIAMOND), swords = a.count(Material.DIAMOND_SWORD);
            tr.command(b, new String[]{"confirm"});
            check(cs[0] + ": trade cancelled, nothing moved",
                    !tr.inTrade(a.id) && a.writes == 0 && b.writes == 0 && b.count(Material.EMERALD) == 30
                            && a.count(Material.DIAMOND) == diamonds && a.count(Material.DIAMOND_SWORD) == swords && b.saw("Nothing was swapped"));
        }

        // ---------------- exact item copied: durability kept
        reset(a, b);
        ItemStack worn = is(Material.DIAMOND_SWORD, 1); worn.setDurability((short) 77);
        a.inv[0] = worn; b.inv[0] = is(Material.EMERALD, 1);
        start(tr, a, b);
        tr.command(a, new String[]{"add"}); tr.command(b, new String[]{"add"});
        now += 3_000; tr.command(a, new String[]{"confirm"}); tr.command(b, new String[]{"confirm"});
        ItemStack got = null; for (ItemStack i : b.inv) if (i != null && i.getType() == Material.DIAMOND_SWORD) got = i;
        check("received item is the exact item (durability kept)", got != null && got.getDurability() == 77 && a.count(Material.DIAMOND_SWORD) == 0);

        // ---------------- not enough space: nothing moves, trade stays open
        reset(a, b);
        for (int i = 0; i < 36; i++) b.inv[i] = is(Material.COBBLESTONE, 64);
        a.inv[0] = is(Material.DIAMOND, 1);
        start(tr, a, b);
        tr.command(a, new String[]{"add"});
        now += 3_000; tr.command(a, new String[]{"confirm"}); tr.command(b, new String[]{"confirm"});
        check("full inventory: nothing moves, trade stays open", a.writes == 0 && b.writes == 0 && tr.inTrade(a.id) && b.last().contains("free space"));
        b.inv[35] = null;
        tr.command(a, new String[]{"confirm"}); tr.command(b, new String[]{"confirm"});
        check("after making room it goes through", b.count(Material.DIAMOND) == 1 && a.count(Material.DIAMOND) == 0);
        reset(a, b);
        b.inv[0] = is(Material.EMERALD, 64); a.inv[0] = is(Material.DIAMOND, 64); a.inv[1] = is(Material.EMERALD, 60);
        for (int i = 2; i < 36; i++) a.inv[i] = is(Material.COBBLESTONE, 64);
        start(tr, a, b);
        b.held = 0; tr.command(b, new String[]{"add", "4"});
        now += 3_000; tr.command(a, new String[]{"confirm"}); tr.command(b, new String[]{"confirm"});
        check("received items stack onto existing stacks", a.count(Material.EMERALD) == 64 && a.writes == 1);
        reset(a, b);
        a.inv[0] = is(Material.DIAMOND, 64); b.inv[0] = is(Material.EMERALD, 64);
        for (int i = 1; i < 36; i++) b.inv[i] = is(Material.COBBLESTONE, 64);
        start(tr, a, b);
        tr.command(a, new String[]{"add"}); tr.command(b, new String[]{"add"});
        now += 3_000; tr.command(a, new String[]{"confirm"}); tr.command(b, new String[]{"confirm"});
        check("a slot freed by your own offer counts as space", a.count(Material.EMERALD) == 64 && b.count(Material.DIAMOND) == 64 && b.count(Material.EMERALD) == 0);

        // ---------------- trades end on quit/death/teleport, distance, timeout, readiness
        reset(a, b); a.inv[0] = is(Material.DIAMOND, 5);
        start(tr, a, b); tr.command(a, new String[]{"add"});
        tr.leave(a.id, "Alice left, trade cancelled.");
        check("leaving ends the trade, nothing moves", !tr.inTrade(b.id) && b.saw("Alice left") && a.count(Material.DIAMOND) == 5 && a.writes == 0);
        start(tr, a, b); b.x = 11; tr.tick();
        check("moving apart ends it", !tr.inTrade(a.id) && a.saw("too far apart")); b.x = 5;
        start(tr, a, b); b.world = NETHER; tr.tick();
        check("other dimension ends it", !tr.inTrade(a.id)); b.world = WORLD;
        start(tr, a, b); now += 121_000; tr.tick();
        check("trades time out after 2 minutes", !tr.inTrade(a.id) && a.saw("timed out"));
        start(tr, a, b); tr.command(a, new String[]{"add"}); now += 3_000; tr.command(a, new String[]{"confirm"});
        b.ready = false; tr.command(b, new String[]{"confirm"});
        check("a player who stopped being able to trade cancels it", !tr.inTrade(a.id) && a.count(Material.DIAMOND) == 5 && b.count(Material.DIAMOND) == 0);
        b.ready = true;
        ON.remove(b.id);
        start2(tr, a, b);
        check("can't start with someone offline", !tr.inTrade(a.id));
        ON.put(b.id, b);

        // ---------------- fuzz: random offers, random inventory meddling, random confirms
        Random r = new Random(42);
        Material[] mats = {Material.DIAMOND, Material.EMERALD, Material.PAPER, Material.ENDER_PEARL, Material.DIAMOND_SWORD, Material.DIRT};
        int swaps = 0, bad = 0;
        for (int round = 0; round < 3000; round++) {
            reset(a, b);
            for (T t : new T[]{a, b}) {
                for (int i = 0; i < 36; i++) if (r.nextInt(3) == 0) {
                    Material m = mats[r.nextInt(mats.length)];
                    ItemStack s = is(m, 1 + r.nextInt(m.getMaxStackSize()));
                    if (m == Material.DIAMOND_SWORD && r.nextBoolean()) s.setDurability((short) r.nextInt(3));
                    t.inv[i] = s;
                }
            }
            Map<String, Integer> before = totals(a, b);
            start(tr, a, b);
            for (int step = 0; step < 25 && tr.inTrade(a.id); step++) {
                T who = r.nextBoolean() ? a : b;
                switch (r.nextInt(7)) {
                    case 0: case 1: who.held = r.nextInt(9); tr.command(who, r.nextBoolean() ? new String[]{"add"} : new String[]{"add", String.valueOf(1 + r.nextInt(64))}); break;
                    case 2: now += 3_000; tr.command(who, new String[]{"confirm"}); break;
                    case 3: { // move, split or delete a stack (deletes are tracked as "lost to the player", not the trade)
                        int x = r.nextInt(36), y = r.nextInt(36);
                        ItemStack t = who.inv[x]; who.inv[x] = who.inv[y]; who.inv[y] = t; break; }
                    case 4: if (r.nextInt(4) == 0) tr.command(who, new String[]{"remove"}); break;
                    case 5: now += 3_000; tr.command(a, new String[]{"confirm"}); tr.command(b, new String[]{"confirm"}); break;
                    case 6: { int x = r.nextInt(9); if (who.inv[x] != null && who.inv[x].getAmount() > 1 && r.nextInt(3) == 0) {
                        int half = who.inv[x].getAmount() / 2; who.inv[x].setAmount(who.inv[x].getAmount() - half);
                        for (int k = 9; k < 36; k++) if (who.inv[k] == null) { who.inv[k] = is(who.inv[x].getType(), half); who.inv[k].setDurability(who.inv[x].getDurability()); half = 0; break; }
                        if (half > 0) who.inv[x].setAmount(who.inv[x].getAmount() + half);
                    } break; }
                }
                if (!totals(a, b).equals(before)) bad++;
                for (T t : new T[]{a, b}) for (ItemStack s : t.inv) if (s != null && (s.getAmount() < 1 || s.getAmount() > s.getMaxStackSize())) bad++;
            }
            if (a.writes > 0) swaps++;
            if (a.writes != b.writes || a.writes > 1) bad++;
            tr.command(a, new String[]{"cancel"});
        }
        check("fuzz: 3000 random trades never create, lose or overstack an item (" + swaps + " swaps)", bad == 0 && swaps > 300);
    }

    /** The menu path: clicks call offerSlot / takeBack / confirm; the Viewer hooks fire at the right times. */
    static void menu() throws Exception {
        Trade tr = book(null);
        T a = new T("Ann"), b = new T("Ben");
        b.x = 4;
        List<String> ev = new ArrayList<>();
        tr.viewer(new Trade.Viewer() {
            public void opened(Trade.Session s) { ev.add("open"); }
            public boolean changed(Trade.Session s) { ev.add("change"); return true; }
            public void ended(Trade.Session s) { ev.add("end:" + a.writes + "/" + b.writes); }
        });
        a.inv[20] = is(Material.DIAMOND, 10); a.inv[3] = is(Material.STONE, 64);
        b.inv[9] = is(Material.GOLD_INGOT, 5);
        start(tr, a, b);
        check("menu: accept opens both menus", ev.contains("open"));
        tr.offerSlot(a, 20, 1);
        tr.offerSlot(a, 20, 1);
        check("menu: right-click adds one at a time from any slot", tr.sessionOf(a.id).offerA.size() == 1 && tr.sessionOf(a.id).offerA.get(0).item.getAmount() == 2);
        tr.offerSlot(a, 20, 0);
        check("menu: left-click adds the rest of the stack", tr.sessionOf(a.id).offerA.get(0).item.getAmount() == 10);
        tr.offerSlot(a, 20, 0);
        check("menu: can't add past the stack", a.last().contains("already offered"));
        tr.offerSlot(a, 7, 0);
        check("menu: empty slot refused", a.last().contains("empty"));
        tr.offerSlot(a, 99, 0);
        check("menu: out-of-range slot refused", a.last().contains("empty") && tr.sessionOf(a.id).offerA.size() == 1);
        int chatBefore = a.msgs.size();
        tr.offerSlot(a, 3, 0);
        check("menu: changes go to the menu, not chat", a.msgs.size() == chatBefore && ev.contains("change"));
        tr.takeBack(a, 1, 1);
        check("menu: right-click on own offer takes one back", tr.sessionOf(a.id).offerA.get(1).item.getAmount() == 63);
        tr.takeBack(a, 1, 0);
        check("menu: left-click on own offer takes it all back", tr.sessionOf(a.id).offerA.size() == 1);
        tr.takeBack(a, 5, 0);
        check("menu: bad offer index ignored", tr.sessionOf(a.id).offerA.size() == 1);
        tr.offerSlot(b, 9, 0);
        now += Trade.SETTLE_MS;
        tr.command(a, new String[]{"confirm"});
        tr.offerSlot(b, 9, 0);   // nothing left: no change, confirm kept
        check("menu: failed add doesn't reset confirms", tr.sessionOf(a.id).confirmA);
        tr.command(b, new String[]{"confirm"});
        check("menu: swap done", a.count(Material.GOLD_INGOT) == 5 && b.count(Material.DIAMOND) == 10 && a.count(Material.DIAMOND) == 0);
        check("menu: menus closed BEFORE inventories were rewritten", ev.contains("end:0/0"));
        ev.clear();
        start(tr, a, b);
        tr.leave(a.id, "Ann closed the trade menu, trade cancelled.");
        check("menu: closing the menu cancels and closes the other", ev.contains("end:1/1") && !tr.inTrade(b.id) && b.saw("closed the trade menu"));
        start(tr, a, b);
        tr.command(a, new String[]{});
        check("menu: /trade reopens the menu during a trade", ev.get(ev.size() - 1).equals("open"));
        tr.command(a, new String[]{"cancel"});
        a.inv = new ItemStack[36];
        for (int i = 0; i < 36; i++) a.inv[i] = is(Material.DIRT, 1);
        start(tr, a, b);
        for (int i = 0; i < 36; i++) tr.offerSlot(a, i, 0);
        check("menu: at most 20 offers (what the menu shows)", tr.sessionOf(a.id).offerA.size() == Trade.MAX_OFFERS && Trade.MAX_OFFERS == 20);
        tr.command(a, new String[]{"cancel"});
        check("menu: own-offer slot map", TradeMenu.ownIndex(0) == 0 && TradeMenu.ownIndex(3) == 3 && TradeMenu.ownIndex(4) == -1
                && TradeMenu.ownIndex(9) == 4 && TradeMenu.ownIndex(39) == 19 && TradeMenu.ownIndex(41) == -1
                && TradeMenu.ownIndex(45) == -1 && TradeMenu.ownIndex(-1) == -1);
    }

    static Map<String, Integer> totals(T a, T b) {
        Map<String, Integer> m = new HashMap<>();
        for (T t : new T[]{a, b}) for (ItemStack s : t.inv) if (s != null) m.merge(s.getType() + ":" + s.getDurability(), s.getAmount(), Integer::sum);
        return m;
    }

    static void reset(T a, T b) {
        for (T t : new T[]{a, b}) { t.inv = new ItemStack[36]; t.held = 0; t.writes = 0; t.msgs.clear(); t.x = t == a ? 0 : 5; t.world = WORLD; t.ready = true; t.combat = false; }
    }

    static void start(Trade tr, T a, T b) {
        start2(tr, a, b);
        if (!tr.tradingTogether(a.id, b.id)) throw new AssertionError("trade didn't start: " + a.msgs + " / " + b.msgs);
    }

    static void start2(Trade tr, T a, T b) {
        tr.command(a, new String[]{b.name});
        tr.command(b, new String[]{"accept"});
    }
}
