# Changelog

Version history of the DrDoom watcher plugin (One For All SMP, Paper 26.4.1).
Versions v0.2.0–v0.6.0 were built and deployed live before being pushed here,
so they land in one commit with this changelog instead of separate commits.

## v1.2.2 — 26 Dec 2026
- Wanda player-count adapt: solo 1 target, duo 2, jhund (3+) me
  aam taur pr 2 aur rarely (25%) 3 ek sath target (slam/snare/
  debris/bolts/orbital). Zyada bande = cooldown/recover tez
  (3 pr 0.85x, 4+ pr 0.75x), solo halka slow (1.15x).
- Dialogue: Wanda mare to Doom bolega "No one kills my witch."
  (Latveria/normal death pr bhi, Nether revive scene me bhi
  "Scarlet Witch, wake up..." se pehle).
- Code only, server pr deploy nai kiya.

## v1.2.1 — 26 Dec 2026
- Bed TP bug fix: player bed/respawn/home TP ho jaye to Wanda aur
  guards uske peeche bed pr teleport nai karenge (catch-up teleport
  hata, respawn/teleport pr target forget, rift/repulse door target
  pr dash nai).
- Wanda multi-target: saare nearby fighters track, threat (kisne
  kitna mara) + closeness se primary target, rotation switch;
  slam/snare 2 logo pr, debris/bolts/orbital alag alag target pr;
  movement team ke centre ke aas-paas orbit, retreat sabse paas
  wale se, face nearest threat ko.
- Dodge team ke hisaab se: arrow reaction cap 2/min per shooter
  (pehle total 2/min tha), melee hit pr kabhi sidestep dodge.
- Code only, server pr deploy nai kiya (Dhyan ka order).

## v1.1.1 — 25 Dec 2026
- Chunk unload pr gayab hue animation bones chunk wapas load hote hi
  auto-rebuild; spawn chunk load karke hota hai; pack zip sha1 stable.

## v1.1.0 — 25 Dec 2026
- Apna resource-pack animation system plugin ke andar: Doom + Wanda
  custom 3D models (13-bone Blockbench-style, models/*.bbmodel),
  keyframe animations (Doom idle/walk/cast/slash/slam/revive/spawn/
  death, Wanda idle/walk/cast/chaos/grab/rift/hex/spawn/death),
  crossfade, ItemDisplay bones, pack jar se auto-generate
  (plugins/DrDoom/drdoom-resourcepack.zip).
- /doomanim demo|spawn|play|clear|status|pack.
- animations.enabled=true pr Wanda boss + Latveria Doom pr model
  auto-attach, moves ke hisaab se clips; heal disguise me model hat
  jata hai. Default off: pehle pack players tak pahunchao.
- Assets regenerate: python3 anim/gen_anim_assets.py (textures PNG
  wahi banata hai, repo me binary nai rakha).

## v1.0.7 — 25 Dec 2026
- Latveria escalation me ab halki guard-Wanda nai aati: prime Wanda
  aati hai, wahi Nether wala full boss (500 HP, saare 8 moves,
  bossbar, Ward music, phase 2).
- Wanda aate hi saari witches despawn (pehle se tha, verify kiya);
  prime Wanda active rehte Doom heal-phase witches bhi summon nai
  karega. Wanda ke sath koi witch nai.
- /latveria primetest console verify command; /latveria status me
  primeWanda active/HP dikhta hai.

## v1.0.6 — 25 Dec 2026
- Doom aur Wanda se leather armour hataya; dono sirf skin pr hain.
  Wanda ko comic Scarlet Witch skin (red headpiece, red-black costume, slim model).
  Witches purple dyed leather me hi hain.
- Wanda boss HP 900 se 500.

## v1.0.5 — 25 Dec 2026
- Wanda boss music ab positional hai: gaana Wanda ki location se bajta hai
  aur uske sath move karta hai, paas tez, door halka, 64 blocks ke bahar
  band (config wanda.music.range-blocks).

## v1.0.4 — 25 Dec 2026
- Wanda boss music Pigstep se Ward disc (ominous/dark vanilla disc, 4:11 loop).

## v1.0.3 — 25 Dec 2026
- Named death messages: kills by Wanda, Dr Doom or a Latverian Witch now read
  "<player> was killed by Wanda/Dr Doom/Latverian Witch" instead of vanilla
  "was killed by magic" (covers magic hits, slam fall damage, Hex wither and
  knockback falls within 10s of the hit).

## v1.0.2 — 25 Dec 2026
- Wanda boss moveset shuffle-bag rotation: all 8 moves cycle once before any repeat, no more telekinesis-slam spam; repulse dashes in from range, chaos orbit range shifts every few seconds, shorter recover gap.
- Boss fight music: Pigstep theme for players within 48 blocks, loops, stops on death/kill/leaving range, faster pitch in phase 2 (config wanda.music).

## v1.0.1 — 25 Dec 2026
- Latveria witches/Wanda fly with per-tick smooth orbit movement; Doom stays grounded.
- Wanda arrival despawns existing witches; Doom prahar starts at 2 minutes.
- Wanda knockback/counter cadence reduced so players can melee her.
- Castle-area guards no longer snap to the roof, expire mid-fight, or vanish on chunk unload; far guards catch up.
- Wanda boss always flies and can dodge/react to at most 2 arrows per minute.

## v1.0.0 — 25 Dec 2026
- Watcher, Latveria guard, Wanda boss, End dragon event and Nether revive scene in one DrDoom plugin.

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
