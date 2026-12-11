package net.liquidity.guard;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Account links: "alias" names (a Java or other client that can't change its name) that log in as a "target"
 * account. The proxy plugin reads the saved file and swaps the alias's profile for the target's at login, so the
 * backend and AuthMe only ever see the target (and still ask for the target's password).
 *
 * File format, one per line: {@code alias-lowercase=TargetName}. Pure logic, no Bukkit, for tests.
 */
final class LinkBook {

    static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    static final long CODE_MS = 10 * 60 * 1000L;
    static final int MAX_FAILS = 5;
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    static final class Result {
        final boolean ok; final boolean kick; final String message; final String target;
        Result(boolean ok, boolean kick, String message, String target) { this.ok = ok; this.kick = kick; this.message = message; this.target = target; }
    }

    private static final class Pending { final String target; final long expires; Pending(String t, long e) { target = t; expires = e; } }

    private final Map<String, String> links = new TreeMap<>();
    private final Map<String, Pending> codes = new HashMap<>();
    private final Map<String, Integer> fails = new HashMap<>();

    /** New one-time code for the (logged-in) target. Replaces any earlier code of theirs. */
    String newCode(String target, long now, Random random) {
        for (Iterator<Pending> it = codes.values().iterator(); it.hasNext(); ) {
            Pending p = it.next();
            if (p.target.equalsIgnoreCase(target) || p.expires <= now) it.remove();
        }
        String code;
        do {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 6; i++) b.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            code = b.toString();
        } while (codes.containsKey(code));
        codes.put(code, new Pending(target, now + CODE_MS));
        return code;
    }

    /** Redeem a code from the alias account. aliasRegistered: the alias name has its own AuthMe account. */
    Result redeem(String alias, String rawCode, boolean aliasRegistered, long now) {
        String a = alias.toLowerCase(Locale.ROOT);
        if (!NAME.matcher(alias).matches()) return new Result(false, false, "This name can't be linked.", null);
        Pending p = rawCode == null ? null : codes.get(rawCode.trim().toUpperCase(Locale.ROOT));
        if (p == null || p.expires <= now) {
            int n = fails.merge(a, 1, Integer::sum);
            if (n >= MAX_FAILS) { fails.remove(a); return new Result(false, true, "Too many wrong link codes.", null); }
            return new Result(false, false, "That code is wrong or expired. Get a new one with /link on your main account.", null);
        }
        if (p.target.equalsIgnoreCase(alias))
            return new Result(false, false, "That code is for this account. Join from your OTHER account and type it there.", null);
        if (aliasRegistered)
            return new Result(false, false, "This name already has its own account here, so it can't be linked. Ask an admin.", null);
        for (String t : links.values())
            if (t.equalsIgnoreCase(alias)) return new Result(false, false, "Other accounts are linked to this name, so it can't be linked.", null);
        if (links.containsKey(p.target.toLowerCase(Locale.ROOT)))
            return new Result(false, false, "That account is itself linked to another one.", null);
        codes.values().remove(p);
        fails.remove(a);
        links.put(a, p.target);
        return new Result(true, true, "Linked! Rejoin and you'll play as " + p.target + ". Log in with " + p.target + "'s password.", p.target);
    }

    /** Removes every alias pointing at target. Returns the removed aliases. */
    List<String> unlink(String target) {
        List<String> gone = new ArrayList<>();
        for (Iterator<Map.Entry<String, String>> it = links.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, String> e = it.next();
            if (e.getValue().equalsIgnoreCase(target)) { gone.add(e.getKey()); it.remove(); }
        }
        return gone;
    }

    List<String> aliasesOf(String target) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : links.entrySet()) if (e.getValue().equalsIgnoreCase(target)) out.add(e.getKey());
        return out;
    }

    void remove(String alias) { links.remove(alias.toLowerCase(Locale.ROOT)); }

    String target(String alias) { return links.get(alias.toLowerCase(Locale.ROOT)); }

    void load(File f) throws IOException {
        links.clear();
        if (!f.isFile()) return;
        for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String alias = line.substring(0, eq).trim(), target = line.substring(eq + 1).trim();
            if (NAME.matcher(alias).matches() && NAME.matcher(target).matches()) links.put(alias.toLowerCase(Locale.ROOT), target);
        }
    }

    void save(File f) throws IOException {
        StringBuilder b = new StringBuilder("# Liquidity account links (alias=Target). Written by LiquidityGuard, read by the proxy.\n");
        for (Map.Entry<String, String> e : links.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
