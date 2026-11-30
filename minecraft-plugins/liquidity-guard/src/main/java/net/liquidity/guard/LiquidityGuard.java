package net.liquidity.guard;

import fr.xephi.authme.api.v3.AuthMeApi;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Two small protections for the Liquidity SMP (Paper 1.12.2 + AuthMe):
 * - {@link LoginInventoryGuard}: a player's inventory is empty until they log in with AuthMe,
 *   so someone joining under their name can't see it.
 * - {@link CombatTag}: after PvP, teleport commands are blocked for a few seconds.
 */
public final class LiquidityGuard extends JavaPlugin {

    private LoginInventoryGuard inventoryGuard;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        inventoryGuard = new LoginInventoryGuard(this, getDataFolder(), getLogger(),
                p -> AuthMeApi.getInstance().isAuthenticated(p));
        CombatTag combat = new CombatTag(this, getConfig().getConfigurationSection("combat"));
        Bukkit.getPluginManager().registerEvents(inventoryGuard, this);
        Bukkit.getPluginManager().registerEvents(combat, this);
        inventoryGuard.start();
        combat.start();
        getLogger().info("Login inventory guard and combat tag enabled.");
    }

    @Override
    public void onDisable() {
        if (inventoryGuard != null) {
            inventoryGuard.restoreEveryone();
        }
    }
}
