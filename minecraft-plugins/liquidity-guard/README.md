# LiquidityGuard (Paper 1.12.2 plugin)

Two protections for the Liquidity SMP. Needs AuthMe.

**Login inventory guard.** Until a player logs in with AuthMe, their inventory (including armor and
offhand) is empty, so someone joining under their name can't see it.
- Items are kept in memory and backed up to `plugins/LiquidityGuard/held/<uuid>.yml` *before* the inventory is cleared.
- They come back on login, on leaving the server (before the server saves the player), and when the plugin stops.
- After a restore the backup moves to `restored/`, so items can never be given twice. You can delete old files there.
- After a crash, the `held/` file is used on the next login.
- No packets are touched, so it's safe with ViaRewind and Eaglercraft (unlike AuthMe + ProtocolLib).

**Combat tag.** A player-vs-player hit (melee or projectile) puts both players in combat for
`combat.seconds` (15). While in combat:
- The commands in `config.yml` (`/spawn`, `/home`, `/tpa`, `/tpr`, `/back`, `/warp`, …) are refused, including `plugin:` forms.
- Any teleport started by a command is cancelled. That catches Essentials warmups that finish mid-fight.
- Ender pearls, portals, respawning and plugin teleports still work.

Combat ends on death or when the timer runs out. Permission `liquidityguard.combat.bypass` is off by default, even for ops.

## Build and test

`./build.sh` downloads the API jars into `lib/`, compiles `LiquidityGuard.jar` (Java 8), runs
`GuardTest` and prints the jar's sha256. The tests are plain JVM (fake players over the real
Bukkit/AuthMe event classes): 34 checks. They haven't been run on a live server.

## Install / remove

- **Install:** copy `LiquidityGuard.jar` into `plugins/` and restart.
- **Settings:** in `plugins/LiquidityGuard/config.yml`, then restart.
- **Remove:** stop the server, delete the jar, start it. Check `held/` is empty first. Any file there is
  an inventory waiting to be given back; that happens automatically when the player logs in.
