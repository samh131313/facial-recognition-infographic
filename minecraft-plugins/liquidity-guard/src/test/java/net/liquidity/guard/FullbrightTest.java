package net.liquidity.guard;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.logging.Logger;

final class FullbrightTest {
    static void run() throws Exception {
        System.out.println("/fullbright");
        if (PotionEffectType.getById(16) == null) {
            PotionEffectType.registerPotionEffectType(new PotionEffectType(16) {
                public double getDurationModifier() { return 1; }
                public org.bukkit.Color getColor() { return org.bukkit.Color.WHITE; }
                public String getName() { return "NIGHT_VISION"; }
                public boolean isInstant() { return false; }
            });
        }
        PotionEffectType nv = PotionEffectType.getById(16);
        File dir = Files.createTempDirectory("guard-fb-").toFile();
        Logger log = Logger.getLogger("FullbrightTest");
        boolean[] auth = {true};
        Fullbright fb = new Fullbright(null, dir, log, p -> auth[0]);
        GuardTest.Fake a = new GuardTest.Fake("FbOne"); GuardTest.make(a);
        GuardTest.check("off by default, no file", !fb.enabled(a.id) && !new File(dir, "fullbright.yml").exists());
        fb.refresh(Arrays.asList(a.player));
        GuardTest.check("off players get nothing", a.effects.isEmpty());
        fb.onCommand(a.player, null, "fb", new String[0]);
        PotionEffect fx = a.effects.get(16);
        GuardTest.check("toggle on: infinite, ambient, no particles", fb.enabled(a.id) && fx != null && Fullbright.isOurs(fx));
        a.effects.clear(); fb.refresh(Arrays.asList(a.player));
        GuardTest.check("re-applied after anything removes it (respawn, milk, totem, /effect clear)", Fullbright.isOurs(a.effects.get(16)));
        PotionEffect real = new PotionEffect(nv, 600, 0, false, true);
        a.effects.put(16, real); fb.refresh(Arrays.asList(a.player));
        GuardTest.check("a real potion night vision is never overwritten", a.effects.get(16) == real);
        a.effects.clear(); fb.refresh(Arrays.asList(a.player));
        GuardTest.check("ours returns once the real one ends", Fullbright.isOurs(a.effects.get(16)));
        fb.onCommand(a.player, null, "nv", new String[0]);
        GuardTest.check("toggle off removes ours", !fb.enabled(a.id) && a.effects.get(16) == null);
        a.effects.put(16, real); fb.refresh(Arrays.asList(a.player));
        GuardTest.check("toggle off leaves a real potion alone", a.effects.get(16) == real);
        a.effects.clear(); a.effects.put(16, Fullbright.create()); fb.refresh(Arrays.asList(a.player));
        GuardTest.check("stale copy (e.g. relog file) removed when off", a.effects.get(16) == null);
        auth[0] = false; fb.onCommand(a.player, null, "fb", new String[0]);
        GuardTest.check("not logged in: no toggle", !fb.enabled(a.id) && a.effects.isEmpty()); auth[0] = true;
        fb.onCommand(a.player, null, "fb", new String[0]);
        Fullbright again = new Fullbright(null, dir, log, p -> true);
        GuardTest.check("setting survives restart", again.enabled(a.id));
        GuardTest.check("previous settings backed up", fb.enabled(a.id) && new File(dir, "fullbright.yml").isFile());
        java.net.URL loc = Fullbright.class.getProtectionDomain().getCodeSource().getLocation();
        java.net.URL desc = loc.getPath().endsWith(".jar") ? new java.net.URL("jar:" + loc + "!/plugin.yml") : new java.net.URL(loc, "plugin.yml");
        YamlConfiguration y;
        try (java.io.InputStream in = desc.openStream()) { y = YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(in, "UTF-8")); }
        GuardTest.check("fullbright + fb/nv aliases registered, everyone allowed", y.contains("commands.fullbright")
                && y.getStringList("commands.fullbright.aliases").containsAll(Arrays.asList("fb", "nv"))
                && y.getBoolean("permissions.liquidityguard.fullbright.default"));
    }
}
