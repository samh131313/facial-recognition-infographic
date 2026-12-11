package net.liquidity.guard;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.List;
import java.util.function.Predicate;

/**
 * /link (on your main, logged-in account) gives a code; /link CODE on your other account (Java launcher, etc.)
 * links that name to your main one. /unlink removes your links. The proxy does the actual swap at login.
 * /link must be in AuthMe's allowCommands so a brand-new, unregistered alias can redeem a code.
 */
final class AccountLink implements CommandExecutor {

    private final Plugin plugin;
    private final File file;
    private final Predicate<Player> loggedIn;
    private final Predicate<String> registered;
    private final LinkBook book = new LinkBook();
    private final SecureRandom random = new SecureRandom();

    AccountLink(Plugin plugin, File file, Predicate<Player> loggedIn, Predicate<String> registered) {
        this.plugin = plugin;
        this.file = file;
        this.loggedIn = loggedIn;
        this.registered = registered;
        try { book.load(file); } catch (IOException e) { plugin.getLogger().warning("Couldn't read " + file + ": " + e); }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) { sender.sendMessage("Players only."); return true; }
        Player p = (Player) sender;
        if (cmd.getName().equalsIgnoreCase("unlink")) {
            if (!loggedIn.test(p)) { p.sendMessage(ChatColor.RED + "Log in first."); return true; }
            List<String> gone = book.unlink(p.getName());
            if (gone.isEmpty()) { p.sendMessage(ChatColor.YELLOW + "No other accounts are linked to you."); return true; }
            if (save()) p.sendMessage(ChatColor.GREEN + "Unlinked: " + String.join(", ", gone) + ". They'll join as themselves again.");
            plugin.getLogger().info(p.getName() + " unlinked " + gone);
            return true;
        }
        if (args.length == 0) {
            if (!loggedIn.test(p)) { p.sendMessage(ChatColor.RED + "Log in first, then type /link to get a code."); return true; }
            String code = book.newCode(p.getName(), System.currentTimeMillis(), random);
            p.sendMessage(ChatColor.GOLD + "Your link code: " + ChatColor.WHITE + ChatColor.BOLD + code + ChatColor.GOLD + " (10 minutes, one use).");
            p.sendMessage(ChatColor.GRAY + "Join from your other account (Java launcher, etc.) and type " + ChatColor.WHITE + "/link " + code
                    + ChatColor.GRAY + ". It will then load as " + p.getName() + " and use your password. Never share this code.");
            List<String> now = book.aliasesOf(p.getName());
            if (!now.isEmpty()) p.sendMessage(ChatColor.GRAY + "Already linked: " + String.join(", ", now) + " (/unlink to remove).");
            return true;
        }
        boolean wasRegistered = registered.test(p.getName());
        LinkBook.Result r = book.redeem(p.getName(), args[0], wasRegistered, System.currentTimeMillis());
        if (r.ok && !save()) { book.remove(p.getName()); p.sendMessage(ChatColor.RED + "Couldn't save the link. Tell an admin."); return true; }
        if (r.ok) plugin.getLogger().info(p.getName() + " is now linked to " + r.target);
        if (r.kick) p.kickPlayer((r.ok ? ChatColor.GREEN : ChatColor.RED) + r.message);
        else p.sendMessage(ChatColor.RED + r.message);
        return true;
    }

    private boolean save() {
        try { book.save(file); return true; }
        catch (IOException e) { plugin.getLogger().warning("Couldn't save links: " + e); return false; }
    }
}
