# DrDoom

Dr Doom watcher plugin for the **One For All SMP** (Paper 26.4.1, Java 25).

Phase 1 only: Doom is not a boss yet. He just watches.

## Behaviour

- Doom appears about **30 blocks** from a player, on open ground where he can
  see the player, and stands still staring at them.
- He is a **real entity, visible to every nearby player** — not a per-player
  fake. Sabko dikhega.
- If his target looks straight at him (within a 12° cone, clear line of
  sight, for a fraction of a second), he **runs behind the nearest tree or
  object** so the player loses line of sight.
- Once behind cover he bursts into **green smoke, flies up and away, and
  despawns** mid-air, leaving a green smoke trail.
- If **two or more players look at him at the same time** (sabko dikh gaya),
  he skips hiding and does the green smoke fly immediately.
- Walking too close to him, hitting him, running far away, or waiting out
  his watch time also makes him leave. He never attacks in this phase and
  cannot be hurt.
- Automatic appearances roll every 30 seconds per eligible player
  (20% chance, 2-minute join grace, 5-minute per-player cooldown,
  max 3 watchers server-wide). Everything is tunable in `config.yml`.

## Commands (admin / OP only)

| Command | What it does |
| --- | --- |
| `/drdoom spawn [player]` | Make Doom start watching you / a player now |
| `/drdoom despawn [player\|all]` | Make Doom vanish |
| `/drdoom status` | List active watchers, state and distance |
| `/drdoom reload` | Reload `config.yml` |

Permission: `drdoom.admin` (default: OP).

Note: on the live server CommandBlocker runs in whitelist mode, so
`/drdoom` will need adding there for non-OP staff when this is deployed.
It is **not deployed yet** — this repo is build-and-test first.

## Appearance

Currently a zombie in an iron helmet (metal mask) with dark-green leather
cloak colours and a hidden gold `Dr Doom` nameplate. The real Dr Doom skin
phase comes later with the boss fight.

## Build

```bash
mvn package
# -> target/drdoom-0.1.0.jar
```

Requires Java 25 and Paper API `26.4.1.build.75-alpha` (provided scope).

## Config highlights

See `src/main/resources/config.yml` — watch distance, look angle,
hide search radius, green smoke fly speed/duration, viewer count that
triggers the immediate fly, cooldowns, night-only, overworld-only.
