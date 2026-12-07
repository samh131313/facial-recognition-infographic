package net.liquidity.guard;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Nightly backup of the worlds and plugin data, made while the server keeps running.
 *
 * Same steps as doing it by hand: "save-off", "save-all flush" (writes every chunk to disk and waits),
 * then the folders are zipped on a background thread, then "save-on". Zips go to backups/ next to the
 * worlds, the newest {@code keep} are kept. /lgbackup now runs one right away; /lgbackup shows the last result.
 */
final class WorldBackup implements CommandExecutor {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm");
    static final String PREFIX = "smp-";

    private final Plugin plugin;
    private final Logger log;
    private final boolean enabled;
    private final LocalTime at;
    private final int keep;
    private final File root;
    private final File folder;
    private final List<String> worlds;
    private final boolean pluginData;
    private LocalDate lastRunDay;
    private volatile boolean running;
    private volatile String lastResult = "No backup made since the server started.";

    WorldBackup(Plugin plugin, ConfigurationSection cfg, File root) {
        this.plugin = plugin;
        this.log = plugin == null ? Logger.getLogger("backup") : plugin.getLogger();
        this.root = root;
        this.enabled = cfg == null || cfg.getBoolean("enabled", true);
        this.at = parseTime(cfg == null ? "09:30" : cfg.getString("time", "09:30"));
        this.keep = Math.max(1, cfg == null ? 7 : cfg.getInt("keep", 7));
        this.folder = new File(root, cfg == null ? "backups" : cfg.getString("folder", "backups"));
        List<String> w = cfg == null ? null : cfg.getStringList("worlds");
        this.worlds = (w == null || w.isEmpty()) ? Arrays.asList("world", "world_nether", "world_the_end") : w;
        this.pluginData = cfg == null || cfg.getBoolean("plugin-data", true);
        this.lastRunDay = lastBackupDay(folder); // a restart never skips a day: it goes by the newest backup on disk
    }

    /** Date of the newest smp-yyyy-MM-dd_HHmm.zip in the folder, or the day before yesterday if there is none. */
    static LocalDate lastBackupDay(File dir) {
        LocalDate best = LocalDate.now().minusDays(2);
        File[] all = dir.listFiles((d, n) -> n.startsWith(PREFIX) && n.endsWith(".zip"));
        if (all != null) {
            for (File f : all) {
                try {
                    LocalDate day = LocalDate.parse(f.getName().substring(PREFIX.length(), PREFIX.length() + 10));
                    if (day.isAfter(best)) best = day;
                } catch (Exception ignored) {
                }
            }
        }
        return best;
    }

    static LocalTime parseTime(String s) {
        try {
            return LocalTime.parse(s.trim().length() == 4 ? "0" + s.trim() : s.trim());
        } catch (Exception e) {
            return LocalTime.of(4, 30);
        }
    }

    /** Due once per day, at or after the set time. */
    static boolean due(LocalDateTime now, LocalTime at, LocalDate lastRunDay) {
        return !now.toLocalDate().equals(lastRunDay) && !now.toLocalTime().isBefore(at);
    }

    void start() {
        if (!enabled) {
            return;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            LocalDateTime now = LocalDateTime.now();
            if (due(now, at, lastRunDay)) {
                lastRunDay = now.toLocalDate();
                run(null);
            }
        }, 20L * 60, 20L * 60);
    }

    /** What goes in the zip: the world folders, plus each plugin's data folder (no jars). */
    List<File> sources() {
        List<File> out = new ArrayList<>();
        for (String w : worlds) {
            File f = new File(root, w);
            if (f.isDirectory()) {
                out.add(f);
            }
        }
        if (pluginData) {
            File plugins = new File(root, "plugins");
            File[] dirs = plugins.listFiles(File::isDirectory);
            if (dirs != null) {
                Arrays.sort(dirs);
                for (File d : dirs) {
                    out.add(d);
                }
            }
        }
        return out;
    }

    void run(CommandSender who) {
        if (running) {
            if (who != null) {
                who.sendMessage("A backup is already running.");
            }
            return;
        }
        running = true;
        long t0 = System.currentTimeMillis();
        org.bukkit.command.ConsoleCommandSender console = Bukkit.getConsoleSender();
        Bukkit.dispatchCommand(console, "save-off");
        Bukkit.dispatchCommand(console, "save-all flush");
        List<File> src = sources();
        File out = new File(folder, PREFIX + LocalDateTime.now().format(STAMP) + ".zip");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String result;
            try {
                long bytes = zip(root, src, out);
                List<File> removed = prune(folder, keep);
                result = String.format("Backup OK: %s, %.1f MB, %d s, kept newest %d (removed %d).",
                        out.getName(), bytes / 1048576.0, (System.currentTimeMillis() - t0) / 1000, keep, removed.size());
                log.info(result);
            } catch (Exception e) {
                result = "Backup FAILED: " + e;
                log.severe(result);
                new File(out.getPath() + ".tmp").delete();
            }
            String done = result;
            Bukkit.getScheduler().runTask(plugin, () -> {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-on");
                running = false;
                lastResult = done;
                if (who != null) {
                    who.sendMessage(done);
                }
            });
        });
    }

    /** Zips the folders (paths relative to root) into out, via out.tmp so a half-written zip never looks finished. */
    static long zip(File root, List<File> sources, File out) throws IOException {
        out.getParentFile().mkdirs();
        File tmp = new File(out.getPath() + ".tmp");
        byte[] buf = new byte[1 << 16];
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            for (File s : sources) {
                addTree(z, root, s, buf);
            }
        }
        if (!tmp.renameTo(out)) {
            throw new IOException("could not rename " + tmp + " to " + out);
        }
        return out.length();
    }

    private static void addTree(ZipOutputStream z, File root, File f, byte[] buf) throws IOException {
        String name = root.toPath().relativize(f.toPath()).toString().replace('\\', '/');
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null) {
                return;
            }
            Arrays.sort(kids);
            for (File k : kids) {
                addTree(z, root, k, buf);
            }
            return;
        }
        if (f.getName().equals("session.lock") || f.getName().endsWith(".jar")) {
            return;
        }
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                z.write(buf, 0, n);
            }
        }
        z.closeEntry();
    }

    /** Deletes the oldest backups so only the newest keep remain. Returns what was removed. */
    static List<File> prune(File dir, int keep) {
        File[] all = dir.listFiles((d, n) -> n.startsWith(PREFIX) && n.endsWith(".zip"));
        List<File> removed = new ArrayList<>();
        if (all == null || all.length <= keep) {
            return removed;
        }
        Arrays.sort(all, Comparator.comparing(File::getName)); // names sort by date
        for (int i = 0; i < all.length - keep; i++) {
            if (all[i].delete()) {
                removed.add(all[i]);
            }
        }
        return removed;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("liquidityguard.admin")) {
            sender.sendMessage("You don't have permission.");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("now")) {
            sender.sendMessage("Starting a backup. The server keeps running; you'll get a message when it's done.");
            run(sender);
        } else {
            sender.sendMessage(running ? "A backup is running right now." : lastResult);
            sender.sendMessage("Nightly at " + at + " (server time), keeping the newest " + keep + " in " + folder.getPath() + ". /lgbackup now to run one.");
        }
        return true;
    }
}
