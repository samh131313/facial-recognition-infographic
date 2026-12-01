package net.liquidity.guard;

import fr.xephi.authme.api.v3.AuthMeApi;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Two small protections for the Liquidity SMP (Paper 1.12.2 + AuthMe):
 * - {@link LoginInventoryGuard}: a player's inventory is empty until they log in with AuthMe,
 *   so someone joining under their name can't see it.
 * - {@link CombatTag}: after PvP, teleport commands are blocked for a few seconds.
 * - {@link RandomTeleport}: a safe /tpr that replaces EssentialsX's.
 * - {@link SpawnZone}: in the spawn obby, hunger is frozen and everyone can sprint.
 * - {@link RelogState}: fire, air, falling and potion effects survive a relog through AuthMe's login screen.
 */
public final class LiquidityGuard extends JavaPlugin {

    private LoginInventoryGuard inventoryGuard;
    private SpawnZone spawnZone;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        inventoryGuard = new LoginInventoryGuard(this, getDataFolder(), getLogger(),
                p -> AuthMeApi.getInstance().isAuthenticated(p));
        CombatTag combat = new CombatTag(this, getConfig().getConfigurationSection("combat"));
        Bukkit.getPluginManager().registerEvents(inventoryGuard, this);
        Bukkit.getPluginManager().registerEvents(combat, this);
        Bukkit.getPluginManager().registerEvents(new RelogState(this, getDataFolder(), getLogger(),
                p -> AuthMeApi.getInstance().isAuthenticated(p)), this);
        Bukkit.getPluginManager().registerEvents(new RandomTeleport(this, getConfig().getConfigurationSection("random-teleport"), new java.util.Random()), this);
        spawnZone = new SpawnZone(this, getConfig().getConfigurationSection("spawn-zone"));
        Bukkit.getPluginManager().registerEvents(spawnZone, this);
        spawnZone.start();
        inventoryGuard.start();
        combat.start();
        getLogger().info("Login inventory guard, combat tag, relog state, spawn zone and safe /tpr enabled.");
    }

    @Override
    public void onDisable() {
        if (spawnZone != null) {
            spawnZone.restoreEveryone();
        }
        if (inventoryGuard != null) {
            inventoryGuard.restoreEveryone();
        }
    }
}
