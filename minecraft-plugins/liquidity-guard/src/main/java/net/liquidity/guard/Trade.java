package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * /trade: a two-player swap. The menu ({@link TradeMenu}) only shows copies and every click in it is
 * cancelled; offered items never leave the owner's inventory until the swap. When the second player confirms,
 * the server re-checks every offered slot and both players' free space, then rewrites both
 * inventories in the same tick. Anything that doesn't match cancels the swap and nothing moves.
 * Sessions end on quit, death, any teleport, a game-mode change, moving apart or a time-out.
 * The two traders can't hurt each other while a trade is open. Finished trades go to trades.log.
 */
final class Trade implements Listener, CommandExecutor {

    static final long REQUEST_MS = 60_000L;
    static final long SESSION_MS = 120_000L;
    static final long SETTLE_MS = 3_000L;      // offers must be unchanged this long before confirming
    static final double MAX_DISTANCE = 10.0;
    static final int MAX_OFFERS = 20;      // the menu shows 20 per side
    static final String PERM = "liquidityguard.trade";

    /** One trader, as the trade logic sees them. Bukkit players are wrapped by {@link #side(Player)}. */
    interface Side {
        UUID id();
        String name();
        /** Logged in, survival/adventure, alive. */
        boolean ready();
        boolean inCombat();
        /** A copy of the 36 storage slots (hotbar 0-8, then the main inventory). */
        ItemStack[] storage();
        void setStorage(ItemStack[] contents);
        int heldSlot();
        Location location();
        void msg(String text);
    }

    static final class Offer {
        final int slot;
        final ItemStack item;   // a private copy; amount = how many are offered from that slot
        Offer(int slot, ItemStack item) { this.slot = slot; this.item = item; }
    }

    static final class Session {
        final UUID a, b;
        final List<Offer> offerA = new ArrayList<>(), offerB = new ArrayList<>();
        boolean confirmA, confirmB;
        final long started;
        long lastChange;
        Session(UUID a, UUID b, long now) { this.a = a; this.b = b; this.started = now; this.lastChange = now; }
        UUID other(UUID id) { return id.equals(a) ? b : a; }
        List<Offer> offers(UUID id) { return id.equals(a) ? offerA : offerB; }
    }

    /** The menu layer. Null in tests (chat only). */
    interface Viewer {
        /** Both players' menus should open (new trade). */
        void opened(Session s);
        /** Offers or confirms changed. Returns true if menus showed it, so chat can stay quiet. */
        boolean changed(Session s);
        /** The trade is over (swapped or cancelled): close both menus. */
        void ended(Session s);
    }

    private Viewer viewer;
    void viewer(Viewer v) { this.viewer = v; }
    Session sessionOf(UUID id) { return sessions.get(id); }

    private final Function<UUID, Side> online;
    private final Function<String, Side> byName;
    private final LongSupplier clock;
    private final File logFile;
    private final Logger log;
    private final Map<UUID, Session> sessions = new HashMap<>();
    /** target -> (requester -> time sent) */
    private final Map<UUID, Map<UUID, Long>> requests = new HashMap<>();

    Trade(Function<UUID, Side> online, Function<String, Side> byName, LongSupplier clock, File logFile, Logger log) {
        this.online = online;
        this.byName = byName;
        this.clock = clock;
        this.logFile = logFile;
        this.log = log;
    }

    // ------------------------------------------------------------------ commands

    void command(Side me, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "": case "view": case "open":
                if (viewer != null && sessions.containsKey(me.id())) { open(me); return; }
                view(me); return;
            case "help": help(me); return;
            case "accept": accept(me, args.length > 1 ? args[1] : null); return;
            case "deny": deny(me); return;
            case "add": add(me, args.length > 1 ? args[1] : null); return;
            case "remove": case "clear": clear(me); return;
            case "confirm": confirm(me); return;
            case "cancel": cancel(me); return;
            default: request(me, args[0]);
        }
    }

    private void help(Side me) {
        me.msg(ChatColor.GOLD + "Trade: " + ChatColor.YELLOW + "/trade <player>" + ChatColor.GRAY + " to ask, "
                + ChatColor.YELLOW + "/trade accept" + ChatColor.GRAY + ", hold an item and "
                + ChatColor.YELLOW + "/trade add [amount]" + ChatColor.GRAY + ", then both "
                + ChatColor.YELLOW + "/trade confirm" + ChatColor.GRAY + ". "
                + ChatColor.YELLOW + "/trade remove" + ChatColor.GRAY + " takes your items back off, "
                + ChatColor.YELLOW + "/trade cancel" + ChatColor.GRAY + " ends it.");
    }

    private void request(Side me, String targetName) {
        if (!canTrade(me, "You")) return;
        if (sessions.containsKey(me.id())) { me.msg(red("You're already in a trade. /trade cancel to end it.")); return; }
        Side t = byName.apply(targetName);
        if (t == null) { me.msg(red(targetName + " isn't online.")); return; }
        if (t.id().equals(me.id())) { me.msg(red("You can't trade with yourself.")); return; }
        if (!canTrade(t, t.name())) { me.msg(red(t.name() + " can't trade right now.")); return; }
        if (sessions.containsKey(t.id())) { me.msg(red(t.name() + " is already in a trade.")); return; }
        if (!near(me, t)) { me.msg(red("Get within " + (int) MAX_DISTANCE + " blocks of " + t.name() + " first.")); return; }
        Long theirs = requests.getOrDefault(me.id(), new HashMap<>()).get(t.id());
        if (theirs != null && clock.getAsLong() - theirs <= REQUEST_MS) { accept(me, t.name()); return; }
        requests.computeIfAbsent(t.id(), k -> new LinkedHashMap<>()).put(me.id(), clock.getAsLong());
        me.msg(ChatColor.GREEN + "Trade request sent to " + t.name() + ".");
        t.msg(ChatColor.GOLD + me.name() + ChatColor.YELLOW + " wants to trade. " + ChatColor.GREEN + "/trade accept"
                + ChatColor.YELLOW + " or " + ChatColor.RED + "/trade deny" + ChatColor.YELLOW + " (60s)");
    }

    private void accept(Side me, String fromName) {
        if (!canTrade(me, "You")) return;
        if (sessions.containsKey(me.id())) { me.msg(red("You're already in a trade.")); return; }
        Map<UUID, Long> mine = requests.get(me.id());
        UUID from = null;
        long now = clock.getAsLong();
        if (mine != null) {
            for (Map.Entry<UUID, Long> e : mine.entrySet()) {
                if (now - e.getValue() > REQUEST_MS) continue;
                Side s = online.apply(e.getKey());
                if (s == null) continue;
                if (fromName == null || s.name().equalsIgnoreCase(fromName)) from = e.getKey();
            }
        }
        if (from == null) { me.msg(red("No trade request to accept.")); return; }
        mine.remove(from);
        Side t = online.apply(from);
        if (!canTrade(t, t.name()) || sessions.containsKey(t.id())) { me.msg(red(t.name() + " can't trade right now.")); return; }
        if (!near(me, t)) { me.msg(red("Get within " + (int) MAX_DISTANCE + " blocks of " + t.name() + " first.")); return; }
        requests.remove(me.id());
        requests.remove(t.id());
        Session s = new Session(t.id(), me.id(), now);
        sessions.put(t.id(), s);
        sessions.put(me.id(), s);
        String how = viewer != null
                ? ChatColor.GRAY + " Click items in your inventory to offer them, then Confirm. Closing the menu cancels. You can't hurt each other while trading."
                : ChatColor.GRAY + " Hold an item and " + ChatColor.YELLOW + "/trade add [amount]" + ChatColor.GRAY
                + ", then " + ChatColor.YELLOW + "/trade confirm" + ChatColor.GRAY + ". You can't hurt each other while trading.";
        me.msg(ChatColor.GREEN + "Trading with " + t.name() + "." + how);
        t.msg(ChatColor.GREEN + "Trading with " + me.name() + "." + how);
        if (viewer != null) viewer.opened(s);
    }

    private void deny(Side me) {
        Map<UUID, Long> mine = requests.remove(me.id());
        if (mine == null || mine.isEmpty()) { me.msg(red("No trade request to deny.")); return; }
        me.msg(ChatColor.YELLOW + "Trade request denied.");
        for (UUID from : mine.keySet()) {
            Side s = online.apply(from);
            if (s != null) s.msg(red(me.name() + " denied your trade request."));
        }
    }

    private void add(Side me, String amountArg) {
        Session s = sessions.get(me.id());
        if (s == null) { me.msg(red("You're not in a trade. /trade <player> to start one.")); return; }
        int amount = 0;
        if (amountArg != null) {
            try { amount = Integer.parseInt(amountArg); } catch (NumberFormatException e) { me.msg(red("Amount must be a number.")); return; }
            if (amount <= 0) { me.msg(red("Amount must be at least 1.")); return; }
        }
        offerSlot(me, me.heldSlot(), amount);
    }

    /**
     * Offers items from one of the 36 storage slots. amount 0 = all of that stack not yet offered.
     * Used by /trade add (held slot) and by clicks in the menu.
     */
    void offerSlot(Side me, int slot, int amount) {
        Session s = sessions.get(me.id());
        if (s == null) { me.msg(red("You're not in a trade. /trade <player> to start one.")); return; }
        ItemStack[] inv = me.storage();
        ItemStack held = slot >= 0 && slot < inv.length ? inv[slot] : null;
        if (empty(held)) { me.msg(red(slot == me.heldSlot() ? "Hold the item you want to offer in your hand." : "That slot is empty.")); return; }
        int already = 0;
        for (Offer o : s.offers(me.id())) if (o.slot == slot) already += o.item.getAmount();
        int free = held.getAmount() - already;
        if (amount == 0) amount = free;
        if (free <= 0) { me.msg(red("You've already offered all of that stack.")); return; }
        if (amount <= 0) { me.msg(red("Amount must be at least 1.")); return; }
        if (amount > free) { me.msg(red("You only have " + free + " more of that in that slot.")); return; }
        List<Offer> list = s.offers(me.id());
        Offer merged = null;
        for (Offer o : list) if (o.slot == slot) merged = o;
        if (merged != null && !merged.item.isSimilar(held)) { me.msg(red("That slot changed. /trade remove and add it again.")); return; }
        if (merged == null && list.size() >= MAX_OFFERS) { me.msg(red("That's the most items one trade can hold.")); return; }
        if (merged != null) {
            merged.item.setAmount(merged.item.getAmount() + amount);
        } else {
            ItemStack copy = held.clone();
            copy.setAmount(amount);
            list.add(new Offer(slot, copy));
        }
        changed(s);
        showBoth(s);
    }

    /** Takes an offer (by its position in the list) back, fully (amount 0) or partly. */
    void takeBack(Side me, int index, int amount) {
        Session s = sessions.get(me.id());
        if (s == null) { me.msg(red("You're not in a trade.")); return; }
        List<Offer> list = s.offers(me.id());
        if (index < 0 || index >= list.size()) return;
        Offer o = list.get(index);
        if (amount <= 0 || amount >= o.item.getAmount()) list.remove(index);
        else o.item.setAmount(o.item.getAmount() - amount);
        changed(s);
        showBoth(s);
    }

    /** Opens (or re-opens) the menu for an ongoing trade. */
    void open(Side me) {
        Session s = sessions.get(me.id());
        if (s != null && viewer != null) viewer.opened(s);
    }

    private void clear(Side me) {
        Session s = sessions.get(me.id());
        if (s == null) { me.msg(red("You're not in a trade.")); return; }
        s.offers(me.id()).clear();
        changed(s);
        showBoth(s);
    }

    private void view(Side me) {
        Session s = sessions.get(me.id());
        if (s == null) { help(me); return; }
        show(s, me);
    }

    private void cancel(Side me) {
        Session s = sessions.get(me.id());
        if (s == null) {
            Map<UUID, Long> mine = requests.remove(me.id());
            boolean any = false;
            for (Map<UUID, Long> m : requests.values()) any |= m.remove(me.id()) != null;
            me.msg(mine != null || any ? ChatColor.YELLOW + "Trade requests cleared." : red("You're not in a trade."));
            return;
        }
        end(s, me.name() + " cancelled the trade.");
    }

    private void confirm(Side me) {
        Session s = sessions.get(me.id());
        if (s == null) { me.msg(red("You're not in a trade.")); return; }
        if (s.offerA.isEmpty() && s.offerB.isEmpty()) { me.msg(red("Nobody has offered anything yet.")); return; }
        long wait = s.lastChange + SETTLE_MS - clock.getAsLong();
        if (wait > 0) { me.msg(red("The offer just changed. Check it, then confirm in " + ((wait + 999) / 1000) + "s.")); return; }
        Side a = online.apply(s.a), b = online.apply(s.b);
        String problem = problem(s, a, b);
        if (problem != null) { end(s, problem); return; }
        if (me.id().equals(s.a)) s.confirmA = true; else s.confirmB = true;
        Side other = online.apply(s.other(me.id()));
        if (!(s.confirmA && s.confirmB)) {
            me.msg(ChatColor.GREEN + "Confirmed. Waiting for " + other.name() + ".");
            other.msg(ChatColor.GOLD + me.name() + ChatColor.GREEN + " confirmed. " + (viewer != null ? ChatColor.GRAY + "Check the offer, then click Confirm to finish."
                    : ChatColor.YELLOW + "/trade confirm" + ChatColor.GRAY + " to finish."));
            if (viewer != null) viewer.changed(s);
            return;
        }
        swap(s, a, b);
    }

    // ------------------------------------------------------------------ the swap

    /** Re-checks everything and swaps both inventories at once, or changes nothing. */
    private void swap(Session s, Side a, Side b) {
        ItemStack[] invA = a.storage(), invB = b.storage();
        String bad = verify(s.offerA, invA, a.name());
        if (bad == null) bad = verify(s.offerB, invB, b.name());
        if (bad != null) { end(s, bad); return; }
        List<ItemStack> toB = taken(s.offerA, invA), toA = taken(s.offerB, invB);
        ItemStack[] newA = remove(s.offerA, invA), newB = remove(s.offerB, invB);
        boolean fitA = fit(newA, toA), fitB = fit(newB, toB);
        if (!fitA || !fitB) {
            s.confirmA = s.confirmB = false;
            String who = !fitA ? a.name() : b.name();
            a.msg(red(who + " doesn't have enough free space. Make room, then both confirm again."));
            b.msg(red(who + " doesn't have enough free space. Make room, then both confirm again."));
            if (viewer != null) viewer.changed(s);
            return;
        }
        sessions.remove(s.a);
        sessions.remove(s.b);
        if (viewer != null) viewer.ended(s);   // menus closed first; they only ever held copies
        a.setStorage(newA);
        b.setStorage(newB);
        a.msg(ChatColor.GREEN + "Trade done with " + b.name() + ".");
        b.msg(ChatColor.GREEN + "Trade done with " + a.name() + ".");
        record(a.name() + " gave " + describe(toB) + " | " + b.name() + " gave " + describe(toA));
    }

    /** null if every offer still matches the inventory, else the reason to cancel. */
    static String verify(List<Offer> offers, ItemStack[] inv, String name) {
        Map<Integer, Integer> perSlot = new HashMap<>();
        for (Offer o : offers) {
            if (o.slot < 0 || o.slot >= inv.length) return name + "'s offer changed, trade cancelled.";
            ItemStack now = inv[o.slot];
            if (empty(now) || !now.isSimilar(o.item)) return name + " moved an offered item, trade cancelled.";
            perSlot.merge(o.slot, o.item.getAmount(), Integer::sum);
        }
        for (Map.Entry<Integer, Integer> e : perSlot.entrySet()) {
            if (inv[e.getKey()].getAmount() < e.getValue()) return name + " no longer has all the offered items, trade cancelled.";
        }
        return null;
    }

    /** Copies of exactly what leaves this inventory (taken from the real slots, so meta is exact). */
    static List<ItemStack> taken(List<Offer> offers, ItemStack[] inv) {
        List<ItemStack> out = new ArrayList<>();
        for (Offer o : offers) {
            ItemStack c = inv[o.slot].clone();
            c.setAmount(o.item.getAmount());
            out.add(c);
        }
        return out;
    }

    /** A new array with the offered amounts taken out. */
    static ItemStack[] remove(List<Offer> offers, ItemStack[] inv) {
        ItemStack[] out = new ItemStack[inv.length];
        for (int i = 0; i < inv.length; i++) out[i] = empty(inv[i]) ? null : inv[i].clone();
        for (Offer o : offers) {
            int left = out[o.slot].getAmount() - o.item.getAmount();
            if (left <= 0) out[o.slot] = null; else out[o.slot].setAmount(left);
        }
        return out;
    }

    /** Puts items into inv (stacking first, then empty slots). Returns false if they don't all fit; inv may then be partly filled. */
    static boolean fit(ItemStack[] inv, List<ItemStack> items) {
        for (ItemStack it : items) {
            int left = it.getAmount();
            int max = Math.max(1, it.getMaxStackSize());
            for (int i = 0; i < inv.length && left > 0; i++) {
                if (!empty(inv[i]) && inv[i].isSimilar(it) && inv[i].getAmount() < max) {
                    int put = Math.min(left, max - inv[i].getAmount());
                    inv[i].setAmount(inv[i].getAmount() + put);
                    left -= put;
                }
            }
            for (int i = 0; i < inv.length && left > 0; i++) {
                if (empty(inv[i])) {
                    int put = Math.min(left, max);
                    ItemStack c = it.clone();
                    c.setAmount(put);
                    inv[i] = c;
                    left -= put;
                }
            }
            if (left > 0) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ ending sessions

    /** Why this trade can't go on, or null. */
    private String problem(Session s, Side a, Side b) {
        if (a == null || b == null) return "The other player left, trade cancelled.";
        if (!a.ready()) return a.name() + " can't trade right now, trade cancelled.";
        if (!b.ready()) return b.name() + " can't trade right now, trade cancelled.";
        if (!near(a, b)) return "You moved too far apart, trade cancelled.";
        if (clock.getAsLong() - s.started > SESSION_MS) return "The trade timed out.";
        return null;
    }

    /** Called every second: expire requests and end trades that can't continue. */
    void tick() {
        long now = clock.getAsLong();
        for (Iterator<Map<UUID, Long>> it = requests.values().iterator(); it.hasNext(); ) {
            Map<UUID, Long> m = it.next();
            m.values().removeIf(t -> now - t > REQUEST_MS);
            if (m.isEmpty()) it.remove();
        }
        for (Session s : new ArrayList<>(new java.util.LinkedHashSet<>(sessions.values()))) {
            String p = problem(s, online.apply(s.a), online.apply(s.b));
            if (p != null) end(s, p);
        }
    }

    /** Quit, death, teleport, game-mode change: end any trade this player is in. Nothing ever moves. */
    void leave(UUID id, String why) {
        Session s = sessions.get(id);
        if (s != null) end(s, why);
        requests.remove(id);
        for (Map<UUID, Long> m : requests.values()) m.remove(id);
    }

    boolean tradingTogether(UUID x, UUID y) {
        Session s = sessions.get(x);
        return s != null && s.other(x).equals(y);
    }

    boolean inTrade(UUID id) { return sessions.containsKey(id); }

    private void end(Session s, String why) {
        sessions.remove(s.a);
        sessions.remove(s.b);
        if (viewer != null) viewer.ended(s);
        for (UUID id : new UUID[]{s.a, s.b}) {
            Side p = online.apply(id);
            if (p != null) p.msg(red(why) + ChatColor.GRAY + " Nothing was swapped.");
        }
    }

    // ------------------------------------------------------------------ helpers

    private void changed(Session s) {
        s.confirmA = s.confirmB = false;
        s.lastChange = clock.getAsLong();
    }

    private void showBoth(Session s) {
        if (viewer != null && viewer.changed(s)) return;
        for (UUID id : new UUID[]{s.a, s.b}) {
            Side p = online.apply(id);
            if (p != null) show(s, p);
        }
    }

    private void show(Session s, Side me) {
        Side other = online.apply(s.other(me.id()));
        String otherName = other == null ? "?" : other.name();
        me.msg(ChatColor.GOLD + "-- Trade with " + otherName + " --");
        me.msg(ChatColor.YELLOW + "You give: " + ChatColor.WHITE + describe(s.offers(me.id()))
                + (confirmed(s, me.id()) ? ChatColor.GREEN + " (confirmed)" : ""));
        me.msg(ChatColor.YELLOW + otherName + " gives: " + ChatColor.WHITE + describe(s.offers(s.other(me.id())))
                + (confirmed(s, s.other(me.id())) ? ChatColor.GREEN + " (confirmed)" : ""));
        me.msg(ChatColor.GRAY + "Check it, then " + ChatColor.YELLOW + "/trade confirm" + ChatColor.GRAY + " (any change resets both confirms).");
    }

    private static boolean confirmed(Session s, UUID id) { return id.equals(s.a) ? s.confirmA : s.confirmB; }

    private static String describe(List<?> items) {
        if (items.isEmpty()) return "nothing";
        StringBuilder sb = new StringBuilder();
        for (Object o : items) {
            ItemStack it = o instanceof Offer ? ((Offer) o).item : (ItemStack) o;
            if (sb.length() > 0) sb.append(", ");
            sb.append(it.getAmount()).append("x ").append(it.getType().name().toLowerCase(Locale.ROOT));
            if (it.hasItemMeta()) {
                if (it.getItemMeta().hasDisplayName()) sb.append(" \"").append(ChatColor.stripColor(it.getItemMeta().getDisplayName())).append('"');
                if (it.getItemMeta().hasEnchants()) sb.append(" (enchanted)");
            }
        }
        return sb.toString();
    }

    private boolean canTrade(Side p, String who) {
        if (!p.ready()) {
            if (who.equals("You")) p.msg(red("You can only trade while logged in, alive and in survival."));
            return false;
        }
        if (p.inCombat()) {
            if (who.equals("You")) p.msg(red("You can't trade during combat."));
            return false;
        }
        return true;
    }

    private static boolean near(Side x, Side y) {
        Location a = x.location(), b = y.location();
        return a != null && b != null && a.getWorld() != null && a.getWorld().equals(b.getWorld())
                && a.distanceSquared(b) <= MAX_DISTANCE * MAX_DISTANCE;
    }

    static boolean empty(ItemStack it) {
        return it == null || it.getAmount() <= 0 || it.getType().name().endsWith("AIR");
    }

    private static String red(String s) { return ChatColor.RED + s; }

    private void record(String line) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'");
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String full = f.format(new Date(clock.getAsLong())) + " " + line;
        if (log != null) log.info("Trade: " + line);
        if (logFile == null) return;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(logFile, true), StandardCharsets.UTF_8)) {
            w.write(full + "\n");
        } catch (Exception e) {
            if (log != null) log.warning("Couldn't write trades.log: " + e);
        }
    }

    // ------------------------------------------------------------------ Bukkit glue

    private static CombatTag combat;
    private static Predicate<Player> authenticated = p -> true;

    static Trade create(Plugin plugin, CombatTag combatTag, Predicate<Player> auth) {
        combat = combatTag;
        authenticated = auth;
        Trade t = new Trade(id -> { Player p = Bukkit.getPlayer(id); return p == null || !p.isOnline() ? null : side(p); },
                name -> { Player p = Bukkit.getPlayerExact(name); return p == null ? null : side(p); },
                System::currentTimeMillis, new File(plugin.getDataFolder(), "trades.log"), plugin.getLogger());
        Bukkit.getScheduler().runTaskTimer(plugin, t::tick, 20L, 20L);
        return t;
    }

    static Side side(Player p) {
        return new Side() {
            public UUID id() { return p.getUniqueId(); }
            public String name() { return p.getName(); }
            public boolean ready() {
                GameMode g = p.getGameMode();
                return p.isOnline() && !p.isDead() && (g == GameMode.SURVIVAL || g == GameMode.ADVENTURE) && authenticated.test(p);
            }
            public boolean inCombat() { return combat != null && combat.secondsLeft(p) > 0; }
            public ItemStack[] storage() {
                ItemStack[] c = p.getInventory().getStorageContents();
                ItemStack[] out = new ItemStack[c.length];
                for (int i = 0; i < c.length; i++) out[i] = c[i] == null ? null : c[i].clone();
                return out;
            }
            public void setStorage(ItemStack[] contents) {
                PlayerInventory inv = p.getInventory();
                inv.setStorageContents(contents);
                p.updateInventory();
            }
            public int heldSlot() { return p.getInventory().getHeldItemSlot(); }
            public Location location() { return p.getLocation(); }
            public void msg(String text) { p.sendMessage(text); }
        };
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) { sender.sendMessage("Players only."); return true; }
        command(side((Player) sender), args);
        return true;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { leave(e.getPlayer().getUniqueId(), e.getPlayer().getName() + " left, trade cancelled."); }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) { leave(e.getEntity().getUniqueId(), e.getEntity().getName() + " died, trade cancelled."); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!inTrade(e.getPlayer().getUniqueId()) || e.getTo() == null) return;
        // Tiny teleports (mounting, dismounting, position fixes) don't count.
        if (e.getFrom().getWorld() != null && e.getFrom().getWorld().equals(e.getTo().getWorld()) && e.getFrom().distanceSquared(e.getTo()) < 4) return;
        leave(e.getPlayer().getUniqueId(), e.getPlayer().getName() + " teleported, trade cancelled.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent e) {
        if (inTrade(e.getPlayer().getUniqueId())) leave(e.getPlayer().getUniqueId(), e.getPlayer().getName() + " changed game mode, trade cancelled.");
    }

    /** Traders can't hurt each other (melee or projectiles) while their trade is open. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        Player attacker = CombatTag.playerBehind(e.getDamager());
        if (attacker != null && tradingTogether(attacker.getUniqueId(), e.getEntity().getUniqueId())) {
            e.setCancelled(true);
        }
    }
}
