package net.liquidity.guard;

import fr.xephi.authme.events.LoginEvent;
import fr.xephi.authme.events.LogoutEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Empties a player's inventory while they are not logged in with AuthMe, and gives it back when they
 * log in, when they leave the server, or when the plugin stops.
 *
 * The items are kept in memory, so the exact same item objects are given back. They are also written
 * to plugins/LiquidityGuard/held/<uuid>.yml; that file is only read if memory is empty (after a crash).
 *
 * Safety rules:
 * - The file is written (atomically) before the inventory is cleared. If that fails, nothing is cleared.
 * - Saved items are never overwritten: anything new is appended, so a crash or an item given before
 *   login (for example a first-join kit) can't wipe what is already saved.
 * - Before giving items back, the file is moved to restored/, so the same items can't be given twice.
 * - Items already in the inventory at restore time are kept (added back; extras drop at the feet).
 */
final class LoginInventoryGuard implements Listener {

    /** What we are holding for one player: their original slots plus anything hidden later. */
    private static final class Held {
        final ItemStack[] slots;
        final List<ItemStack> extra = new ArrayList<>();

        Held(ItemStack[] slots) {
            this.slots = slots;
        }
    }

    private final Plugin plugin;
    private final Logger log;
    private final Predicate<Player> loggedIn;
    private final File heldDir;
    private final File restoredDir;
    private final Map<UUID, Held> memory = new HashMap<>();

    LoginInventoryGuard(Plugin plugin, File dataDir, Logger log, Predicate<Player> loggedIn) {
        this.plugin = plugin;
        this.log = log;
        this.loggedIn = loggedIn;
        this.heldDir = new File(dataDir, "held");
        this.restoredDir = new File(dataDir, "restored");
        heldDir.mkdirs();
        restoredDir.mkdirs();
    }

    /** Every second: hide anything an unauthenticated player has, give items back to anyone logged in. */
    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                check(p);
            }
        }, 20L, 20L);
    }

    void check(Player p) {
        if (isLoggedIn(p)) {
            if (isHolding(p)) {
                restore(p);
            }
        } else if (!isEmpty(p.getInventory())) {
            hide(p);
        }
    }

    void restoreEveryone() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isHolding(p)) {
                restore(p);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!isLoggedIn(p)) {
            hide(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(LoginEvent e) {
        Player p = e.getPlayer();
        onMainThread(() -> restore(p));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogout(LogoutEvent e) {
        Player p = e.getPlayer();
        onMainThread(() -> {
            if (p.isOnline() && !isLoggedIn(p)) {
                hide(p);
            }
        });
    }

    /** Runs before the server saves the player's data, so the saved player file has their items. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        restore(e.getPlayer());
    }

    void hide(Player p) {
        PlayerInventory inv = p.getInventory();
        if (isEmpty(inv)) {
            return;
        }
        ItemStack[] contents = inv.getContents();
        Held held;
        try {
            held = load(p);
        } catch (Exception ex) {
            log.log(Level.SEVERE, "Can't read " + heldFile(p) + "; leaving " + p.getName() + "'s inventory alone", ex);
            return;
        }
        Held next;
        if (held == null) {
            next = new Held(copy(contents));
        } else {
            next = new Held(held.slots);
            next.extra.addAll(held.extra);
            for (ItemStack it : contents) {
                if (real(it)) {
                    next.extra.add(it.clone());
                }
            }
        }
        try {
            write(p, next);
        } catch (IOException ex) {
            log.log(Level.SEVERE, "Can't save " + p.getName() + "'s inventory; leaving it alone", ex);
            return;
        }
        memory.put(p.getUniqueId(), next);
        inv.setContents(new ItemStack[contents.length]);
        p.updateInventory();
    }

    void restore(Player p) {
        Held held;
        try {
            held = load(p);
        } catch (Exception ex) {
            log.log(Level.SEVERE, "Can't read " + heldFile(p) + "; " + p.getName() + "'s items stay in that file", ex);
            return;
        }
        if (held == null) {
            return;
        }
        File file = heldFile(p);
        if (file.exists()) {
            File done = new File(restoredDir, p.getUniqueId() + "-" + System.currentTimeMillis() + ".yml");
            try {
                Files.move(file.toPath(), done.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                log.log(Level.SEVERE, "Can't move " + file + "; not restoring to avoid duplicates", ex);
                return;
            }
        }
        memory.remove(p.getUniqueId());

        PlayerInventory inv = p.getInventory();
        ItemStack[] current = inv.getContents();
        ItemStack[] slots = new ItemStack[current.length];
        List<ItemStack> giveBack = new ArrayList<>(held.extra);
        for (int i = 0; i < held.slots.length; i++) {
            if (!real(held.slots[i])) {
                continue;
            }
            if (i < slots.length) {
                slots[i] = held.slots[i];
            } else {
                giveBack.add(held.slots[i]);
            }
        }
        for (ItemStack it : current) {
            if (real(it)) {
                giveBack.add(it);
            }
        }
        inv.setContents(slots);
        for (ItemStack it : giveBack) {
            for (ItemStack left : inv.addItem(it).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), left);
            }
        }
        p.updateInventory();
    }

    boolean isHolding(Player p) {
        return memory.containsKey(p.getUniqueId()) || heldFile(p).exists();
    }

    File heldFile(Player p) {
        return new File(heldDir, p.getUniqueId() + ".yml");
    }

    /** Memory first (exact items); the file only when memory is empty, e.g. after a crash. */
    private Held load(Player p) throws Exception {
        Held mem = memory.get(p.getUniqueId());
        if (mem != null) {
            return mem;
        }
        File file = heldFile(p);
        if (!file.exists()) {
            return null;
        }
        YamlConfiguration yml = new YamlConfiguration();
        yml.load(file);
        int size = Math.max(0, yml.getInt("size", 41));
        ItemStack[] slots = new ItemStack[size];
        if (yml.isConfigurationSection("slots")) {
            for (String key : yml.getConfigurationSection("slots").getKeys(false)) {
                ItemStack it = yml.getItemStack("slots." + key);
                int i;
                try {
                    i = Integer.parseInt(key);
                } catch (NumberFormatException ex) {
                    i = -1;
                }
                if (it == null) {
                    continue;
                }
                if (i >= 0 && i < size) {
                    slots[i] = it;
                } else {
                    slots = append(slots, it);
                }
            }
        }
        Held held = new Held(slots);
        for (Object o : yml.getList("extra", new ArrayList<>())) {
            if (o instanceof ItemStack) {
                held.extra.add((ItemStack) o);
            }
        }
        return held;
    }

    private void write(Player p, Held held) throws IOException {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("name", p.getName());
        yml.set("size", held.slots.length);
        for (int i = 0; i < held.slots.length; i++) {
            if (real(held.slots[i])) {
                yml.set("slots." + i, held.slots[i]);
            }
        }
        yml.set("extra", held.extra);
        File file = heldFile(p);
        File tmp = new File(heldDir, file.getName() + ".tmp");
        yml.save(tmp);
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static ItemStack[] copy(ItemStack[] in) {
        ItemStack[] out = new ItemStack[in.length];
        for (int i = 0; i < in.length; i++) {
            out[i] = real(in[i]) ? in[i].clone() : null;
        }
        return out;
    }

    private static ItemStack[] append(ItemStack[] arr, ItemStack it) {
        ItemStack[] out = new ItemStack[arr.length + 1];
        System.arraycopy(arr, 0, out, 0, arr.length);
        out[arr.length] = it;
        return out;
    }

    private static boolean real(ItemStack it) {
        return it != null && it.getType() != Material.AIR;
    }

    private boolean isLoggedIn(Player p) {
        return loggedIn.test(p);
    }

    private static boolean isEmpty(PlayerInventory inv) {
        for (ItemStack it : inv.getContents()) {
            if (real(it)) {
                return false;
            }
        }
        return true;
    }

    private void onMainThread(Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, r);
        }
    }

    /** Test hook: forget what is in memory, as if the server had crashed and restarted. */
    void simulateRestart() {
        memory.clear();
    }
}
