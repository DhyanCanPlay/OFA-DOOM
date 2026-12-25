# DrDoom

Dr Doom watcher plugin for the **One For All SMP** (Paper 26.4.1, Java 25).
Live on the main server since 22 Dec 2026. See [CHANGELOG.md](CHANGELOG.md)
for the full version history (v0.1.0 – v1.1.1).

## Behaviour (v0.6.0)

- Doom appears **~15 blocks** from a player, half peeking from behind a
  tree or object Herobrine-style, and stands still staring at them.
  He can also spawn **in caves**, not only above ground.
- He is a **real entity, visible to every nearby player** — not a per-player
  fake. Sabko dikhega.
- Player-type mannequin with the real **Dr Doom skin** and a normal
  **green Migrator cape**.
- When spotted (or on timeout / walking too far), he **retreats backwards
  into a ~20x20 green smoke cloud** — Doom does not fly — and from inside
  the smoke strikes with **green lightning: 1 heart damage + ~5 block
  knockback**, then disappears. Only a manual despawn has no attack.
- Seen-leaving chat line to viewers only:
  `<Dr Doom> Hell answers to me! For I am DOOM!`
- Automatic appearances roll every 30 seconds per eligible player
  (8% base chance, halved in daylight, doubled at night, 10-minute
  per-player cooldown, max 3 watchers server-wide), with a **daily cap of
  2 auto visits per player** (Europe/London date). Manual spawns are exempt.
- Every visit is recorded in `plugins/DrDoom/doom-log.yml`.

## Commands (admin only)

| Command | What it does |
| --- | --- |
| `/drdoom spawn [player]` | Make Doom start watching you / a player now (manual, cap-exempt) |
| `/drdoom despawn [player\|all]` | Make Doom vanish (no attack) |
| `/drdoom status` | List active watchers, state and distance |
| `/drdoom log` | Visit counts: total, players visited, today per player |
| `/drdoom reload` | Reload `config.yml` |

Permission: `drdoom.admin` (default: OP; on One For All the LuckPerms
admin group has it, and `/drdoom` is deliberately not in the CommandBlocker
whitelist, so members cannot use it).

## Build

```bash
mvn package
# -> target/drdoom-0.6.0.jar
```

Requires Java 25 and Paper API `26.4.1.build.75-alpha` (provided scope).

## Config highlights

See `src/main/resources/config.yml` — watch distance, retreat distance,
smoke size, magic attack damage/knockback/delay, daily auto cap,
cooldowns, night/overworld options, skin/cape textures.

## Animated models (v1.1.0+)

Resource-pack wala apna animation system isi plugin me hai: Doom aur
Wanda ke custom 3D models (13 bones, Blockbench projects in `models/`),
keyframe animations with crossfade, har bone ek ItemDisplay.
Pack enable pr `plugins/DrDoom/drdoom-resourcepack.zip` me generate
hota hai; players ko pack chahiye warna bones paper dikhenge.

- `/doomanim demo` — Doom + Wanda side by side, animations cycle
- `/doomanim play <doom|wanda|all> <anim>` — clip chalao
- `/doomanim status` — instances, bones, pack sha1
- `animations.enabled: true` — boss pr model auto-attach (pehle pack
  host karke `animations.pack-url` set karo, `/doomanim pack` se bhejo)
- Assets dobara banane ke liye: `python3 anim/gen_anim_assets.py`
