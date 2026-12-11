package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The /trade menu. Safety rules:
 * - Every click and drag while the menu is open is cancelled (top AND the player's own inventory), at
 *   LOWEST and again at HIGHEST in case another plugin un-cancels it. The menu never gives or takes items.
 * - Items shown are copies with a hidden marker line; any marked copy found in a real inventory (should be
 *   impossible) is deleted on close and on join, and logged.
 * - Clicks only send a request (offer / take back / confirm / cancel) that runs on the next tick through the
 *   same checked {@link Trade} logic as the chat commands, so the swap never runs inside an inventory event.
 * - Closing the menu cancels the trade, so nobody can rearrange their inventory mid-trade.
 *
 * Layout (6 rows): left 4 columns x 5 rows = your offer, column 5 = divider, right 4 x 5 = their offer,
 * bottom row = your Confirm, help, Cancel, their status.
 */
final class TradeMenu implements Listener, Trade.Viewer {

    static final String MARK = ChatColor.DARK_GRAY + "" + ChatColor.ITALIC + "Trade preview";
    private static final int ROWS = 5, SIZE = 54;
    private static final int CONFIRM = 45, HELP = 48, CANCEL = 50, THEIRS = 53;

    private final Plugin plugin;
    private final Trade trade;
    private final Set<UUID> closingByPlugin = new HashSet<>();

    /** Marks our inventories; also remembers whose menu it is. */
    static final class Holder implements InventoryHolder {
        final UUID owner;
        Inventory inv;
        Holder(UUID owner) { this.owner = owner; }
        @Override public Inventory getInventory() { return inv; }
    }

    TradeMenu(Plugin plugin, Trade trade) {
        this.plugin = plugin;
        this.trade = trade;
    }

    // ------------------------------------------------------------------ Trade.Viewer

    @Override
    public void opened(Trade.Session s) {
        // Next tick: never open an inventory from inside a command/inventory event.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (trade.sessionOf(s.a) != s) return;
            for (UUID id : new UUID[]{s.a, s.b}) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) continue;
                Holder h = holderOf(p);
                if (h != null) { render(s, p, h.inv); continue; }
                Holder nh = new Holder(id);
                Player other = Bukkit.getPlayer(s.other(id));
                nh.inv = Bukkit.createInventory(nh, SIZE, "Trade: " + (other == null ? "?" : other.getName()));
                render(s, p, nh.inv);
                p.openInventory(nh.inv);
            }
        });
    }

    @Override
    public boolean changed(Trade.Session s) {
        boolean shown = false;
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player p = Bukkit.getPlayer(id);
            Holder h = p == null ? null : holderOf(p);
            if (h != null) { render(s, p, h.inv); shown = true; }
        }
        return shown;
    }

    @Override
    public void ended(Trade.Session s) {
        for (UUID id : new UUID[]{s.a, s.b}) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || holderOf(p) == null || closingByPlugin.contains(id)) continue;
            closingByPlugin.add(id);
            try { p.closeInventory(); } finally { closingByPlugin.remove(id); }
            strip(p);
        }
    }

    // ------------------------------------------------------------------ drawing

    private void render(Trade.Session s, Player me, Inventory inv) {
        UUID id = me.getUniqueId(), other = s.other(id);
        boolean mine = id.equals(s.a) ? s.confirmA : s.confirmB;
        boolean theirs = other.equals(s.a) ? s.confirmA : s.confirmB;
        Player op = Bukkit.getPlayer(other);
        String otherName = op == null ? "?" : op.getName();
        ItemStack[] c = new ItemStack[SIZE];
        fillSide(c, s.offers(id), 0);
        fillSide(c, s.offers(other), 5);
        ItemStack div = icon(mat("GRAY_STAINED_GLASS_PANE", "GLASS_PANE"), ChatColor.DARK_GRAY + "|");
        for (int r = 0; r < ROWS; r++) c[r * 9 + 4] = div;
        ItemStack filler = icon(mat("BLACK_STAINED_GLASS_PANE", "GLASS_PANE"), " ");
        for (int i = 45; i < 54; i++) c[i] = filler;
        c[CONFIRM] = mine
                ? icon(mat("LIME_CONCRETE", "EMERALD_BLOCK"), ChatColor.GREEN + "You confirmed", ChatColor.GRAY + "Waiting for " + otherName + ".")
                : icon(mat("YELLOW_CONCRETE", "GOLD_BLOCK"), ChatColor.YELLOW + "Click to CONFIRM",
                        ChatColor.GRAY + "Check both sides first.", ChatColor.GRAY + "Any change resets both confirms.");
        c[HELP] = icon(Material.PAPER, ChatColor.GOLD + "How to trade",
                ChatColor.GRAY + "Your inventory (below):", ChatColor.WHITE + " Left-click: offer the whole stack",
                ChatColor.WHITE + " Right-click: offer 1 more",
                ChatColor.GRAY + "Your offer (left side):", ChatColor.WHITE + " Left-click: take it back",
                ChatColor.WHITE + " Right-click: take 1 back",
                ChatColor.GRAY + "Nothing moves until you BOTH confirm.");
        c[CANCEL] = icon(Material.BARRIER, ChatColor.RED + "Cancel trade", ChatColor.GRAY + "(closing the menu also cancels)");
        c[THEIRS] = theirs
                ? icon(mat("LIME_CONCRETE", "EMERALD_BLOCK"), ChatColor.GREEN + otherName + " confirmed")
                : icon(mat("RED_CONCRETE", "REDSTONE_BLOCK"), ChatColor.RED + otherName + " has not confirmed");
        inv.setContents(c);
    }

    private static void fillSide(ItemStack[] c, List<Trade.Offer> offers, int col0) {
        for (int i = 0; i < offers.size() && i < ROWS * 4; i++) {
            ItemStack shown = offers.get(i).item.clone();
            ItemMeta m = shown.getItemMeta();
            if (m != null) {
                List<String> lore = m.hasLore() ? new ArrayList<>(m.getLore()) : new ArrayList<>();
                lore.add(MARK);
                m.setLore(lore);
                shown.setItemMeta(m);
            }
            c[(i / 4) * 9 + col0 + (i % 4)] = shown;
        }
    }

    /** Index into the offer list for a top slot in the left (own) area, or -1. */
    static int ownIndex(int raw) {
        if (raw < 0 || raw >= ROWS * 9) return -1;
        int col = raw % 9, row = raw / 9;
        return col < 4 ? row * 4 + col : -1;
    }

    private static ItemStack icon(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m == null ? Material.STONE : m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> l = new ArrayList<>(Arrays.asList(lore));
            l.add(MARK);
            meta.setLore(l);
            it.setItemMeta(meta);
        }
        return it;
    }

    private static Material mat(String modern, String fallback) {
        Material m = Material.matchMaterial(modern);
        return m != null ? m : Material.matchMaterial(fallback);
    }

    // ------------------------------------------------------------------ events

    static Holder holderOf(HumanEntity p) {
        Inventory top = topOf(p);
        return top != null && top.getHolder() instanceof Holder ? (Holder) top.getHolder() : null;
    }

    /**
     * The open top inventory without calling InventoryView methods (InventoryView is a class in the 1.12
     * API this compiles against but an interface on 26.x). Our holder keeps the inventory itself.
     */
    private static Inventory topOf(HumanEntity p) {
        for (Holder h : OPEN) if (h.owner.equals(p.getUniqueId())) return h.inv;
        return null;
    }

    /** Menus currently open (added on open, removed on close). */
    private static final Set<Holder> OPEN = new HashSet<>();

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(org.bukkit.event.inventory.InventoryOpenEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            if (e.isCancelled()) return;
            OPEN.add((Holder) e.getInventory().getHolder());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClickFirst(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        ClickType click = e.getClick();
        boolean right = click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT;
        boolean simple = click == ClickType.LEFT || click == ClickType.RIGHT || click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT;
        if (!simple) return;
        Runnable action = null;
        if (raw >= SIZE) {
            // The player's own inventory. getSlot() is the PlayerInventory index: 0-8 hotbar, 9-35 main.
            int slot = e.getSlot();
            if (e.getClickedInventory() instanceof PlayerInventory && slot >= 0 && slot < 36
                    && e.getSlotType() != InventoryType.SlotType.ARMOR) {
                action = () -> trade.offerSlot(Trade.side(p), slot, right ? 1 : 0);
            }
        } else if (raw == CONFIRM) {
            action = () -> trade.command(Trade.side(p), new String[]{"confirm"});
        } else if (raw == CANCEL) {
            action = () -> trade.command(Trade.side(p), new String[]{"cancel"});
        } else {
            int idx = ownIndex(raw);
            if (idx >= 0) action = () -> trade.takeBack(Trade.side(p), idx, right ? 1 : 0);
        }
        if (action != null) {
            Runnable a = action;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (trade.inTrade(p.getUniqueId())) a.run();
            });
        }
        Bukkit.getScheduler().runTask(plugin, p::updateInventory);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClickLast(InventoryClickEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDragFirst(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDragLast(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder)) return;
        Holder h = (Holder) e.getInventory().getHolder();
        OPEN.remove(h);
        HumanEntity p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (p instanceof Player) Bukkit.getScheduler().runTask(plugin, () -> strip((Player) p));
        if (closingByPlugin.contains(id) || !trade.inTrade(id)) return;
        closingByPlugin.add(id);   // don't try to close this player's menu again while cancelling
        try {
            trade.leave(id, p.getName() + " closed the trade menu, trade cancelled.");
        } finally {
            closingByPlugin.remove(id);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) { strip(e.getPlayer()); }

    /** Deletes any menu copy that somehow reached a real inventory. Should never find anything. */
    void strip(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] c = inv.getContents();
        boolean found = false;
        for (int i = 0; i < c.length; i++) {
            if (marked(c[i])) { c[i] = null; found = true; }
        }
        if (found) inv.setContents(c);
        if (marked(p.getItemOnCursor())) { p.setItemOnCursor(null); found = true; }
        if (found) {
            plugin.getLogger().warning("Removed trade-menu preview copies from " + p.getName() + "'s inventory.");
            p.updateInventory();
        }
    }

    static boolean marked(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return false;
        ItemMeta m = it.getItemMeta();
        if (m == null || !m.hasLore()) return false;
        List<String> lore = m.getLore();
        return lore != null && !lore.isEmpty() && MARK.equals(lore.get(lore.size() - 1));
    }
}
