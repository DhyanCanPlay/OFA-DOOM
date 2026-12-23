# Changelog

Version history of the DrDoom watcher plugin (One For All SMP, Paper 26.4.1).
Versions v0.2.0–v0.6.0 were built and deployed live before being pushed here,
so they land in one commit with this changelog instead of separate commits.

## v0.6.0 — 23 Dec 2026
- Visit log: every Doom appearance is recorded in `plugins/DrDoom/doom-log.yml`
  (time Europe/London, player, manual/auto, outcome seen/attacked).
- Daily cap: auto-spawn visits max 2 per player per day (Europe/London date).
  Manual `/drdoom spawn` is exempt but still logged.
- New `/drdoom log` command (admin-only): total visits, players visited,
  today's per-player auto/manual counts, all-time counts.

## v0.5.3 — 23 Dec 2026
- Retreat first, attack ~1s into the retreat from inside the smoke.
- Green lightning knockback ~5 blocks.
- Smoke is now an irregular scattered cloud (~20x20, ~3 high, ragged
  edges, grey wisps) instead of a box.

## v0.5.2 — 23 Dec 2026
- Fixed attack crash (`Direct entity must be set if causing entity is set`).
- Attack on every departure (seen, timeout, too-far); only manual despawn
  has no attack. One attack per watcher.

## v0.5.1 — 23 Dec 2026
- Real normal Minecraft cape (green Migrator cape) via profile textures,
  banner cape removed.
- Attack beam/sound in every gamemode, 1 heart damage in survival/adventure.
- Smoke area 20x20 dense.

## v0.5.0 — 23 Dec 2026
- Doom cannot fly: retreats backwards 20 blocks behind a green smoke wall.
- Watch distance 30 -> 15 blocks.
- Cave spawns too, not only above ground.
- Green lightning magic attack from his hand, 1 heart damage.
- Cape added (banner version, replaced in v0.5.1).

## v0.4.0 — 21 Dec 2026
- Herobrine-style: spawns in peripheral vision (45-70 degrees), half
  peeking from behind a tree/object, stands still staring.
- Seen: holds stare ~1.5s, then hides behind cover, green smoke fly-away.
- 2+ viewers looking at once: immediate smoke fly.
- Rare auto-spawn (8% roll, day halved, night doubled, 10-min cooldown).

## v0.3.1 — 21 Dec 2026
- Ground fix: no sinking into slopes, anchored position, feet on surface.

## v0.3.0 — 21 Dec 2026
- Player-type mannequin with the real Dr Doom skin (zombie look removed).
- Spawns behind tree/object peeking out; open ground only if no cover.

## v0.2.0 — 21 Dec 2026
- Seen-leaving chat line to viewers only:
  `<Dr Doom> Hell answers to me! For I am DOOM!`

## v0.1.0 — 21 Dec 2026
- First version: watches from ~30 blocks, hides behind cover when looked
  at, green smoke fly despawn. No attack.
