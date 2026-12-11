package net.liquidity.guard;

import fr.xephi.authme.api.v3.AuthMeApi;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Two small protections for the Liquidity SMP (Paper 1.12.2 + AuthMe):
 * - {@link LoginInventoryGuard}: a player's inventory is empty until they log in with AuthMe,
 *   so someone joining under their name can't see it.
 * - {@link CombatTag}: after PvP, teleport commands are blocked for a few seconds.
 * - {@link DragonGuard}: no extra dragon eggs or duplicate dragons (1.12 bugs).
 * - {@link LegacyDepth}: 1.12/1.9 clients can't mine below y=0 (invisible to them) and are lifted out if they get there.
 * - {@link Ping}: /ping and /ping <player> in ms for everyone.
 * - {@link Coords}: saved, opt-in block coordinates and facing on the action bar.
 * - {@link Fullbright}: /fullbright (/fb, /nv), saved per player: infinite hidden Night Vision.
 * - {@link Changelog}: update notes shown once, before joining; /changelog.
 * - {@link RandomTeleport}: a safe /tpr that replaces EssentialsX's.
 * - {@link SpawnZone}: in the spawn obby, hunger is frozen and everyone can sprint.
 * - {@link RelogState}: fire, air, falling and potion effects survive a relog through AuthMe's login screen.
 * - {@link AdvancementGuard}: no advancement chat announcements before AuthMe login (Paper 1.16.5+).
 * - {@link AccountLink}: /link codes so another client's name loads as your main account (proxy swaps it).
 * - {@link ObbyEnderChest}: /ec opens your own ender chest, only inside the spawn obby.
 * - {@link Trade} + {@link TradeMenu}: /trade, a two-player swap menu (copies only) that checks both inventories and swaps in one tick.
 * - {@link WorldBackup}: nightly zip of the worlds and plugin data while the server runs; /lgbackup.
 */
public final class LiquidityGuard extends JavaPlugin {

    private LoginInventoryGuard inventoryGuard;
    private SpawnZone spawnZone;
    private Coords coords;
    private Fullbright fullbright;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new java.io.File(getDataFolder(), "changelog.json").exists()) {
            saveResource("changelog.json", false);
        }
        Changelog changelog = new Changelog(getDataFolder(), getLogger(), id -> Bukkit.getOfflinePlayer(id).hasPlayedBefore());
        Bukkit.getPluginManager().registerEvents(changelog, this);
        if (getCommand("changelog") != null) {
            getCommand("changelog").setExecutor(changelog);
        }
        inventoryGuard = new LoginInventoryGuard(this, getDataFolder(), getLogger(),
                p -> AuthMeApi.getInstance().isAuthenticated(p));
        CombatTag combat = new CombatTag(this, getConfig().getConfigurationSection("combat"));
        Bukkit.getPluginManager().registerEvents(inventoryGuard, this);
        Bukkit.getPluginManager().registerEvents(combat, this);
        Bukkit.getPluginManager().registerEvents(new RelogState(this, getDataFolder(), getLogger(),
                p -> AuthMeApi.getInstance().isAuthenticated(p)), this);
        Bukkit.getPluginManager().registerEvents(new DragonGuard(this, getDataFolder(), getLogger(),
                getConfig().getBoolean("dragon-guard.already-beaten", true)), this);
        AdvancementGuard advancementGuard = new AdvancementGuard(p -> AuthMeApi.getInstance().isAuthenticated(p));
        if (advancementGuard.active()) {
            Bukkit.getPluginManager().registerEvents(advancementGuard, this);
        }
        Bukkit.getPluginManager().registerEvents(new Ping(Ping::reflectPing), this);
        if (getConfig().getBoolean("legacy-depth.enabled", true)) {
            Bukkit.getPluginManager().registerEvents(new LegacyDepth(LegacyDepth.viaProtocol(),
                    p -> AuthMeApi.getInstance().isAuthenticated(p)), this);
        }
        coords = new Coords(getDataFolder(), getLogger(), p -> AuthMeApi.getInstance().isAuthenticated(p), Coords.paperActionBar());
        getCommand("coords").setExecutor(coords);
        coords.start(this);
        fullbright = new Fullbright(this, getDataFolder(), getLogger(), p -> AuthMeApi.getInstance().isAuthenticated(p));
        getCommand("fullbright").setExecutor(fullbright);
        Bukkit.getPluginManager().registerEvents(fullbright, this);
        fullbright.start();
        Trade trade = Trade.create(this, combat, p -> AuthMeApi.getInstance().isAuthenticated(p));
        getCommand("trade").setExecutor(trade);
        Bukkit.getPluginManager().registerEvents(trade, this);
        TradeMenu tradeMenu = new TradeMenu(this, trade);
        trade.viewer(tradeMenu);
        Bukkit.getPluginManager().registerEvents(tradeMenu, this);
        Bukkit.getPluginManager().registerEvents(new RandomTeleport(this, getConfig().getConfigurationSection("random-teleport"), new java.util.Random()), this);
        spawnZone = new SpawnZone(this, getConfig().getConfigurationSection("spawn-zone"));
        Bukkit.getPluginManager().registerEvents(spawnZone, this);
        spawnZone.start();
        ObbyEnderChest obbyEc = new ObbyEnderChest(this, spawnZone, p -> AuthMeApi.getInstance().isAuthenticated(p));
        getCommand("ec").setExecutor(obbyEc);
        Bukkit.getPluginManager().registerEvents(obbyEc, this);
        obbyEc.start();
        AccountLink link = new AccountLink(this, new java.io.File(getDataFolder(), "links.properties"),
                p -> AuthMeApi.getInstance().isAuthenticated(p), n -> AuthMeApi.getInstance().isRegistered(n));
        getCommand("link").setExecutor(link);
        getCommand("unlink").setExecutor(link);
        Bukkit.getPluginManager().registerEvents(new BedrockNames(), this);
        inventoryGuard.start();
        combat.start();
        WorldBackup backup = new WorldBackup(this, getConfig().getConfigurationSection("backup"), Bukkit.getWorldContainer());
        if (getCommand("lgbackup") != null) {
            getCommand("lgbackup").setExecutor(backup);
        }
        backup.start();
        getLogger().info("Login inventory guard, combat tag, relog state, spawn zone, safe /tpr, changelog, dragon guard, /ping, /trade (menu), obby /ec, /link and nightly backups enabled.");
    }

    @Override
    public void onDisable() {
        if (coords != null) coords.stop();
        if (fullbright != null) fullbright.stop();
        if (spawnZone != null) {
            spawnZone.restoreEveryone();
        }
        if (inventoryGuard != null) {
            inventoryGuard.restoreEveryone();
        }
    }
}
