package net.liquidity.guard;

import fr.xephi.authme.events.LoginEvent;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logging out can't be used to escape burning, drowning, a fall or a bad potion effect.
 *
 * Vanilla saves these, but AuthMe's login screen undoes them: while a player is logging in, AuthMe
 * moves them to spawn (resetting the fall), makes them immune (fire burns out harmlessly) and lets
 * their air refill. So the state is saved when an authenticated player leaves and put back right
 * after their next AuthMe login (a few ticks later, after AuthMe has moved them back).
 * Saved in plugins/LiquidityGuard/relog/<uuid>.yml so it survives a restart; used once.
 */
final class RelogState implements Listener {

    private final Plugin plugin;
    private final Logger log;
    private final Predicate<Player> loggedIn;
    private final File dir;

    RelogState(Plugin plugin, File dataDir, Logger log, Predicate<Player> loggedIn) {
        this.plugin = plugin;
        this.log = log;
        this.loggedIn = loggedIn;
        this.dir = new File(dataDir, "relog");
        dir.mkdirs();
    }

    File file(UUID id) {
        return new File(dir, id + ".yml");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        save(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(LoginEvent e) {
        Player p = e.getPlayer();
        if (plugin == null) {
            apply(p);
            return;
        }
        // AuthMe moves the player back to where they logged out around the time of this event.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                apply(p);
            }
        }, 5L);
    }

    void save(Player p) {
        File f = file(p.getUniqueId());
        if (!loggedIn.test(p) || p.isDead()) {
            return; // state on the login screen isn't real; a dead player has nothing to carry over
        }
        int fire = Math.max(0, p.getFireTicks());
        int air = p.getRemainingAir();
        float fall = Math.max(0f, p.getFallDistance());
        List<PotionEffect> effects = new ArrayList<>(p.getActivePotionEffects());
        if (fire == 0 && air >= p.getMaximumAir() && fall < 1f && effects.isEmpty()) {
            if (f.exists() && !f.delete()) {
                log.warning("Couldn't delete old " + f);
            }
            return;
        }
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("name", p.getName());
        yml.set("fire", fire);
        yml.set("air", air);
        yml.set("fall", (double) fall);
        List<String> list = new ArrayList<>();
        for (PotionEffect fx : effects) {
            list.add(effectToken(fx.getType()) + ":" +fx.getDuration() + ":" + fx.getAmplifier() + ":" + fx.isAmbient() + ":" + fx.hasParticles());
        }
        yml.set("effects", list);
        try {
            yml.save(f);
        } catch (IOException ex) {
            log.log(Level.WARNING, "Couldn't save relog state for " + p.getName(), ex);
        }
    }

    /**
     * Saved files hold the legacy numeric id (written by 1.12 and by 26.3 alike). Vanilla effects that
     * exist in 1.12 kept their ids on modern servers; if an id ever stops resolving, fall back to the
     * Bukkit name so a relog file never silently loses its effects.
     */
    /** Numeric id while the server still has getId() (readable by 1.12 too), else the Bukkit name. */
    @SuppressWarnings("deprecation")
    static String effectToken(PotionEffectType type) {
        try {
            Object id = PotionEffectType.class.getMethod("getId").invoke(type);
            if (id instanceof Integer) {
                return String.valueOf(id);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // getId() removed on this server
        }
        return type.getName();
    }

    @SuppressWarnings("deprecation")
    static PotionEffectType effectType(String token) {
        PotionEffectType type = null;
        try {
            type = PotionEffectType.getById(Integer.parseInt(token));
        } catch (NumberFormatException | UnsupportedOperationException ignored) {
            // not numeric / ids unsupported
        }
        if (type == null) {
            try {
                type = PotionEffectType.getByName(token);
            } catch (RuntimeException ignored) {
                // unknown name
            }
        }
        return type;
    }

    @SuppressWarnings("deprecation")
    void apply(Player p) {
        File f = file(p.getUniqueId());
        if (!f.exists()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(f);
        if (!f.delete()) {
            log.warning("Couldn't delete " + f + "; not applying it twice");
            return;
        }
        int fire = yml.getInt("fire", 0);
        if (fire > p.getFireTicks()) {
            p.setFireTicks(fire);
        }
        int air = yml.getInt("air", p.getMaximumAir());
        if (air < p.getRemainingAir()) {
            p.setRemainingAir(Math.max(-19, air));
        }
        float fall = (float) yml.getDouble("fall", 0);
        if (fall > 0 && !p.isOnGround()) {
            // Back in the air where they logged out: the fall continues and lands with normal
            // fall damage (armor and Feather Falling still count).
            p.setFallDistance(p.getFallDistance() + fall);
        }
        for (String s : yml.getStringList("effects")) {
            String[] part = s.split(":");
            if (part.length < 5) {
                continue;
            }
            try {
                PotionEffectType type = effectType(part[0]);
                if (type == null) {
                    continue;
                }
                p.addPotionEffect(new PotionEffect(type, Integer.parseInt(part[1]), Integer.parseInt(part[2]),
                        Boolean.parseBoolean(part[3]), Boolean.parseBoolean(part[4])), true);
            } catch (NumberFormatException ignored) {
                // skip a malformed entry
            }
        }
    }
}
