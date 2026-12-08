#!/usr/bin/env python3
"""Summarize Liquidity SMP player stats for the website (runs on the host every 5 minutes).

Reads world/stats/<uuid>.json, world/advancements/<uuid>.json and usercache.json, writes a
compact JSON and copies it into the website container (/data/mysite/smp_stats.json).
No passwords, IPs or coordinates are included.

Update notes: plugins/LiquidityGuard/changelog.json is copied into the same JSON (as "changelog"), for the
website's "SMP updates" page. Only version, date, title and changes are copied.

Manual corrections: an optional JSON file (MC_STATS_ADJUST, default
/var/lib/liquidity/smp_stats_adjust.json) adds offsets to the website numbers only; the game's
own stats files are never changed. Keys are player names (any case) or UUIDs, e.g.
  {"Ayanakoji": {"player_kills": -15}, "salami": {"deaths": -30}}
Results never go below 0, and later kills/deaths keep counting on top of the offset.
Two optional lists add to the underlying per-block / per-mob counts, so blocks mined, ores, diamonds,
"most mined" and "most killed" all stay consistent with each other:
  {"Salami": {"playtime_min": 600, "mined": {"stone": 500, "diamond_ore": 20}, "killed": {"Zombie": 40}}}
"mined" uses 1.12 block ids without "minecraft." (stone, log, leaves, diamond_ore, ...);
"killed" uses 1.12 entity names (Zombie, Skeleton, Spider, ...). "killed" does not change mob_kills
on its own: add the same total to "mob_kills" if that number should rise too.
"""
import glob
import json
import os
import subprocess
import time

SRV = os.environ.get('MC_DIR', '/opt/minecraft/server')
OUT = os.environ.get('MC_STATS_OUT', '/var/lib/liquidity/smp_stats.json')
DRY = os.environ.get('MC_DRYRUN') == '1'
ADJUST = os.environ.get('MC_STATS_ADJUST', '/var/lib/liquidity/smp_stats_adjust.json')
CHANGELOG = os.environ.get('MC_CHANGELOG', os.path.join(SRV, 'plugins', 'LiquidityGuard', 'changelog.json'))

MOVE = ('walkOneCm', 'sprintOneCm', 'crouchOneCm', 'swimOneCm', 'flyOneCm', 'climbOneCm',
        'fallOneCm', 'diveOneCm', 'boatOneCm', 'horseOneCm', 'pigOneCm', 'minecartOneCm',
        'aviateOneCm', 'walkOnWaterOneCm', 'walkUnderWaterOneCm')
ORES = ('diamond_ore', 'emerald_ore', 'gold_ore', 'iron_ore', 'coal_ore', 'redstone_ore',
        'lit_redstone_ore', 'lapis_ore', 'quartz_ore')


def stat(d, key):
    v = d.get('stat.' + key, 0)
    return v if isinstance(v, int) else 0


def sum_prefix(d, prefix):
    out = {}
    for k, v in d.items():
        if k.startswith(prefix) and isinstance(v, int):
            out[k[len(prefix):]] = out.get(k[len(prefix):], 0) + v
    return out


def summarize(d):
    mined = sum_prefix(d, 'stat.mineBlock.')
    mined = {k.replace('minecraft.', ''): v for k, v in mined.items()}
    kills = sum_prefix(d, 'stat.killEntity.')
    killed_by = sum_prefix(d, 'stat.entityKilledBy.')
    crafted = sum_prefix(d, 'stat.craftItem.')
    used = sum_prefix(d, 'stat.useItem.')
    broken = sum_prefix(d, 'stat.breakItem.')
    top = lambda m, n=5: sorted(([k, v] for k, v in m.items()), key=lambda x: -x[1])[:n]
    ores = {o: mined.get(o, 0) for o in ORES if mined.get(o, 0)}
    if 'lit_redstone_ore' in ores:
        ores['redstone_ore'] = ores.get('redstone_ore', 0) + ores.pop('lit_redstone_ore')
    return {
        'playtime_min': stat(d, 'playOneMinute') // 1200,          # ticks -> minutes
        'deaths': stat(d, 'deaths'),
        'player_kills': stat(d, 'playerKills'),
        'mob_kills': stat(d, 'mobKills'),
        'damage_dealt_hearts': stat(d, 'damageDealt') // 20,       # stored as half-hearts x10
        'damage_taken_hearts': stat(d, 'damageTaken') // 20,
        'blocks_mined': sum(mined.values()),
        'items_crafted': sum(crafted.values()),
        'distance_m': sum(stat(d, m) for m in MOVE) // 100,
        'jumps': stat(d, 'jump'),
        'fish_caught': stat(d, 'fishCaught'),
        'animals_bred': stat(d, 'animalsBred'),
        'trades': stat(d, 'tradedWithVillager'),
        'enchants': stat(d, 'itemEnchanted') or stat(d, 'enchantItem'),
        'tools_broken': sum(broken.values()),
        'times_joined': stat(d, 'leaveGame'),
        'since_death_min': stat(d, 'timeSinceDeath') // 1200,
        'ores': ores,
        'top_mobs_killed': top(kills),
        'top_killed_by': top(killed_by, 3),
        'top_blocks_mined': top({k: v for k, v in mined.items() if k not in ORES}),
        'top_items_used': top(used, 3),
    }


def load_adjustments():
    try:
        raw = json.load(open(ADJUST))
    except FileNotFoundError:
        return {}
    except Exception as e:
        print('adjustments file ignored:', e)
        return {}
    return {str(k).lower(): v for k, v in raw.items() if isinstance(v, dict)}


def apply_raw_adjustments(d, uuid, name, adj):
    """Adds "mined"/"killed" offsets to the raw stat counts before they are summarized."""
    for key in (uuid.lower(), name.lower()):
        entry = adj.get(key, {})
        for field, prefix in (('mined', 'stat.mineBlock.minecraft.'), ('killed', 'stat.killEntity.')):
            extra = entry.get(field)
            if not isinstance(extra, dict):
                continue
            for k, delta in extra.items():
                if isinstance(delta, int) and not isinstance(delta, bool):
                    cur = d.get(prefix + str(k), 0)
                    d[prefix + str(k)] = max(0, (cur if isinstance(cur, int) else 0) + delta)


def apply_adjustments(p, uuid, adj):
    for key in (uuid.lower(), p['name'].lower()):
        for field, delta in adj.get(key, {}).items():
            if isinstance(p.get(field), int) and isinstance(delta, int):
                p[field] = max(0, p[field] + delta)


def load_changelog():
    try:
        raw = json.load(open(CHANGELOG, encoding='utf-8'))
    except FileNotFoundError:
        return []
    except Exception as e:
        print('changelog ignored:', e)
        return []
    out = []
    for e in raw.get('entries', []) if isinstance(raw, dict) else []:
        if not isinstance(e, dict) or not isinstance(e.get('version'), int):
            continue
        out.append({'version': e['version'], 'date': str(e.get('date', ''))[:20], 'title': str(e.get('title', ''))[:200],
                    'changes': [str(c)[:500] for c in e.get('changes', []) if isinstance(c, (str, int, float))][:60]})
    out.sort(key=lambda e: -e['version'])
    return out


def main():
    adj = load_adjustments()
    names = {}
    try:
        for e in json.load(open(os.path.join(SRV, 'usercache.json'))):
            names[e['uuid']] = e['name']
    except Exception:
        pass
    players = []
    for f in glob.glob(os.path.join(SRV, 'world', 'stats', '*.json')):
        u = os.path.basename(f)[:-5]
        try:
            d = json.load(open(f))
        except Exception:
            continue
        apply_raw_adjustments(d, u, names.get(u, u[:8]), adj)
        s = summarize(d)
        adv = 0
        try:
            a = json.load(open(os.path.join(SRV, 'world', 'advancements', u + '.json')))
            adv = sum(1 for k, v in a.items() if isinstance(v, dict) and v.get('done')
                      and not k.startswith('minecraft:recipes/'))
        except Exception:
            pass
        s['advancements'] = adv
        s['name'] = names.get(u, u[:8])
        apply_adjustments(s, u, adj)
        players.append(s)
    players.sort(key=lambda p: -p['playtime_min'])
    data = {'updated': int(time.time()), 'players': players, 'changelog': load_changelog()}
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT + '.tmp', 'w') as fh:
        json.dump(data, fh, separators=(',', ':'))
    os.replace(OUT + '.tmp', OUT)
    if not DRY:
        subprocess.run(['docker', 'cp', OUT, 'liquidity_web:/data/mysite/smp_stats.json'],
                       check=False, stdout=subprocess.DEVNULL)
    print('players:', len(players))


if __name__ == '__main__':
    main()
