package net.liquidity.guard;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Logger;

final class CoordsTest {
    static void run() throws Exception {
        System.out.println("/coords");
        File dir = Files.createTempDirectory("guard-coords-").toFile();
        List<String> bars = new ArrayList<>();
        boolean[] auth = {true};
        Logger log = Logger.getLogger("CoordsTest");
        Coords coords = new Coords(dir, log, p -> auth[0], (p, text) -> bars.add(p.getName() + ":" + text));
        GuardTest.Fake a = new GuardTest.Fake("CoordsOne"), b = new GuardTest.Fake("CoordsTwo");
        GuardTest.make(a); GuardTest.make(b);
        GuardTest.check("coords is off by default and creates no file", !coords.enabled(a.id) && !new File(dir, "coords.yml").exists());
        coords.refresh(Arrays.asList(a.player, b.player));
        GuardTest.check("off players get no action bar", bars.isEmpty());
        a.x = -0.1; a.y = -63.1; a.z = 25.9;
        coords.onCommand(a.player, null, "coords", new String[0]);
        GuardTest.check("any logged-in player can enable coords, immediately", coords.enabled(a.id) && bars.get(0).equals("CoordsOne:X: -1 Y: -64 Z: 25 | S"));
        GuardTest.check("another player's setting stays off", !coords.enabled(b.id));
        bars.clear(); a.x = 12.9;
        coords.refresh(Arrays.asList(a.player, b.player));
        GuardTest.check("refresh uses current block coordinates", bars.size() == 1 && bars.get(0).contains("X: 12"));
        bars.clear(); auth[0] = false;
        coords.refresh(Arrays.asList(a.player));
        coords.onCommand(b.player, null, "coords", new String[0]);
        GuardTest.check("unauthenticated players neither display nor toggle", bars.isEmpty() && !coords.enabled(b.id));
        auth[0] = true; a.online = false; coords.refresh(Arrays.asList(a.player));
        GuardTest.check("offline players receive no updates", bars.isEmpty()); a.online = true;
        Coords reloaded = new Coords(dir, log, p -> true, (p, text) -> bars.add(text));
        GuardTest.check("enabled UUID survives plugin restart/rejoin", reloaded.enabled(a.id) && !reloaded.enabled(b.id));
        reloaded.onCommand(a.player, null, "coords", new String[0]);
        GuardTest.check("disable clears action bar immediately", !reloaded.enabled(a.id) && bars.get(bars.size()-1).isEmpty());
        Coords again = new Coords(dir, log, p -> true, (p, text) -> {});
        GuardTest.check("disabled setting survives restart", !again.enabled(a.id));
        GuardTest.check("previous settings backed up before replacement", new File(dir, "coords.yml.bak").isFile());
        String[] facing = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
        for (int i=0; i<8; i++) {
            GuardTest.check("facing " + facing[i], Coords.format(new Location(null, 0, 64, 0, i*45, 0)).endsWith("| " + facing[i]));
        }
        GuardTest.check("negative yaw wraps east", Coords.format(new Location(null, 0, 64, 0, -90, 0)).endsWith("| E"));
        GuardTest.check("full turn wraps south", Coords.format(new Location(null, 0, 64, 0, 360, 0)).endsWith("| S"));
        GuardTest.check("checks ~10x per second", Coords.PERIOD_TICKS == 2L);
        auth[0] = true; a.online = true; a.x = 12.9;
        Coords quick = new Coords(Files.createTempDirectory("guard-coords-quick-").toFile(), log, p -> true, (p, text) -> bars.add(text));
        quick.onCommand(a.player, null, "coords", new String[0]); bars.clear();
        quick.refresh(Arrays.asList(a.player)); quick.refresh(Arrays.asList(a.player)); quick.refresh(Arrays.asList(a.player));
        GuardTest.check("unchanged position sends once, not every pass", bars.size() == 1);
        a.x = 20.5; quick.refresh(Arrays.asList(a.player));
        GuardTest.check("a moved block sends at once", bars.size() == 2 && bars.get(1).contains("X: 20"));
        for (int i = 0; i < Coords.KEEPALIVE_PASSES; i++) quick.refresh(Arrays.asList(a.player));
        GuardTest.check("unchanged text is resent about once a second", bars.size() == 3);
        File bad = Files.createTempDirectory("guard-coords-save-fail-").toFile();
        Coords unsavable = new Coords(bad, log, p -> true, (p, text) -> bars.add(text));
        Files.write(new File(bad, "coords.yml.tmp").toPath(), new byte[0]);
        // A directory at the destination cannot be replaced by the preferences file.
        new File(bad, "coords.yml").mkdir();
        int before = bars.size();
        unsavable.onCommand(a.player, null, "coords", new String[0]);
        GuardTest.check("failed save rolls toggle back without displaying", !unsavable.enabled(a.id) && bars.size() == before);
        File corrupt = Files.createTempDirectory("guard-coords-corrupt-").toFile();
        byte[] invalid = "enabled: [not-a-uuid]\n".getBytes(StandardCharsets.UTF_8);
        Files.write(new File(corrupt, "coords.yml").toPath(), invalid);
        Coords broken = new Coords(corrupt, log, p -> true, (p,text)->{});
        broken.onCommand(a.player, null, "coords", new String[0]);
        GuardTest.check("corrupt preferences preserved without disabling the Guard plugin", !broken.enabled(a.id) && Arrays.equals(invalid, Files.readAllBytes(new File(corrupt,"coords.yml").toPath())));
        java.net.URL location = Coords.class.getProtectionDomain().getCodeSource().getLocation();
        java.net.URL descriptor = location.getPath().endsWith(".jar") ? new java.net.URL("jar:" + location + "!/plugin.yml") : new java.net.URL(location, "plugin.yml");
        YamlConfiguration plugin;
        try (java.io.InputStream resource = descriptor.openStream()) {
            plugin = YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(resource, StandardCharsets.UTF_8));
        }
        GuardTest.check("coords registered and granted to everyone by default", plugin.contains("commands.coords") && plugin.getBoolean("permissions.liquidityguard.coords.default"));
    }
}
