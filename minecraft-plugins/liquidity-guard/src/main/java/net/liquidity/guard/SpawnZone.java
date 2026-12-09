package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.EntityEffect;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Inside the spawn obby: hunger never goes down (and is never refilled for free), and everyone can
 * sprint. Sprinting needs a food level above 6, which the game client checks itself, so a player
 * below that is shown 7 while inside; their real food level is kept and put back when they leave.
 * Food eaten inside counts toward the real level.
 */
final class SpawnZone implements Listener {

    private final Plugin plugin;
    private final boolean enabled;
    private final String world;
    private final int[] min = new int[3];
    private final int[] max = new int[3];
    private final int sprintFood;
    private final boolean noDamagePvp;
    private final boolean noDurabilityLoss;
    /** Real food level of each player currently inside. */
    private final Map<UUID, Integer> real = new HashMap<>();

    SpawnZone(Plugin plugin, ConfigurationSection cfg) {
        this.plugin = plugin;
        this.enabled = cfg == null || cfg.getBoolean("enabled", true);
        this.world = cfg == null ? "world" : cfg.getString("world", "world");
        List<Integer> a = cfg == null ? null : cfg.getIntegerList("min");
        List<Integer> b = cfg == null ? null : cfg.getIntegerList("max");
        int[] da = {42, 62, -141}, db = {56, 126, -127};
        for (int i = 0; i < 3; i++) {
            int lo = a != null && a.size() == 3 ? a.get(i) : da[i];
            int hi = b != null && b.size() == 3 ? b.get(i) : db[i];
            min[i] = Math.min(lo, hi);
            max[i] = Math.max(lo, hi);
        }
        this.sprintFood = cfg == null ? 7 : Math.max(0, Math.min(20, cfg.getInt("min-food-to-sprint", 7)));
        this.noDamagePvp = cfg == null || cfg.getBoolean("knockback-only-pvp", true);
        this.noDurabilityLoss = cfg == null || cfg.getBoolean("no-durability-loss", true);
    }

    void start() {
        if (!enabled) {
            return;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 10L, 10L);
    }

    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            update(p);
        }
    }

    boolean inside(Location l) {
        if (l == null || l.getWorld() == null || !world.equals(l.getWorld().getName())) {
            return false;
        }
        int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
        return x >= min[0] && x <= max[0] && y >= min[1] && y <= max[1] && z >= min[2] && z <= max[2];
    }

    void update(Player p) {
        if (!enabled) {
            return;
        }
        UUID id = p.getUniqueId();
        boolean in = !p.isDead() && inside(p.getLocation());
        Integer stored = real.get(id);
        if (in) {
            if (stored == null) {
                stored = p.getFoodLevel();
                real.put(id, stored);
            }
            p.setExhaustion(0f); // no saturation drain either
            int shown = Math.max(stored, sprintFood);
            if (p.getFoodLevel() != shown) {
                p.setFoodLevel(shown);
            }
        } else if (stored != null) {
            leave(p);
        }
    }

    /** Puts the real food level back. */
    void leave(Player p) {
        Integer stored = real.remove(p.getUniqueId());
        if (stored != null && !p.isDead()) {
            p.setFoodLevel(stored);
        }
    }

    /**
     * Player-vs-player hits inside the obby do no damage AND don't wear armor. (Resistance V alone still
     * costs armor durability on every hit.) The hit is cancelled and vanilla-style knockback, the red hurt
     * flash and the hurt sound are applied by hand. The usual half-second between hits is kept, so it
     * can't be spam-clicked. Runs first, so the combat tag never sees these hits.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent e) {
        if (!enabled || !noDamagePvp || !(e.getEntity() instanceof Player)) {
            return;
        }
        Player victim = (Player) e.getEntity();
        Entity damager = e.getDamager();
        Player attacker = damager instanceof Player ? (Player) damager
                : damager instanceof Projectile && ((Projectile) damager).getShooter() instanceof Player
                ? (Player) ((Projectile) damager).getShooter() : null;
        if (attacker == null || attacker.equals(victim) || !inside(victim.getLocation())) {
            return;
        }
        e.setCancelled(true);
        if (victim.getNoDamageTicks() > victim.getMaximumNoDamageTicks() / 2) {
            return; // still in the half-second after the last hit, like vanilla
        }
        // Vanilla knockback: 0.4 away from the attacker (+0.4 up), plus 0.5 per Knockback level / sprint hit.
        Location from = damager.getLocation(), to = victim.getLocation();
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4) {
            dx = Math.random() - 0.5; dz = Math.random() - 0.5; len = Math.sqrt(dx * dx + dz * dz);
        }
        int extra = 0;
        if (damager instanceof Player) {
            ItemStack hand = attacker.getInventory().getItemInMainHand();
            extra += hand == null ? 0 : hand.getEnchantmentLevel(Enchantment.KNOCKBACK);
            if (attacker.isSprinting()) {
                extra++;
            }
        }
        Vector v = victim.getVelocity();
        double strength = 0.4 + 0.5 * extra;
        Vector kb = new Vector(v.getX() / 2 + dx / len * strength, Math.min(0.4, v.getY() / 2 + 0.4), v.getZ() / 2 + dz / len * strength);
        victim.setVelocity(kb);
        playHurt(victim);
        victim.getWorld().playSound(to, Sound.ENTITY_PLAYER_HURT, 1f, 1f);
        victim.setNoDamageTicks(victim.getMaximumNoDamageTicks());
    }

    /** No tool, weapon, armor or other item wear inside the inner obby, including existing profiles. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemDamage(PlayerItemDamageEvent e) {
        if (enabled && noDurabilityLoss && inside(e.getPlayer().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        Integer stored = real.get(p.getUniqueId());
        if (stored == null) {
            return;
        }
        int now = p.getFoodLevel(), next = e.getFoodLevel();
        if (next < now) {
            e.setCancelled(true); // no hunger loss inside
            return;
        }
        int gained = next - now; // eating
        int newReal = Math.min(20, stored + gained);
        real.put(p.getUniqueId(), newReal);
        e.setFoodLevel(Math.max(newReal, sprintFood));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        leave(e.getPlayer()); // saved with their real hunger
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        real.remove(e.getEntity().getUniqueId()); // respawning gives full hunger anyway
    }

    /**
     * Red hurt flash without damage. Modern Paper (1.19.4+, incl. 26.x) deprecates EntityEffect.HURT in
     * favour of LivingEntity#playHurtAnimation(float); 1.12 only has the EntityEffect. Reflection keeps
     * one source for both builds.
     */
    @SuppressWarnings("deprecation")
    static void playHurt(Player victim) {
        try {
            java.lang.reflect.Method m = victim.getClass().getMethod("playHurtAnimation", float.class);
            m.invoke(victim, 0f);
            return;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // older server: fall through
        }
        victim.playEffect(EntityEffect.HURT);
    }

    void restoreEveryone() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            leave(p);
        }
    }

    Integer realFood(Player p) {
        return real.get(p.getUniqueId());
    }
}
