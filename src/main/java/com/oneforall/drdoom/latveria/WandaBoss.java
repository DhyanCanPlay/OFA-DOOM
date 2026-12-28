package com.oneforall.drdoom.latveria;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.SoundStop;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import com.oneforall.drdoom.DeathAttribution;
import com.oneforall.drdoom.anim.ScarletPalette;
import com.oneforall.drdoom.anim.WandaRig;
import com.oneforall.drdoom.anim.WandaVfx;

/**
 * Wanda (Scarlet Witch) AI boss. FSM brain, distance moveset,
 * anti-bow defense, phase 2 hover + Hex dome. HP 800 default
 * (4 logo ki team ko ~10 minute), attacks heavy.
 */
public final class WandaBoss {
    enum State { IDLE, CHASING, TELEGRAPHING, EXECUTING, REACTING_DEFENSE, RECOVERING }
    enum Move { REPULSE, SLAM, DEBRIS, SNARE, WAVE, BOLTS, RIFT, ORBITAL, HEX }

    private final LatveriaModule plugin;
    private final NamespacedKey bossKey;
    private final Random random = new Random();
    private Mannequin boss;
    private BossBar bar;
    private State state = State.IDLE;
    private Player target;
    // Multi-target: saare nearby fighters list me, primary target
    // threat (kisne kitna mara) + closeness se banta hai aur rotate
    // bhi hota hai — ek hi bande pr atki nai rahegi.
    private final List<Player> targets = new ArrayList<>();
    private final Map<UUID, Double> threat = new HashMap<>();
    private final Map<UUID, Deque<Long>> antiBowByShooter = new HashMap<>();
    private long nextMeleeDodgeAt;
    private Move pendingMove;
    private long stateUntil;
    private long nextTargetPick;
    private long nextHex;
    private long antiBowReadyAt;
    private final Deque<Long> antiBowReactions = new ArrayDeque<>();
    private long dodgeUntil;
    private Vector dodgeVector = new Vector();
    private boolean phase2;
    private boolean dead;
    private final Map<Move, Long> cooldowns = new HashMap<>();
    // Shuffle-bag: saare 8 moves ek-ek baar ghumenge, bag khali hone
    // tak koi move repeat nai hoga. Chaos bhi, variety pakki bhi.
    private final Deque<Move> moveBag = new ArrayDeque<>();
    private Move lastMove;
    private double desiredRange = 6.5;
    private long nextRangeShift;
    private final Set<UUID> musicViewers = new HashSet<>();
    private long nextMusicAt;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final List<Entity> props = new ArrayList<>();
    private final Set<UUID> barViewers = new HashSet<>();
    private final List<Bolt> bolts = new ArrayList<>();

    private static final class Bolt {
        Location pos; Vector vel; double dmg; ItemDisplay visual; int age;
        Bolt(Location p, Vector v, double d, ItemDisplay vis) { pos = p; vel = v; dmg = d; visual = vis; }
        void removeVisual() { if (visual != null && visual.isValid()) visual.remove(); }
    }

    private WandaRig rig() { return plugin.host().anim().wandaRig(boss); }
    private WandaVfx vfx() { return plugin.host().anim().wandaVfx(); }

    public WandaBoss(LatveriaModule plugin) {
        this.plugin = plugin;
        this.bossKey = new NamespacedKey(plugin.host(), "wanda_boss");
    }

    public boolean active() { return boss != null && boss.isValid() && !boss.isDead(); }
    public Mannequin entity() { return boss; }
    public int antiBowUsedLastMinute() {
        long now = System.currentTimeMillis();
        while (!antiBowReactions.isEmpty()
                && now - antiBowReactions.peekFirst() >= 60000L) {
            antiBowReactions.removeFirst();
        }
        return antiBowReactions.size();
    }
    public boolean isBoss(Entity e) {
        return e != null && e.getPersistentDataContainer()
                .has(bossKey, PersistentDataType.BYTE);
    }

    /** Player bed/respawn/door TP ho gaya: use bhool jao, peeche mat jao. */
    public void forget(Player p) {
        targets.removeIf(t -> t.getUniqueId().equals(p.getUniqueId()));
        threat.remove(p.getUniqueId());
        if (target != null && target.getUniqueId().equals(p.getUniqueId())) {
            target = targets.isEmpty() ? null : targets.get(0);
        }
    }

    /** Kisne mara, utna threat; paas se melee hit pr kabhi sidestep dodge. */
    public void onDamagedBy(Player attacker, double damage) {
        if (!active() || attacker == null) return;
        threat.merge(attacker.getUniqueId(), damage, Double::sum);
        if (!targets.contains(attacker)
                && attacker.getWorld() == boss.getWorld()
                && attacker.getLocation().distance(boss.getLocation()) <= 40) {
            targets.add(attacker);
        }
        long now = System.currentTimeMillis();
        if (now >= nextMeleeDodgeAt
                && attacker.getLocation().distance(boss.getLocation()) <= 4.5
                && random.nextDouble() < 0.45) {
            nextMeleeDodgeAt = now + 2500;
            Vector away = boss.getLocation().toVector()
                    .subtract(attacker.getLocation().toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = new Vector(1, 0, 0);
            Vector side = away.clone().normalize()
                    .crossProduct(new Vector(0, 1, 0));
            if (random.nextBoolean()) side.multiply(-1);
            dodgeVector = away.normalize().multiply(0.6)
                    .add(side.multiply(0.8)).normalize();
            dodgeUntil = now + 300L;
            vfx().spawnMistBurst(boss.getLocation(), 4, 1.1f);
            burst(boss.getLocation().add(0, 1, 0), 25, 1.8f);
        }
    }

    public void spawn(Location at) {
        kill(false);
        World world = at.getWorld();
        at.getChunk().setForceLoaded(true);
        Location safeAt = SafeMove.liftToClear(at);
        boss = (Mannequin) world.spawnEntity(safeAt != null ? safeAt : at, EntityType.MANNEQUIN);
        boss.setAI(false);
        boss.setGravity(false); // Wanda hamesha udti hai, phase 1 me bhi.
        boss.setSilent(true);
        boss.setCollidable(false);
        boss.setCanPickupItems(false);
        boss.setPersistent(true);
        boss.setRemoveWhenFarAway(false);
        boss.setDescription(Component.empty());
        boss.getPersistentDataContainer().set(bossKey, PersistentDataType.BYTE, (byte) 1);
        double hp = plugin.getConfig().getDouble("wanda.max-health", 800);
        var maxHp = boss.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null) maxHp.setBaseValue(hp);
        var kb = boss.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kb != null) kb.setBaseValue(1.0);
        boss.setHealth(hp);
        boss.customName(Component.text("Wanda Maximoff", NamedTextColor.RED, TextDecoration.BOLD));
        boss.setCustomNameVisible(true);
        plugin.applyBossLook(boss, "wanda");
        bar = BossBar.bossBar(Component.text("Wanda Maximoff", NamedTextColor.RED, TextDecoration.BOLD),
                1f, BossBar.Color.RED, BossBar.Overlay.NOTCHED_20);
        state = State.CHASING;
        phase2 = false;
        dead = false;
        nextHex = System.currentTimeMillis() + 30000;
        antiBowReadyAt = 0;
        antiBowReactions.clear();
        dodgeUntil = 0;
        cooldowns.clear();
        moveBag.clear();
        lastMove = null;
        desiredRange = 6.5;
        nextRangeShift = System.currentTimeMillis() + 4000;
        stopMusicAll();
        nextMusicAt = 0;
        burst(at.clone().add(0, 1, 0), 120, 2.6f);
        world.playSound(at, Sound.ENTITY_WITHER_SPAWN, 0.7f, 0.8f);
        sayNearby("I'll meet you in hell.");
        plugin.host().anim().attach(boss, "wanda");
        vfx().spawnShockwave(boss.getLocation(), 4.5f, 16);
        vfx().spawnMistBurst(boss.getLocation(), 6, 1.6f);
        plugin.getLogger().info("Wanda boss spawned HP=" + hp + " at "
                + at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ());
    }

    public void kill(boolean announce) {
        plugin.host().anim().detach(boss);
        if (boss != null && boss.isValid()) {
            if (announce) sayNearby("I'll meet you in hell.");
            boss.remove();
        }
        cleanup();
    }

    /** Death cleanup: props, bolts, tasks, bossbar sab saaf. */
    public void cleanup() {
        stopMusicAll();
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        props.forEach(e -> { if (e.isValid()) e.remove(); });
        props.clear();
        bolts.forEach(Bolt::removeVisual);
        bolts.clear();
        if (bar != null) {
            for (UUID id : barViewers) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) p.hideBossBar(bar);
            }
            barViewers.clear();
            bar = null;
        }
        if (boss != null) boss.getLocation().getChunk().setForceLoaded(false);
        boss = null;
        target = null;
        targets.clear();
        threat.clear();
        antiBowByShooter.clear();
        state = State.IDLE;
    }

    public void onDeath() {
        if (dead) return;
        dead = true;
        sayNearby("I'll meet you in hell.");
        if (boss != null) {
            plugin.host().anim().playWandaDeath(boss);
            burst(boss.getLocation().add(0, 1, 0), 140, 2.6f);
        }
        cleanup();
    }

    // ---------- brain tick (har 5 ticks) ----------
    public void tick() {
        if (!active()) return;
        long now = System.currentTimeMillis();
        updateBar();
        updateMusic(now);
        if (now >= nextRangeShift) {
            // Chaos positioning: kabhi paas, kabhi door orbit karegi,
            // taaki har distance-band ke moves natural lagein.
            desiredRange = 4.5 + random.nextDouble() * 8.0;
            nextRangeShift = now + 4000 + random.nextInt(3000);
        }
        aura();
        tickBolts();
        antiBow(now);
        if (!phase2 && boss.getHealth() <= boss.getAttribute(Attribute.MAX_HEALTH).getValue() / 2) {
            enterPhase2(now);
        }
        if (now >= nextTargetPick) {
            pickTarget();
            nextTargetPick = now + 2000;
        }
        if (target == null || !target.isOnline() || target.isDead()
                || target.getWorld() != boss.getWorld()
                || target.getLocation().distance(boss.getLocation()) > 64) {
            state = State.IDLE;
            return;
        }
        switch (state) {
            case IDLE, CHASING -> {
                if (phase2 && now >= nextHex && ready(Move.HEX, now)) {
                    startMove(Move.HEX, now);
                } else {
                    Move move = chooseMove(now);
                    if (move != null) startMove(move, now);
                }
            }
            case TELEGRAPHING -> {
                telegraphFx();
                if (now >= stateUntil) execute(now);
            }
            case EXECUTING, REACTING_DEFENSE, RECOVERING -> {
                if (now >= stateUntil) state = State.CHASING;
            }
        }
    }

    private void pickTarget() {
        targets.clear();
        for (Player p : boss.getWorld().getPlayers()) {
            if (p.getGameMode() != org.bukkit.GameMode.SURVIVAL
                    && p.getGameMode() != org.bukkit.GameMode.ADVENTURE) continue;
            if (p.isDead()) continue;
            if (p.getLocation().distance(boss.getLocation()) <= 40) targets.add(p);
        }
        // Threat dheere dheere decay, purana attacker hamesha top nai.
        threat.replaceAll((id, v) -> v * 0.85);
        threat.entrySet().removeIf(e -> e.getValue() < 0.5);
        if (targets.isEmpty()) { target = null; return; }
        // Score = threat + paas hone ka bonus. Kabhi kabhi dusre
        // fighter pr switch, taaki sabko attack mile.
        targets.sort((a, b) -> Double.compare(score(b), score(a)));
        target = targets.get(0);
        if (targets.size() > 1 && random.nextDouble() < 0.35) {
            target = targets.get(1 + random.nextInt(targets.size() - 1));
        }
    }

    private double score(Player p) {
        double dist = p.getLocation().distance(boss.getLocation());
        return threat.getOrDefault(p.getUniqueId(), 0.0)
                + Math.max(0, 40 - dist) * 0.15;
    }

    /** i-wa target round-robin: moves alag alag logo pr bantein. */
    private Player targetAt(int i) {
        if (targets.isEmpty()) return target;
        return targets.get(Math.floorMod(i, targets.size()));
    }

    /** Player count adapt: kitne fighters paas hai. */
    private int fighterCount() { return Math.max(1, targets.size()); }

    /**
     * Ek move me ek sath kitne target: solo 1, duo 2,
     * jhund (3+) me aam taur pr 2, rarely (25%) 3.
     */
    private int rollSimultaneousTargets() {
        int n = fighterCount();
        if (n <= 1) return 1;
        if (n == 2) return 2;
        return random.nextDouble() < 0.25 ? 3 : 2;
    }

    /** Zyada bande = tez Wanda (cooldown/recover chhota), solo = halka slow. */
    private double adaptFactor() {
        return switch (fighterCount()) {
            case 1 -> 1.15;
            case 2 -> 1.0;
            case 3 -> 0.85;
            default -> 0.75;
        };
    }

    private boolean ready(Move m, long now) {
        return now >= cooldowns.getOrDefault(m, 0L);
    }

    private Move chooseMove(long now) {
        double dist = boss.getLocation().distance(target.getLocation());
        if (moveBag.isEmpty()) refillBag();
        // Bag ke order me pehla suitable move; suitability ab broad hai
        // (repulse dash-in karega, bolts/orbital/rift kisi bhi range pr),
        // isliye rotation kabhi atakti nai aur slam spam nai hota.
        for (Move move : new ArrayList<>(moveBag)) {
            if (!suitable(move, dist)) continue;
            moveBag.remove(move);
            lastMove = move;
            return move;
        }
        // Sab unsuitable (bohot door) to bag ka pehla hi chalega,
        // movement use range me le aayega.
        Move move = moveBag.pollFirst();
        if (move != null) lastMove = move;
        return move;
    }

    private boolean suitable(Move move, double dist) {
        return switch (move) {
            case REPULSE -> dist <= 10;
            case SLAM, DEBRIS, SNARE, WAVE -> dist <= 22;
            case BOLTS, RIFT, ORBITAL, HEX -> true;
        };
    }

    private void refillBag() {
        List<Move> all = new ArrayList<>(List.of(
                Move.REPULSE, Move.SLAM, Move.DEBRIS, Move.SNARE,
                Move.WAVE, Move.BOLTS, Move.RIFT, Move.ORBITAL));
        Collections.shuffle(all, random);
        // Naye bag ka pehla move pichhle bag ke aakhri se alag ho,
        // warna boundary pr wahi move do baar aa sakta hai.
        if (all.size() > 1 && all.get(0) == lastMove) {
            Collections.swap(all, 0, 1 + random.nextInt(all.size() - 1));
        }
        moveBag.addAll(all);
    }

    private long telegraphMs(Move m) {
        return switch (m) {
            case REPULSE, WAVE -> 750;
            case SLAM, BOLTS -> 500;
            case DEBRIS, SNARE, RIFT -> 1000;
            case ORBITAL -> 1500;
            case HEX -> 2000;
        };
    }

    private long cooldownMs(Move m) {
        long base = switch (m) {
            case REPULSE -> 10000;
            case SLAM -> 14000;
            case DEBRIS -> 16000;
            case SNARE -> 18000;
            case WAVE -> 12000;
            case BOLTS -> 8000;
            case RIFT -> 20000;
            case ORBITAL -> 22000;
            case HEX -> 30000;
        };
        return (long) (base * (phase2 ? 0.7 : 1.0) * adaptFactor());
    }

    private void startMove(Move move, long now) {
        pendingMove = move;
        state = State.TELEGRAPHING;
        long teleMs = telegraphMs(move);
        stateUntil = now + teleMs;
        cooldowns.put(move, now + cooldownMs(move));
        if (move == Move.HEX) nextHex = now + 30000;
        boss.getWorld().playSound(boss.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 0.6f);
        // Exact Fabric Scarlet Witch CastPoses + telegraph VFX
        WandaRig r = rig();
        int teleTicks = Math.max(8, (int) (teleMs / 50L));
        if (r != null) {
            switch (move) {
                case REPULSE, WAVE -> {
                    r.triggerGather(teleTicks);
                    vfx().spawnGatherKnot(r, teleTicks);
                }
                case SLAM -> r.triggerRaise(teleTicks + 6);
                case DEBRIS -> r.triggerRaise(teleTicks + 18);
                case SNARE -> r.triggerControl(teleTicks + 14);
                case BOLTS -> r.triggerGather(teleTicks);
                case RIFT -> {
                    r.triggerTear(teleTicks + 4);
                    vfx().spawnMistBurst(boss.getLocation(), 4, 1.2f);
                }
                case ORBITAL -> r.triggerRaise(teleTicks + 6);
                case HEX -> {
                    r.triggerFound(teleTicks + 28);
                    vfx().spawnShockwave(boss.getLocation(), 5.5f, 18);
                    vfx().spawnHexSigil(boss.getLocation(), 4.5f, teleTicks + 10, true);
                }
            }
        }
    }

    private void execute(long now) {
        state = State.EXECUTING;
        stateUntil = now + 400;
        if (target != null && target.isOnline() && !target.isDead()) {
            switch (pendingMove) {
                case REPULSE -> repulse();
                case SLAM -> slam();
                case DEBRIS -> debris();
                case SNARE -> snare();
                case WAVE -> wave();
                case BOLTS -> boltBarrage();
                case RIFT -> rift();
                case ORBITAL -> orbital();
                case HEX -> hexDome();
            }
        }
        // Global recovering gap: players ko hit window mile, but
        // fight slow nai lagegi. Phase 2 me gap aur chhota.
        long recover = (long) (((phase2 ? 800 : 1100) + random.nextInt(400)) * adaptFactor());
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            if (state == State.EXECUTING) {
                state = State.RECOVERING;
                stateUntil = System.currentTimeMillis() + recover;
            }
        }, 8L));
    }

    // ---------- moves (damage heavy, config se) ----------
    private double dmg(String key, double def) {
        return plugin.getConfig().getDouble("wanda.damage." + key, def);
    }

    private void magicHit(LivingEntity victim, double amount) {
        if (victim instanceof Player player) {
            DeathAttribution.record(player, "Wanda", NamedTextColor.RED);
        }
        DamageSource source = DamageSource.builder(DamageType.MAGIC)
                .withDirectEntity(boss).withCausingEntity(boss).build();
        Vector before = victim.getVelocity();
        victim.damage(amount, source);
        // Damage ka hidden vanilla knockback hatao; sirf move me likha
        // hua controlled push lagega, taaki player melee range me rahe.
        victim.setVelocity(before);
    }

    private void repulse() {
        // Door ho to pehle chaos dash se player ke paas aayegi,
        // fir repulse — close-range move rotation se bahar nai hoga.
        if (target != null && target.isOnline()
                && boss.getLocation().distance(target.getLocation()) > 6
                && boss.getLocation().distance(target.getLocation()) <= 32) {
            Vector away = boss.getLocation().toVector()
                    .subtract(target.getLocation().toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = new Vector(1, 0, 0);
            Location dashTo = target.getLocation().clone()
                    .add(away.normalize().multiply(3));
            dashTo.setY(target.getLocation().getY() + (phase2 ? 2.7 : 1.8));
            Location fromDash = boss.getLocation().clone();
            Location safeDash = SafeMove.liftToClear(dashTo);
            Location destDash = safeDash != null ? safeDash : boss.getLocation();
            boss.teleport(destDash);
            vfx().spawnMistStreak(fromDash, destDash);
            boss.getWorld().playSound(destDash, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 0.7f);
        }
        Location c = boss.getLocation();
        WandaRig r = rig();
        if (r != null) r.triggerBurst(16);
        vfx().spawnShockwave(c.clone().add(0, 0.3, 0), 5.2f, 14);
        ring(c, 5, 40);
        boss.getWorld().playSound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.8f, 1.2f);
        for (Player p : nearbyPlayers(5)) {
            Vector push = p.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (push.lengthSquared() < 0.01) push = new Vector(1, 0, 0);
            magicHit(p, dmg("repulse", 12));
            p.setVelocity(push.normalize().multiply(0.65).setY(0.28));
        }
    }

    private void slam() {
        // Adapt: aam taur pr 2, jhund me rarely 3 ek sath slam.
        int n = rollSimultaneousTargets();
        for (int i = 0; i < n; i++) slamOne(targetAt(i));
    }

    private void slamOne(Player victim) {
        if (victim == null || !victim.isOnline() || victim.isDead()) return;
        DeathAttribution.record(victim, "Wanda", NamedTextColor.RED);
        victim.setVelocity(new Vector(0, 0.9, 0));
        victim.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 30, 3));
        WandaRig r = rig();
        if (r != null) {
            r.triggerHold(34);
            vfx().spawnTelekinesisLink(r, victim, 30);
        }
        beamFx(victim.getLocation().add(0, 1, 0));
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            if (!victim.isOnline() || victim.isDead()) return;
            WandaRig r2 = rig();
            if (r2 != null) r2.triggerAlternatingStrike();
            victim.removePotionEffect(PotionEffectType.LEVITATION);
            victim.setVelocity(new Vector(0, -2.2, 0));
            tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                if (!victim.isOnline() || victim.isDead()) return;
                vfx().spawnBoltImpact(victim.getLocation().add(0, 0.2, 0));
                burst(victim.getLocation().add(0, 0.4, 0), 60, 2.2f);
                victim.getWorld().playSound(victim.getLocation(),
                        Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.9f);
                magicHit(victim, dmg("slam", 22));
                victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1));
            }, 7L));
        }, 30L));
    }

    private void debris() {
        Player victim = target;
        int debrisCap = rollSimultaneousTargets();
        List<FallingBlock> blocks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            double angle = i * Math.PI * 2 / 3;
            Location at = boss.getLocation().add(Math.cos(angle) * 2, 2.2, Math.sin(angle) * 2);
            FallingBlock fb = boss.getWorld().spawnFallingBlock(at,
                    Material.DEEPSLATE.createBlockData());
            fb.setGravity(false);
            fb.setDropItem(false);
            fb.setHurtEntities(false);
            fb.setPersistent(false);
            blocks.add(fb);
            props.add(fb);
            WandaRig r = rig();
            if (r != null) vfx().spawnTelekinesisLink(r, fb, 10 + i * 8);
        }
        for (int i = 0; i < 3; i++) {
            FallingBlock fb = blocks.get(i);
            tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                if (!fb.isValid()) return;
                WandaRig r = rig();
                if (r != null) {
                    boolean right = r.triggerAlternatingStrike();
                    vfx().spawnPalmRelease(right ? r.rightPalmWorld() : r.leftPalmWorld());
                }
                Player aimAt = targetAt(blocks.indexOf(fb) % debrisCap);
                Location aim = aimAt != null && aimAt.isOnline()
                        ? aimAt.getLocation().add(0, 1, 0)
                        : fb.getLocation();
                fb.setGravity(true);
                fb.setVelocity(aim.toVector().subtract(fb.getLocation().toVector())
                        .normalize().multiply(1.6));
                tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                    Location hitAt = fb.getLocation();
                    vfx().spawnBoltImpact(hitAt);
                    burst(hitAt, 40, 2f);
                    for (Player p : boss.getWorld().getPlayers()) {
                        if (p.getLocation().distance(hitAt) <= 2.5) magicHit(p, dmg("debris", 12));
                    }
                    fb.remove();
                    props.remove(fb);
                }, 14L));
            }, 10L + i * 8L));
        }
    }

    private void snare() {
        int n = rollSimultaneousTargets();
        for (int i = 0; i < n; i++) snareAt(targetAt(i).getLocation().clone());
    }

    private void snareAt(Location centre) {
        vfx().spawnHexSigil(centre, 2.6f, 70, true);
        ring(centre, 2.5, 28);
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            vfx().spawnShockwave(centre.clone().add(0, 0.15, 0), 2.7f, 10);
            for (Player p : boss.getWorld().getPlayers()) {
                if (p.getLocation().distance(centre) > 2.5) continue;
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 255));
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 50, 128));
                for (int i = 0; i < 5; i++) {
                    tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                        if (p.isOnline() && !p.isDead()) {
                            magicHit(p, dmg("snare-tick", 4));
                            burst(p.getLocation().add(0, 1, 0), 25, 1.8f);
                        }
                    }, i * 10L));
                }
            }
        }, 20L));
    }

    private void wave() {
        Location c = boss.getLocation();
        Vector facing = target.getLocation().toVector().subtract(c.toVector()).setY(0).normalize();
        WandaRig r = rig();
        if (r != null) r.triggerBurst(18);
        vfx().spawnShockwave(c.clone().add(0, 0.5, 0), 4.5f, 12);
        Location beamStart = r != null ? r.chestWorld() : c.clone().add(0, 1.2, 0);
        Location beamEnd = beamStart.clone().add(facing.clone().multiply(12));
        vfx().spawnMagicBeam(() -> beamStart, () -> beamEnd, 0.85f, 12);
        boss.getWorld().playSound(c, Sound.ENTITY_EVOKER_CAST_SPELL, 1f, 0.5f);
        for (double d = 1; d <= 12; d += 1.5) {
            Location at = c.clone().add(facing.clone().multiply(d)).add(0, 1, 0);
            burst(at, 10, 1.9f);
        }
        for (Player p : nearbyPlayers(12)) {
            Vector to = p.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (to.lengthSquared() < 0.01) continue;
            if (to.normalize().dot(facing) > Math.cos(Math.toRadians(30))) {
                magicHit(p, dmg("wave", 16));
                p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 80, 0));
                p.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 80, 0));
            }
        }
    }

    private void boltBarrage() {
        int cap = rollSimultaneousTargets();
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                Player victim = targetAt(idx % cap);
                if (!active() || victim == null || !victim.isOnline()) return;
                WandaRig r = rig();
                Location from;
                if (r != null) {
                    boolean right = r.triggerAlternatingStrike();
                    from = right ? r.rightPalmWorld() : r.leftPalmWorld();
                    vfx().spawnPalmRelease(from);
                } else {
                    from = boss.getEyeLocation();
                }
                Vector vel = victim.getLocation().add(0, 1.2, 0).toVector()
                        .subtract(from.toVector()).normalize().multiply(1.15);
                ItemDisplay boltVis = vfx().spawnVfxDisplay(from, "bolt");
                bolts.add(new Bolt(from, vel, dmg("bolt", 12), boltVis));
                boss.getWorld().playSound(from, Sound.ENTITY_BLAZE_SHOOT, 0.8f, 0.7f);
            }, i * 6L));
        }
    }

    private void tickBolts() {
        List<Bolt> done = new ArrayList<>();
        for (Bolt bolt : bolts) {
            bolt.age++;
            for (int step = 0; step < 3; step++) {
                bolt.pos.add(bolt.vel.clone().multiply(0.5));
                if (bolt.pos.getBlock().getType().isSolid()) {
                    vfx().spawnBoltImpact(bolt.pos);
                    done.add(bolt);
                    break;
                }
                for (Player p : boss.getWorld().getPlayers()) {
                    if (p.getLocation().add(0, 1, 0).distance(bolt.pos) < 1.3) {
                        magicHit(p, bolt.dmg);
                        Vector push = bolt.vel.clone().setY(0).normalize().multiply(0.18);
                        p.setVelocity(push.setY(0.12));
                        vfx().spawnBoltImpact(bolt.pos);
                        done.add(bolt);
                        break;
                    }
                }
                if (done.contains(bolt)) break;
            }
            if (!done.contains(bolt)) {
                vfx().updateBoltDisplay(bolt.visual, bolt.pos, bolt.age);
            }
            if (bolt.pos.distance(boss.getLocation()) > 60) done.add(bolt);
        }
        for (Bolt b : done) b.removeVisual();
        bolts.removeAll(done);
    }

    private void rift() {
        Location bossAt = boss.getLocation();
        vfx().spawnMistBurst(bossAt, 7, 1.6f);
        burst(bossAt.clone().add(0, 1, 0), 60, 2.2f);
        WandaRig r = rig();
        if (r != null) r.setHidden(true);
        else boss.setInvisible(true);
        boss.setInvulnerable(true);
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            if (!active()) return;
            // Target bed/door TP ho gaya ho to uske peeche mat jao.
            Location dest = target != null && target.isOnline()
                    && target.getWorld() == boss.getWorld()
                    && target.getLocation().distance(bossAt) <= 32
                    ? behindTarget(target) : bossAt;
            Location safeDest = SafeMove.liftToClear(dest);
            Location finalDest = safeDest != null ? safeDest : bossAt;
            boss.teleport(finalDest);
            WandaRig r2 = rig();
            if (r2 != null) r2.setHidden(false);
            else boss.setInvisible(false);
            boss.setInvulnerable(false);
            vfx().spawnMistStreak(bossAt, finalDest);
            boss.getWorld().playSound(finalDest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
            repulse();
        }, 20L));
    }

    private Location behindTarget(Player p) {
        Vector facing = p.getLocation().getDirection().setY(0).normalize();
        Location dest = p.getLocation().clone().subtract(facing.multiply(3));
        dest.setY(p.getLocation().getY() + (phase2 ? 2.7 : 1.8));
        // Pura AABB clear check; andar padta ho to upar uthao,
        // phir bhi na ho to player ke upar fallback.
        Location safe = SafeMove.liftToClear(dest);
        return safe != null ? safe
                : p.getLocation().clone().add(0, phase2 ? 2.7 : 1.8, 0);
    }

    private void orbital() {
        List<Location> spots = new ArrayList<>();
        // Adapt: beam aam taur pr 2 fighters pr, jhund me rarely 3.
        int onTargets = rollSimultaneousTargets();
        for (int i = 0; i < onTargets; i++) {
            spots.add(targetAt(i).getLocation().clone());
        }
        for (int i = spots.size(); i < 3; i++) {
            spots.add(target.getLocation().clone().add(
                    random.nextInt(11) - 5, 0, random.nextInt(11) - 5));
        }
        for (Location spot : spots) {
            vfx().spawnHexSigil(spot, 3.6f, 44, true);
            ring(spot, 3.5, 32);
        }
        boss.getWorld().playSound(boss.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.4f);
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            WandaRig r = rig();
            if (r != null) r.triggerBeam(22, true);
            for (Location spot : spots) {
                Location skyTop = spot.clone().add(0, 22, 0);
                vfx().spawnMagicBeam(() -> skyTop, () -> spot, 1.35f, 16);
                vfx().spawnShockwave(spot.clone().add(0, 0.15, 0), 3.8f, 12);
                for (double y = 0; y <= 20; y += 2) {
                    burst(spot.clone().add(0, y, 0), 6, 2.2f);
                }
                spot.getWorld().playSound(spot, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.7f);
                for (Player p : spot.getWorld().getPlayers()) {
                    if (p.getLocation().distance(spot) <= 3.5) magicHit(p, dmg("orbital", 24));
                }
            }
        }, 30L));
    }

    private void hexDome() {
        Location centre = boss.getLocation().clone();
        WandaRig r = rig();
        if (r != null) r.triggerFound(48);
        vfx().spawnHexDome(centre, 10.0f, 160);
        sayNearby("You cannot escape the Hex.");
        for (Player p : nearbyPlayers(24)) {
            p.showTitle(net.kyori.adventure.title.Title.title(
                    Component.text("THE HEX", NamedTextColor.RED, TextDecoration.BOLD),
                    Component.text("Run. Now.", NamedTextColor.DARK_RED),
                    net.kyori.adventure.title.Title.Times.times(
                            java.time.Duration.ofMillis(300), java.time.Duration.ofSeconds(1),
                            java.time.Duration.ofMillis(500))));
        }
        for (int i = 0; i < 8; i++) {
            tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                if (!active()) return;
                domeFx(centre, 10);
                for (Player p : centre.getWorld().getPlayers()) {
                    if (p.getLocation().distance(centre) <= 10) {
                        DeathAttribution.record(p, "Wanda", NamedTextColor.RED);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 30, 1));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 30, 0));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1));
                    }
                }
            }, i * 20L));
        }
    }

    // ---------- phase 2 ----------
    private void enterPhase2(long now) {
        phase2 = true;
        state = State.REACTING_DEFENSE;
        stateUntil = now + 2000;
        boss.setInvulnerable(true);
        boss.setGravity(false);
        WandaRig r = rig();
        if (r != null) {
            r.setPhase2(true);
            r.triggerFound(42);
        }
        vfx().spawnShockwave(boss.getLocation().add(0, 0.4, 0), 8.5f, 20);
        vfx().spawnHexSigil(boss.getLocation(), 6.0f, 44, true);
        vfx().spawnMistBurst(boss.getLocation(), 8, 2.2f);
        sayNearby("You have no idea what I'm capable of.");
        burst(boss.getLocation().add(0, 1, 0), 220, 3f);
        ring(boss.getLocation(), 8, 90);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f, 0.6f);
        for (Player p : nearbyPlayers(10)) {
            Vector push = p.getLocation().toVector()
                    .subtract(boss.getLocation().toVector()).setY(0);
            if (push.lengthSquared() > 0.01) {
                DeathAttribution.record(p, "Wanda", NamedTextColor.RED);
                p.setVelocity(push.normalize().multiply(0.7).setY(0.3));
            }
        }
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            if (active()) boss.setInvulnerable(false);
        }, 40L));
        // Phase 2: music tez pitch pr restart, intensity badhegi.
        stopMusicAll();
        nextMusicAt = 0;
        plugin.getLogger().info("Wanda phase 2 (enraged, hover) started.");
    }

    // ---------- anti-bow ----------
    private void antiBow(long now) {
        // Ek minute me bas 2 arrow dodge/reactions. Catch-return bhi
        // isi cap me count hoga, warna Wanda har arrow rok legi.
        while (!antiBowReactions.isEmpty()
                && now - antiBowReactions.peekFirst() >= 60000L) {
            antiBowReactions.removeFirst();
        }
        if (now < antiBowReadyAt) return;
        for (Entity e : boss.getNearbyEntities(10, 10, 10)) {
            if (!(e instanceof AbstractArrow arrow)) continue;
            if (arrow.getShooter() == boss) continue;
            Vector vel = arrow.getVelocity();
            if (vel.lengthSquared() < 0.04) continue;
            Vector toBoss = boss.getLocation().add(0, 1, 0).toVector()
                    .subtract(arrow.getLocation().toVector());
            double dist = toBoss.length();
            if (dist >= 6) continue;
            double dot = vel.clone().normalize().dot(toBoss.normalize());
            if (dot <= 0.94) continue;
            // Cap har shooter ke hisaab se: 2/min per banda, taaki
            // team ke saare arrows ek hi cap me na atkein, aur ek
            // banda spam karke saari reactions bhi na kha jaye.
            UUID shooterId = arrow.getShooter() instanceof Player sp
                    ? sp.getUniqueId() : null;
            if (shooterId != null) {
                Deque<Long> mine = antiBowByShooter
                        .computeIfAbsent(shooterId, k -> new ArrayDeque<>());
                while (!mine.isEmpty() && now - mine.peekFirst() >= 60000L) {
                    mine.removeFirst();
                }
                if (mine.size() >= 2) continue;
                mine.addLast(now);
            }
            antiBowReactions.addLast(now);
            antiBowReadyAt = now + 500;
            state = State.REACTING_DEFENSE;
            stateUntil = now + 600;
            if (random.nextBoolean()) dodge(arrow); else catchReturn(arrow);
            return;
        }
    }

    private void dodge(AbstractArrow arrow) {
        Vector side = arrow.getVelocity().clone().setY(0).normalize()
                .crossProduct(new Vector(0, 1, 0));
        if (random.nextBoolean()) side.multiply(-1);
        Location dest = boss.getLocation().clone().add(side.clone().multiply(2.5));
        // Wall check: blocked ho to dusri side.
        if (dest.getBlock().getType().isSolid()) {
            dest = boss.getLocation().clone().add(side.clone().multiply(-2.5));
        }
        if (!dest.getBlock().getType().isSolid()) {
            vfx().spawnMistBurst(boss.getLocation(), 5, 1.2f);
            burst(boss.getLocation().add(0, 1, 0), 25, 1.8f);
            // Instant 2.5-block teleport ki jagah 6 tick ka smooth dash.
            dodgeVector = dest.toVector().subtract(boss.getLocation().toVector())
                    .setY(0).normalize();
            dodgeUntil = System.currentTimeMillis() + 300L;
        }
    }

    private void catchReturn(AbstractArrow arrow) {
        Entity shooter = arrow.getShooter() instanceof Entity s ? s : null;
        arrow.setGravity(false);
        arrow.setVelocity(new Vector(0, 0, 0));
        WandaRig r = rig();
        if (r != null) {
            r.triggerShield(22, true);
            Vector toArr = arrow.getLocation().toVector().subtract(boss.getLocation().add(0, 1.2, 0).toVector());
            vfx().spawnShield(r, new Vector3f((float) toArr.getX(), (float) toArr.getY(), (float) toArr.getZ()), 22);
        }
        vfx().spawnPalmRelease(arrow.getLocation());
        burst(arrow.getLocation(), 25, 1.8f);
        boss.getWorld().playSound(arrow.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.7f);
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            if (!arrow.isValid()) return;
            WandaRig r2 = rig();
            if (r2 != null) r2.triggerAlternatingStrike();
            Location aim = shooter != null && shooter.isValid()
                    ? shooter.getLocation().add(0, 1.4, 0)
                    : arrow.getLocation().add(arrow.getLocation().getDirection());
            arrow.setShooter(boss);
            arrow.setGravity(true);
            arrow.setVelocity(aim.toVector().subtract(arrow.getLocation().toVector())
                    .normalize().multiply(2.4));
            vfx().spawnPalmRelease(arrow.getLocation());
            burst(arrow.getLocation(), 22, 1.8f);
        }, 15L));
    }

    // ---------- boss music ----------
    private String musicSound() {
        return plugin.getConfig().getString("wanda.music.sound",
                "minecraft:music_disc.ward");
    }

    private void updateMusic(long now) {
        if (!plugin.getConfig().getBoolean("wanda.music.enabled", true)) return;
        if (boss == null) return;
        // Positional: gaana Wanda me se bajega. Audience = audible range,
        // taaki door jaane pr awaaz natural fade ho, achanak cut nai.
        double range = plugin.getConfig()
                .getDouble("wanda.music.range-blocks", 64);
        Set<UUID> audience = new HashSet<>();
        for (Player p : nearbyPlayers(range)) {
            if (p.isDead()) continue;
            audience.add(p.getUniqueId());
        }
        boolean loopDue = now >= nextMusicAt;
        for (UUID id : audience) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (!musicViewers.contains(id) || loopDue) {
                // Vanilla background music band karke boss theme chalao.
                p.stopSound(SoundCategory.MUSIC);
                stopMusic(p);
                // Volume > 1 client pr loudness nai badhata, audible
                // range badhata hai (range ~= volume x 16 blocks, jukebox
                // jesa). Paas tez, door halka, range ke bahar band.
                float volume = (float) Math.max(
                        plugin.getConfig().getDouble("wanda.music.volume", 0.8),
                        range / 16.0);
                float pitch = phase2 ? 1.08f : 1.0f;
                // Emitter = Wanda entity: sound uski location se ayega
                // aur uske move karne pr sath chalega.
                p.playSound(net.kyori.adventure.sound.Sound.sound(
                        Key.key(musicSound()),
                        net.kyori.adventure.sound.Sound.Source.RECORD,
                        volume, pitch), boss);
            }
        }
        for (UUID id : new ArrayList<>(musicViewers)) {
            if (!audience.contains(id)) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) stopMusic(p);
            }
        }
        musicViewers.clear();
        musicViewers.addAll(audience);
        if (loopDue) {
            long loopSeconds = plugin.getConfig()
                    .getLong("wanda.music.loop-seconds", 251);
            if (phase2) loopSeconds = (long) (loopSeconds / 1.08);
            nextMusicAt = now + loopSeconds * 1000L;
        }
    }

    private void stopMusic(Player p) {
        // Naya entity-emitter wala + purana location wala, dono band.
        p.stopSound(SoundStop.named(Key.key(musicSound())));
        p.stopSound(musicSound(), SoundCategory.RECORDS);
    }

    private void stopMusicAll() {
        for (UUID id : musicViewers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) stopMusic(p);
        }
        musicViewers.clear();
    }

    // ---------- movement / fx helpers ----------
    /**
     * Har-tick smooth flight. Wanda hamesha udti hai: phase 1 me
     * player se ~1.8 block upar, phase 2 me ~2.7 block upar, halki
     * bobbing ke sath. Highest-block use nai hota, isliye castle ke
     * paas roof par snap/despawn jaisa nai lagega.
     */
    public void movementTick() {
        if (!active()) return;
        long now = System.currentTimeMillis();
        Location at = boss.getLocation();
        Location next = at.clone();
        boolean hasTarget = target != null && target.isOnline() && !target.isDead()
                && target.getWorld() == boss.getWorld();
        double flyHeight = phase2 ? 2.7 : 1.8;
        double bob = Math.sin(now / 420.0) * 0.22;

        if (hasTarget) {
            // Bed/respawn/door TP wala bug fix: target door gaya to
            // Wanda uske bed pr teleport nai karegi, yahi rukegi aur
            // target bhool jayegi. Wapas range me aayega to fir legi.
            if (at.distance(target.getLocation()) > 64) {
                forget(target);
                next.setY(at.getY() + Math.sin(now / 420.0) * 0.015);
                boss.teleport(SafeMove.resolve(at, next));
                return;
            }
            // Anchor = saare targets ka centre, retreat sabse paas
            // wale threat se — team ke beech ghumegi, ek pr nai atkegi.
            Location targetAt = target.getLocation();
            if (targets.size() > 1) {
                Vector sum = new Vector();
                int count = 0;
                for (Player t : targets) {
                    if (t.isOnline() && !t.isDead()
                            && t.getWorld() == boss.getWorld()) {
                        sum.add(t.getLocation().toVector());
                        count++;
                    }
                }
                if (count > 0) {
                    targetAt = sum.multiply(1.0 / count)
                            .toLocation(boss.getWorld());
                }
            }
            Player nearest = target;
            double nearestDist = Double.MAX_VALUE;
            for (Player t : targets) {
                if (!t.isOnline() || t.isDead()
                        || t.getWorld() != boss.getWorld()) continue;
                double d = t.getLocation().distance(at);
                if (d < nearestDist) { nearestDist = d; nearest = t; }
            }

            Vector toTarget = targetAt.toVector().subtract(at.toVector()).setY(0);
            double horizontal = toTarget.length();
            Vector direction = horizontal > 0.01
                    ? toTarget.clone().normalize() : new Vector(1, 0, 0);
            Vector tangent = new Vector(-direction.getZ(), 0, direction.getX());
            Vector desiredStep;
            double maxStep;
            if (now < dodgeUntil) {
                desiredStep = dodgeVector.clone();
                maxStep = 0.42;
            } else if (horizontal > desiredRange + 1.5) {
                desiredStep = direction.clone().add(tangent.clone().multiply(0.18));
                maxStep = horizontal > 24 ? 0.42 : 0.22;
            } else if (horizontal < desiredRange - 1.5 || nearestDist < 3.5) {
                // Retreat sabse paas wale se, sprint se slow hai,
                // melee hit possible hai.
                Vector fromNearest = at.toVector()
                        .subtract(nearest.getLocation().toVector()).setY(0);
                if (fromNearest.lengthSquared() < 0.01) fromNearest = direction.clone().multiply(-1);
                desiredStep = fromNearest.normalize().multiply(0.75)
                        .add(tangent.clone().multiply(0.45));
                maxStep = 0.11;
            } else {
                desiredStep = tangent.clone().multiply(0.8)
                        .add(direction.clone().multiply((horizontal - desiredRange) * 0.12));
                maxStep = 0.13;
            }
            if (state == State.TELEGRAPHING || state == State.EXECUTING
                    || state == State.RECOVERING) {
                maxStep *= 0.35; // attack ke time hit window
            }
            if (desiredStep.lengthSquared() > 0.0001) {
                next.add(desiredStep.normalize().multiply(maxStep));
            }
            double wantY = targetAt.getY() + flyHeight + bob;
            next.setY(at.getY() + Math.max(-0.18, Math.min(0.18, wantY - at.getY())));
            faceLocation(next, nearest.getLocation().clone().add(0, 1.2, 0));
        } else {
            next.setY(at.getY() + Math.sin(now / 420.0) * 0.015);
            next.setYaw(at.getYaw());
            next.setPitch(at.getPitch());
        }
        boss.teleport(SafeMove.resolve(at, next));
        if (phase2 && now % 100 < 50) burst(at.clone().add(0, 0.2, 0), 2, 1.6f);
    }

    private void faceLocation(Location from, Location to) {
        Vector dir = to.toVector().subtract(from.toVector());
        from.setYaw((float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ())));
        double horizontal = Math.max(0.1, Math.hypot(dir.getX(), dir.getZ()));
        from.setPitch((float) -Math.toDegrees(Math.atan2(dir.getY(), horizontal)));
    }

    private List<Player> nearbyPlayers(double radius) {
        List<Player> out = new ArrayList<>();
        for (Player p : boss.getWorld().getPlayers()) {
            if (p.getLocation().distance(boss.getLocation()) <= radius) out.add(p);
        }
        return out;
    }

    private void updateBar() {
        double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
        bar.progress((float) Math.max(0, Math.min(1, boss.getHealth() / max)));
        Set<UUID> nowViewers = new HashSet<>();
        for (Player p : nearbyPlayers(40)) {
            nowViewers.add(p.getUniqueId());
            if (!barViewers.contains(p.getUniqueId())) p.showBossBar(bar);
        }
        for (UUID id : barViewers) {
            if (!nowViewers.contains(id)) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) p.hideBossBar(bar);
            }
        }
        barViewers.clear();
        barViewers.addAll(nowViewers);
    }

    private void aura() {
        burst(boss.getLocation().add(0, 1.2, 0), 5, 1.7f);
        if (state == State.TELEGRAPHING) {
            boss.getWorld().spawnParticle(Particle.SMOKE,
                    boss.getLocation().add(0, 1, 0), 4, 0.4, 0.7, 0.4, 0.02);
        }
    }

    private void telegraphFx() {
        ring(boss.getLocation(), 1.6, 22);
        if (target != null) ring(target.getLocation(), 1.2, 16);
    }

    private void beamFx(Location to) {
        Location from = boss.getEyeLocation();
        Vector step = to.toVector().subtract(from.toVector());
        double len = step.length();
        if (len < 0.1) return;
        step.normalize().multiply(0.4);
        Location cur = from.clone();
        for (double d = 0; d < len; d += 0.4) {
            cur.add(step);
            burst(cur, 2, 1.8f);
        }
    }

    private void ring(Location centre, double radius, int points) {
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2 * i / points;
            burst(centre.clone().add(Math.cos(angle) * radius, 0.3,
                    Math.sin(angle) * radius), 1, 2f);
        }
    }

    private void domeFx(Location centre, double radius) {
        for (int i = 0; i < 90; i++) {
            double theta = random.nextDouble() * Math.PI * 2;
            double phi = random.nextDouble() * Math.PI / 2;
            Location at = centre.clone().add(
                    radius * Math.cos(phi) * Math.cos(theta),
                    radius * Math.sin(phi),
                    radius * Math.cos(phi) * Math.sin(theta));
            burst(at, 1, 2.2f);
        }
        ring(centre, radius, 60);
    }

    private void burst(Location at, int count, float size) {
        if (at.getWorld() == null) return;
        at.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, at, count, 0.35, 0.5, 0.35,
                ScarletPalette.chaosDust(size));
    }

    private void sayNearby(String line) {
        if (boss == null) return;
        Component msg = Component.text("<Wanda> ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text(line, NamedTextColor.RED));
        for (Player p : nearbyPlayers(48)) p.sendMessage(msg);
    }
}
