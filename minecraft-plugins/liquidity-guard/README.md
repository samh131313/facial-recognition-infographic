# LiquidityGuard (Paper plugin, runs on Paper 26.3)

Protections for the Liquidity SMP. Needs AuthMe.
The code also compiles against the old 1.12.2 API (`build.sh`, used for the tests); the live 26.3 jar is
built against the Paper 26.3 libraries.

**Login inventory guard.** Until a player logs in with AuthMe, their inventory (including armor and
offhand) is empty, so someone joining under their name can't see it.
- Items are kept in memory and backed up to `plugins/LiquidityGuard/held/<uuid>.yml` *before* the inventory is cleared.
- They come back on login, on leaving the server (before the server saves the player), and when the plugin stops.
- After a restore the backup moves to `restored/`, so items can never be given twice. You can delete old files there.
- After a crash, the `held/` file is used on the next login.
- No packets are touched, so it's safe with ViaRewind and Eaglercraft (unlike AuthMe + ProtocolLib).

**Combat tag.** A player-vs-player hit (melee or projectile) that does damage puts both players in
combat for `combat.seconds` (10). Knockback-only hits (like Resistance V in the spawn obby) don't count. While in combat:
- The commands in `config.yml` (`/spawn`, `/home`, `/tpa`, `/tpr`, `/back`, `/warp`, …, plus `/logout` and `/suicide`) are refused, including `plugin:` forms.
- Any teleport started by a command is cancelled. That catches Essentials warmups that finish mid-fight.
- Ender pearls, portals, respawning and plugin teleports still work.

Combat ends on death or when the timer runs out. Permission `liquidityguard.combat.bypass` is off by default, even for ops.

**Relog state.** Logging out doesn't escape burning, drowning, a fall or a potion effect.
- Vanilla saves these, but AuthMe's login screen undoes them: it moves you to spawn, makes you immune and refills your air.
- So they're saved when a logged-in player leaves (`relog/<uuid>.yml`) and put back 5 ticks after their next login:
  - fire time,
  - air (only ever lowered),
  - fall distance (only if they're back in the air),
  - potion effects at their remaining time.
- Each save is used once.

**Spawn zone.** Inside the spawn obby (`spawn-zone` box in `config.yml`, the walls only, not the 15-block buffer):
- Hunger never goes down, and it isn't refilled for free. Eating still counts.
- Everyone can sprint. The client only allows sprinting above food 6, so a player below that is shown 7 while inside.
- Their real hunger is put back when they leave, log out or the plugin stops. Exhaustion is held at 0 inside.
- Player hits inside (`knockback-only-pvp`) are cancelled, and vanilla-style knockback, the hurt flash and the sound are applied by hand. That means no damage and no armor wear (Resistance V alone still wears armor). The half-second between hits is kept, and these hits don't start combat.
- All item durability loss is cancelled inside the inner obby (`no-durability-loss`, default true, including existing configs). Tools, weapons, armor, shields and elytra stay unchanged; the outer buffer and survival retain normal durability use.

**Safe /tpr.** Replaces EssentialsX's random teleport (`/tpr`, `/rtp`, `/wild` and their `e`/`essentials:` forms).
- Lands only in the overworld, 7,500–100,000 blocks from spawn. The distance is a plain random number in that range (near and far equally likely), in a random direction.
- Loads the 3x3 chunks around a spot before checking it, so trees have already generated there (no suffocating in a tree that grows in after you land).
- Always on a solid block with two free blocks above it. Treetops and ice count.
- Never in or on water, lava, cactus, magma, melting ice or cobwebs, and never inside the ground.
- Tries up to 12 spots, then says so instead of landing somewhere bad.
- Keeps a 5-second stand-still warmup and a 30-second cooldown, needs `essentials.tpr`, and the combat tag still blocks it.

**Nightly backup.** At `backup.time` (server clock, default 09:30 = 4:30 AM Eastern on a UTC server) it runs `save-off` and `save-all flush`, zips the worlds and every plugin's data folder (no jars) into `backups/smp-<date>_<time>.zip` on a background thread, then `save-on`. Keeps the newest `keep` (default 7). The server keeps running. `/lgbackup` shows the last result and `/lgbackup now` makes one right away (ops). Plugin databases are copied while in use, so restore the worlds from these; they're a safety net for plugin data, not a perfect snapshot.

**Changelog.** Update notes in `plugins/LiquidityGuard/changelog.json` (an example ships in the jar).
- The first time a returning player joins after a new `version`, the join becomes the disconnect screen
  showing the notes. There's no world behind it and AuthMe's timer hasn't started.
- They press "Back to server list" and join again normally. Once per version.
- Brand-new players skip it.
- The screen uses `highlights` (short lines); the website's SMP updates page shows the full `changes`.
- `/changelog` (aliases `/updates`, `/whatsnew`) shows the latest in chat. Ops can run `/changelog reload`.
- Who has seen what is in `changelog-seen.yml`, which stays on the server.

**Posting an update:**
1. Add a new entry at the top of `changelog.json`, with `version` one higher than the last.
2. Fill in `date`, `title`, 4–6 short `highlights` and the full `changes`. Server-wide changes only.
3. Restart the server, or run `/changelog reload`.

The website picks it up within 5 minutes.

**Dragon guard (1.12 bugs).**
- **Extra eggs:** every restart, 1.12 re-scans the End, and while a respawned dragon is alive it decides the dragon was never killed, so the next kill places another egg. The plugin remembers the dragon has been beaten (`dragon.yml`) and removes a *new* egg at the exit portal after a later kill. Eggs already there are left alone.
- **Duplicate dragons:** only the newest dragon is kept. Older copies are removed when another spawns, or when their chunk loads.
- Crystal respawns, gateways and the fight itself are vanilla.

**/ping.** `/ping` and `/ping <player>` show connection latency in ms for everyone, replacing EssentialsX's "Pong!".

**/coords (Paper 26.3).** Everyone can toggle block X/Y/Z and compass facing on the action bar.
It starts off, refreshes every 10 ticks (twice a second at 20 TPS), and is shown only after AuthMe login.
The preference is saved by UUID in `coords.yml` immediately on toggle and survives reconnects and restarts.
The previous preferences file is retained as `coords.yml.bak`; a failed save leaves the toggle unchanged.
Permission `liquidityguard.coords` defaults to true. `/getpos` is provided separately by EssentialsX.

**Old-version guard (`legacy-depth`, Paper 26.3).** Players joining with a pre-1.17 client through
ViaVersion (the website's 1.12 and 1.9.4 tabs) can't see blocks below y=0 or above y=255. Overworld only:
- Breaking a block at y<=0 is cancelled, with a message to use the 26.3 tab.
- Placing a block or emptying a bucket at y>=256 is cancelled the same way.
- If they still end up below y=0 (caves cross it), they're moved back to their last safe spot
  (on the ground, y>=1), or on top of the highest block there. Fall damage is reset. Only after AuthMe login.
- Once per server run, after login, they get a short tip about what their version can't show.
- Needs ViaVersion to tell the version (soft dependency); without it everyone counts as modern.
  `legacy-depth.enabled` (default true).

**/link (1.8.9).** On your main account (logged in) `/link` gives a 10-minute one-use code; on another client's name `/link CODE` links it, and the proxy plugin (`../liquidity-link-velocity`) then logs that name in as the main account (offline UUID), so AuthMe still asks for the main password. `/unlink` removes your links. Needs `/link` in AuthMe allowCommands. Names starting with `.` are only allowed for Floodgate (Bedrock) UUIDs.

**/ec (1.8.9).** Opens your own ender chest, only inside the spawn obby box (spawn-zone min/max, bottom to top); it closes when you step out. Vanilla spawn protection is unchanged.

**/trade menu (1.8.9).** `/trade accept` opens a chest menu for both players. Click items in your own
inventory to offer them (left = whole stack, right = one more); click your offer on the left to take it back;
click Confirm. The menu only shows copies marked "Trade preview": every click and drag in it is cancelled (LOWEST
and HIGHEST), clicks run next tick through the same checked swap as the chat commands, the menus close before
inventories are rewritten, closing the menu cancels the trade, and any marked copy found in a real inventory is
deleted on close/join. Up to 20 offers per side. The chat commands below still work.

**/trade (1.8.8).** The underlying swap:
- `/trade <player>` (within 10 blocks), they `/trade accept` (or `deny`; requests last 60s). Asking back accepts.
- Each holds an item and `/trade add [amount]`. The item stays in their own inventory. `/trade remove` clears your offer.
- Both `/trade confirm`. Any change resets both confirms, and confirming is refused for 3s after a change.
- On the second confirm the server re-checks every offered slot (same item, same meta, enough of it) and both
  players' free space, then rewrites both inventories in the same tick. Any mismatch cancels; nothing moves.
- Ends on quit, death, a teleport over 2 blocks, game-mode change, moving >10 blocks apart, or after 2 minutes.
- Only logged-in survival/adventure players out of combat. The two traders can't damage each other while it's open.
- Finished trades are appended to `plugins/LiquidityGuard/trades.log` (UTC). Permission `liquidityguard.trade`, default true.

Upgrading doesn't rewrite an existing `config.yml`. Delete it (after a backup) to get the new defaults.

## Build and test

`./build.sh` downloads the API jars into `lib/`, compiles `LiquidityGuard.jar` (Java 8), runs
`GuardTest` and prints the jar's sha256. The tests are plain JVM (fake players over the real
Bukkit/AuthMe event classes): 298 checks (1.8.9), including a 3,000-trade random dupe test and the menu paths.
/trade was also tested in game on the private test server with two bot players (1.8.8 chat: 12/12; 1.8.9 menu incl. grab/shift/number-key/drop/double-click attempts: 12/12). New versions are also booted on the private
test server before going live.

## Install / remove

- **Install:** copy `LiquidityGuard.jar` into `plugins/` and restart. On the live 26.3 server the jar is
  named `LiquidityGuard-26.3-test.jar`; replace that file. Never restart without the owner's OK.
- **Settings:** in `plugins/LiquidityGuard/config.yml`, then restart.
- **Remove:** stop the server, delete the jar, start it. Check `held/` is empty first. Any file there is
  an inventory waiting to be given back; that happens automatically when the player logs in.
