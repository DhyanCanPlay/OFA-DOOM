package com.oneforall.drdoom.anim;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Procedural Wanda Maximoff rig & animation engine.
 *
 * Ports the exact pose math, easing curves, alternating hand strikes, and
 * 5-joint damped-spring cloak physics from the Scarlet Witch Fabric mod
 * (CastPoses, CastGestures, PoseBlends, Ease, CloakMotion) onto a 1:1
 * Minecraft slim-skin ItemDisplay rig with 3D Witch Tiara, flowing cloak,
 * emissive crimson eyes, and forearm/palm chaos magic.
 */
public final class WandaRig {

    private static final float HALF_PI = 1.5707964f;
    private static final float LEVITATION_PIVOT = 0.9f;
    private static final float BOB_HEIGHT = 0.07f;
    private static final float FOUNDING_ARCH = 32.0f;
    private static final float FOUNDING_PIVOT = 0.75f;
    private static final float BEAM_LOWEST = 0.45f;
    private static final float MAX_LEAN = 64.0f;
    private static final float PX = 1.0f / 16.0f;
    private static final float CLOAK_SEG_H = 4.3f * PX;

    private static final String[] PARTS = {
            "head", "body", "arm_l", "arm_r", "leg_l", "leg_r",
            "tiara", "eyes",
            "cloak_0", "cloak_1", "cloak_2", "cloak_3", "cloak_4",
            "arm_fx_l", "arm_fx_r", "palm_l", "palm_r"
    };

    private static boolean isEmissive(String part) {
        return part.equals("eyes") || part.startsWith("arm_fx_") || part.startsWith("palm_");
    }

    private static String modelKeyFor(String part) {
        if (part.equals("palm_l") || part.equals("palm_r")) return "palm_fx";
        return part;
    }

    // ------------------------------------------------------------ easing (exact Fabric Ease.java)
    public static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    public static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public static float inOutCubic(float t) {
        t = clamp01(t);
        if (t < 0.5f) return 4.0f * t * t * t;
        float u = -2.0f * t + 2.0f;
        return 1.0f - (u * u * u) / 2.0f;
    }

    public static float outQuad(float t) {
        t = clamp01(t);
        float u = 1.0f - t;
        return 1.0f - u * u;
    }

    public static float outBack(float t) {
        t = clamp01(t) - 1.0f;
        float c1 = 1.70158f;
        return 1.0f + (c1 + 1.0f) * t * t * t + c1 * t * t;
    }

    public static float damp(float cur, float target, float rate, float dt) {
        return target + (cur - target) * (float) Math.exp(-rate * dt);
    }

    // ------------------------------------------------------------ 5-joint spring cloak (exact CloakMotion.java)
    private static final class CloakChain {
        final float[] angle = new float[5];
        final float[] previous = new float[5];
        final float[] velocity = new float[5];

        void follow(float target, float stiffness, float damping) {
            System.arraycopy(angle, 0, previous, 0, 5);
            for (int i = 0; i < 5; i++) {
                float goal = (i == 0) ? target : (previous[i - 1] * 0.88f + target * 0.12f);
                velocity[i] = damping * velocity[i] + stiffness * (goal - angle[i]);
                angle[i] += velocity[i];
            }
        }
    }

    // ------------------------------------------------------------ per-limb pose container (Mojang PlayerModel radians)
    private static final class Limb {
        float xRot, yRot, zRot;
        float x, y, z; // extra offset in pixels (used by CastPoses.strikes)
        void reset() { xRot = yRot = zRot = x = y = z = 0f; }
    }

    // ------------------------------------------------------------ rig state
    private final NamespacedKey boneKey;
    private final boolean glowOutline;
    private final Map<String, ItemDisplay> parts = new LinkedHashMap<>();

    private Entity host;
    private Location base;
    private Location lastLoc;
    private float bodyYaw;
    private float headYaw;
    private float headPitch;
    private float lastBodyYaw;
    private float scale;
    private boolean demo;
    private boolean phase2;
    private boolean hidden;
    private int ageTicks;
    private String activeLabel = "levitate";

    // Pose target flags & durations (ticks remaining; <0 means held until cleared)
    private boolean wantLevitate = true;
    private int shieldTicks;
    private int recoilTicks;
    private int holdTicks;
    private int beamTicks;
    private boolean beamRight = true;
    private int raiseTicks;
    private int controlTicks;
    private int tearTicks;
    private int tearTotalTicks = 20;
    private int gatherTicks;
    private int gatherTotalTicks = 15;
    private int burstTicks;
    private int burstTotalTicks = 14;
    private int foundTicks;
    private int meditateTicks;
    private int spawnTicks = 28;
    private int deathTicks;
    private int deathTotalTicks = 30;
    private boolean dying;
    private float spinProgress;

    // Alternating hand strikes (exact CastGestures timing)
    private double rightStrikeAt = -1000;
    private float rightStrikeStart = 0;
    private double leftStrikeAt = -1000;
    private float leftStrikeStart = 0;
    private boolean nextStrikeRight = true;

    // Smoothly damped pose blends (exact PoseBlends.java)
    private float bLevitate = 1f;
    private float bLean = 0f;
    private float bShield = 0f;
    private float bHold = 0f;
    private float bBeam = 0f;
    private float bRaise = 0f;
    private float bControl = 0f;
    private float bTear = 0f;
    private float bSpread = 0f;
    private float bFound = 0f;
    private float bMeditate = 0f;
    private float bArmMagicL = 0.25f;
    private float bArmMagicR = 0.25f;
    private float bEyeGlow = 0.45f;

    // Cloak spring chains
    private final CloakChain cloakLift = new CloakChain();
    private final CloakChain cloakTwist = new CloakChain();

    // Limbs reused each tick
    private final Limb head = new Limb();
    private final Limb body = new Limb();
    private final Limb armL = new Limb();
    private final Limb armR = new Limb();
    private final Limb legL = new Limb();
    private final Limb legR = new Limb();

    // World-space locators updated every tick for WandaVfx
    private final Vector3f rightPalmOffset = new Vector3f(-0.35f, 0.9f, 0.35f);
    private final Vector3f leftPalmOffset  = new Vector3f(0.35f, 0.9f, 0.35f);
    private final Vector3f headOffset      = new Vector3f(0f, 1.65f, 0f);
    private final Vector3f chestOffset     = new Vector3f(0f, 1.25f, 0f);
    private final Vector3f forwardDir      = new Vector3f(0f, 0f, 1f);

    public WandaRig(NamespacedKey boneKey, Location at, float yaw, float scale, boolean glowOutline) {
        this.boneKey = boneKey;
        this.base = at.clone();
        this.lastLoc = at.clone();
        this.bodyYaw = yaw;
        this.headYaw = yaw;
        this.lastBodyYaw = yaw;
        this.scale = scale;
        this.glowOutline = glowOutline;
        buildParts(at);
    }

    // ------------------------------------------------------------ accessors & controls
    public Entity host() { return host; }
    public void setHost(Entity host) {
        this.host = host;
        if (host != null) {
            this.base = host.getLocation().clone();
            this.lastLoc = this.base.clone();
            this.bodyYaw = this.base.getYaw();
            this.headYaw = this.base.getYaw();
            this.lastBodyYaw = this.bodyYaw;
        }
    }
    public boolean demo() { return demo; }
    public void setDemo(boolean demo) { this.demo = demo; }
    public Location base() { return base; }
    public String clip() { return activeLabel; }
    public boolean isPhase2() { return phase2; }
    public void setPhase2(boolean p2) { this.phase2 = p2; }
    public boolean isHidden() { return hidden; }
    public void setHidden(boolean hide) { this.hidden = hide; }
    public float armIntensityL() { return bArmMagicL; }
    public float armIntensityR() { return bArmMagicR; }
    public Vector3f lastHeadOffset() { return headOffset; }

    public int validPartCount() {
        int n = 0;
        for (ItemDisplay d : parts.values()) if (d.isValid()) n++;
        return n;
    }

    public int totalPartCount() { return PARTS.length; }

    public Location rightPalmWorld() {
        return base.clone().add(rightPalmOffset.x, rightPalmOffset.y, rightPalmOffset.z);
    }

    public Location leftPalmWorld() {
        return base.clone().add(leftPalmOffset.x, leftPalmOffset.y, leftPalmOffset.z);
    }

    public Location chestWorld() {
        return base.clone().add(chestOffset.x, chestOffset.y, chestOffset.z);
    }

    public Location headWorld() {
        return base.clone().add(headOffset.x, headOffset.y, headOffset.z);
    }

    public Vector3f forward() { return new Vector3f(forwardDir); }

    // ------------------------------------------------------------ exact Fabric pose triggers
    public void triggerStrike(boolean right) {
        double now = ageTicks;
        if (right) {
            rightStrikeStart = Math.max(0f, strikeCurve(rightStrikeAt, rightStrikeStart, now));
            rightStrikeAt = now;
        } else {
            leftStrikeStart = Math.max(0f, strikeCurve(leftStrikeAt, leftStrikeStart, now));
            leftStrikeAt = now;
        }
        activeLabel = "strike";
    }

    public boolean triggerAlternatingStrike() {
        boolean r = nextStrikeRight;
        nextStrikeRight = !nextStrikeRight;
        triggerStrike(r);
        return r;
    }

    public void triggerGather(int ticks) {
        clearSustained();
        gatherTicks = Math.max(1, ticks);
        gatherTotalTicks = gatherTicks;
        activeLabel = "gather";
    }

    public void triggerBurst(int ticks) {
        gatherTicks = 0;
        burstTicks = Math.max(1, ticks);
        burstTotalTicks = burstTicks;
        activeLabel = "burst";
    }

    public void triggerRaise(int ticks) {
        clearSustained();
        raiseTicks = Math.max(1, ticks);
        activeLabel = "raise";
    }

    public void triggerHold(int ticks) {
        clearSustained();
        holdTicks = Math.max(1, ticks);
        activeLabel = "hold";
    }

    public void triggerBeam(int ticks, boolean rightArm) {
        clearSustained();
        beamTicks = Math.max(1, ticks);
        beamRight = rightArm;
        activeLabel = "beam";
    }

    public void triggerControl(int ticks) {
        clearSustained();
        controlTicks = Math.max(1, ticks);
        activeLabel = "control";
    }

    public void triggerTear(int ticks) {
        clearSustained();
        tearTicks = Math.max(1, ticks);
        tearTotalTicks = tearTicks;
        activeLabel = "tear";
    }

    public void triggerShield(int ticks, boolean withRecoil) {
        clearSustained();
        shieldTicks = Math.max(1, ticks);
        if (withRecoil) recoilTicks = 7;
        activeLabel = "shield";
    }

    public void triggerFound(int ticks) {
        clearSustained();
        foundTicks = Math.max(1, ticks);
        activeLabel = "found";
    }

    public void triggerMeditate(int ticks) {
        clearSustained();
        meditateTicks = Math.max(1, ticks);
        activeLabel = "meditate";
    }

    public void triggerSpawn() {
        clearSustained();
        dying = false;
        deathTicks = 0;
        spawnTicks = 28;
        activeLabel = "spawn";
    }

    public void triggerDeath(int ticks) {
        clearSustained();
        dying = true;
        deathTicks = Math.max(10, ticks);
        deathTotalTicks = deathTicks;
        activeLabel = "death";
    }

    private void clearSustained() {
        shieldTicks = 0;
        holdTicks = 0;
        beamTicks = 0;
        raiseTicks = 0;
        controlTicks = 0;
        tearTicks = 0;
        gatherTicks = 0;
        burstTicks = 0;
        foundTicks = 0;
        meditateTicks = 0;
    }

    /** Command / generic alias entrypoint (/doomanim anim|play wanda <clip>). */
    public boolean playClip(String clipName) {
        if (clipName == null) return false;
        String c = clipName.toLowerCase(Locale.ROOT);
        switch (c) {
            case "idle", "hover", "levitate", "walk" -> {
                clearSustained();
                dying = false;
                activeLabel = "levitate";
                return true;
            }
            case "cast", "attack", "strike", "bolt", "bolts" -> {
                triggerAlternatingStrike();
                return true;
            }
            case "gather" -> { triggerGather(22); return true; }
            case "burst", "repulse", "shockwave", "wave" -> { triggerBurst(20); return true; }
            case "grab", "hold", "telekinesis", "slam" -> { triggerHold(36); return true; }
            case "raise", "debris" -> { triggerRaise(30); return true; }
            case "beam", "orbital" -> { triggerBeam(36, true); return true; }
            case "chaos", "control", "snare" -> { triggerControl(36); return true; }
            case "rift", "tear" -> { triggerTear(26); return true; }
            case "shield", "deflect" -> { triggerShield(28, true); return true; }
            case "hex", "found", "phase2" -> { triggerFound(48); return true; }
            case "meditate" -> { triggerMeditate(60); return true; }
            case "spawn" -> { triggerSpawn(); return true; }
            case "death" -> { triggerDeath(36); return true; }
            default -> { return false; }
        }
    }

    // ------------------------------------------------------------ entity management
    private void buildParts(Location at) {
        World world = at.getWorld();
        if (world == null) return;
        at.getChunk().load();
        for (String part : PARTS) {
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            meta.setItemModel(new NamespacedKey("drdoom", "wanda"));
            var cmd = meta.getCustomModelDataComponent();
            cmd.setStrings(List.of(modelKeyFor(part)));
            meta.setCustomModelDataComponent(cmd);
            item.setItemMeta(meta);

            boolean emissive = isEmissive(part);
            ItemDisplay display = world.spawn(at, ItemDisplay.class, d -> {
                d.setItemStack(item);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setBillboard(Display.Billboard.FIXED);
                d.setViewRange(2.4f);
                d.setShadowRadius(part.equals("body") ? 0.42f : 0f);
                d.setShadowStrength(part.equals("body") ? 0.55f : 0f);
                d.setInterpolationDuration(1);
                d.setTeleportDuration(1);
                if (emissive) {
                    // Fullbright crimson glow on eyes, arm coils, and palm orbs;
                    // body/skin/tiara/cloak keep natural Minecraft lighting & depth!
                    d.setBrightness(new Display.Brightness(15, 15));
                }
                if (glowOutline && !emissive) {
                    d.setGlowing(true);
                    d.setGlowColorOverride(ScarletPalette.BRIGHT_SCARLET);
                }
                d.setPersistent(true);
                d.getPersistentDataContainer().set(boneKey, PersistentDataType.STRING, "wanda:" + part);
            });
            parts.put(part, display);
        }
    }

    public void remove() {
        for (ItemDisplay d : parts.values()) {
            if (d.isValid()) d.remove();
        }
        parts.clear();
    }

    // ------------------------------------------------------------ per-tick update
    public void tick() {
        ageTicks++;
        float dt = 0.05f;

        // Sync base location & look from host entity
        double dx = 0, dy = 0, dz = 0;
        if (host != null && host.isValid()) {
            Location hl = host.getLocation();
            if (lastLoc != null && lastLoc.getWorld() == hl.getWorld()) {
                dx = hl.getX() - lastLoc.getX();
                dy = hl.getY() - lastLoc.getY();
                dz = hl.getZ() - lastLoc.getZ();
                if (dx * dx + dy * dy + dz * dz > 4.0) {
                    dx = dy = dz = 0; // teleport/rift jump: ignore spike
                }
            }
            lastLoc = hl.clone();
            base = hl.clone();
            headYaw = hl.getYaw();
            headPitch = Math.max(-75f, Math.min(75f, hl.getPitch()));
            // Smooth body yaw trailing slightly behind head yaw
            float yawDiff = wrapDegrees(headYaw - bodyYaw);
            bodyYaw = wrapDegrees(bodyYaw + yawDiff * 0.35f);
        }

        // Rebuild missing bones if chunk reloaded (demo / long-lived entity)
        if (base.getWorld() != null
                && base.getWorld().isChunkLoaded(base.getBlockX() >> 4, base.getBlockZ() >> 4)
                && validPartCount() < PARTS.length) {
            for (Entity e : base.getWorld().getNearbyEntities(base, 4, 4, 4)) {
                String tag = e.getPersistentDataContainer().get(boneKey, PersistentDataType.STRING);
                if (tag != null && tag.startsWith("wanda:")) e.remove();
            }
            parts.clear();
            buildParts(base);
        }

        // Advance timers
        if (spawnTicks > 0) spawnTicks--;
        if (shieldTicks > 0) shieldTicks--;
        if (recoilTicks > 0) recoilTicks--;
        if (holdTicks > 0) holdTicks--;
        if (beamTicks > 0) beamTicks--;
        if (raiseTicks > 0) raiseTicks--;
        if (controlTicks > 0) controlTicks--;
        if (tearTicks > 0) tearTicks--;
        if (gatherTicks > 0) gatherTicks--;
        if (burstTicks > 0) burstTicks--;
        if (foundTicks > 0) foundTicks--;
        if (meditateTicks > 0) meditateTicks--;
        if (dying && deathTicks > 0) deathTicks--;

        // Damped pose blends (exact rates from Fabric PoseBlends.java)
        bLevitate = damp(bLevitate, (wantLevitate && !dying) ? 1f : 0f, wantLevitate ? 5f : 6f, dt);
        bShield   = damp(bShield,   shieldTicks > 0  ? 1f : 0f, shieldTicks > 0  ? 14f : 9f, dt);
        bHold     = damp(bHold,     holdTicks > 0    ? 1f : 0f, holdTicks > 0    ? 12f : 7f, dt);
        bBeam     = damp(bBeam,     beamTicks > 0    ? 1f : 0f, beamTicks > 0    ? 14f : 7f, dt);
        bRaise    = damp(bRaise,    raiseTicks > 0   ? 1f : 0f, raiseTicks > 0   ? 6f  : 4f, dt);
        bControl  = damp(bControl,  controlTicks > 0 ? 1f : 0f, controlTicks > 0 ? 10f : 6f, dt);
        bTear     = damp(bTear,     tearTicks > 0    ? 1f : 0f, tearTicks > 0    ? 10f : 6f, dt);
        float targetSpread = tearTicks > 0 ? clamp01(1f - (float) tearTicks / Math.max(1, tearTotalTicks)) : 0f;
        bSpread   = damp(bSpread,   targetSpread, 8f, dt);
        bFound    = damp(bFound,    foundTicks > 0   ? 1f : 0f, foundTicks > 0   ? 6f  : 5f, dt);
        bMeditate = damp(bMeditate, meditateTicks > 0 ? 1f : 0f, 6f, dt);

        // Velocity forward/side projections in body yaw frame (exact PoseBlends + CloakMotion)
        double yawRad = Math.toRadians(bodyYaw);
        double sinY = Math.sin(yawRad), cosY = Math.cos(yawRad);
        double forwardSpeed = -dx * sinY + dz * cosY;
        double sideSpeed = dx * cosY + dz * sinY;

        float maxAction = Math.max(bBeam, Math.max(bShield, bHold));
        float targetLean = (wantLevitate && !dying && bFound < 0.2f)
                ? (float) Math.max(-0.18, Math.min(1.0, forwardSpeed / 0.48))
                        * MAX_LEAN * (1.0f - maxAction * 0.76f)
                : 0f;
        bLean = damp(bLean, targetLean, 4.0f, dt);

        // Compute strike curves (exact CastGestures.strike)
        float rightStrike = strikeCurve(rightStrikeAt, rightStrikeStart, ageTicks);
        float leftStrike  = strikeCurve(leftStrikeAt, leftStrikeStart, ageTicks);
        float recoil = recoilTicks > 0 ? (recoilTicks / 7.0f) : 0f;
        float gatherVal = gatherTicks > 0
                ? EaseCurve.gather(1f - (float) gatherTicks / Math.max(1, gatherTotalTicks)) : 0f;
        float burstVal = burstTicks > 0
                ? EaseCurve.burst(1f - (float) burstTicks / Math.max(1, burstTotalTicks)) : 0f;

        if (!dying && shieldTicks == 0 && holdTicks == 0 && beamTicks == 0 && raiseTicks == 0
                && controlTicks == 0 && tearTicks == 0 && gatherTicks == 0 && burstTicks == 0
                && foundTicks == 0 && meditateTicks == 0 && rightStrike <= 0.01f && leftStrike <= 0.01f) {
            activeLabel = "levitate";
        }

        // CloakMotion 5-joint spring update (exact Fabric CloakMotion.java constants)
        float yawDelta = wrapDegrees(bodyYaw - lastBodyYaw);
        lastBodyYaw = bodyYaw;
        float castingFlare = Math.max(bFound * 0.95f, Math.max(burstVal * 0.85f,
                Math.max(bRaise * 0.45f, Math.max(rightStrike, leftStrike) * 0.5f)));
        if (phase2) castingFlare = Math.max(castingFlare, 0.32f + 0.12f * (float) Math.sin(ageTicks * 0.14));
        float liftBase = clamp((float) forwardSpeed * 1.75f + (float) Math.max(0.0, -dy) * 0.8f, 0f, 1.12f);
        float liftTarget = clamp(liftBase + (wantLevitate ? 0.17f : 0f), 0f, 1.28f);
        cloakLift.follow(Math.max(liftTarget, castingFlare), 0.10f, 0.61f);
        float twistTarget = clamp(-yawDelta * 0.027f - (float) sideSpeed * 1.8f, -0.78f, 0.78f);
        cloakTwist.follow(twistTarget, 0.13f, 0.60f);

        // Emissive chaos magic intensities (ArmMagic + EyeGlowOption)
        float baseMagic = phase2 ? 0.68f : 0.24f;
        float castBoth = Math.max(Math.max(bShield, bHold),
                Math.max(Math.max(bRaise, bControl),
                Math.max(Math.max(bTear, bFound), Math.max(gatherVal, burstVal))));
        float targetR = clamp01(Math.max(baseMagic, Math.max(castBoth,
                Math.max(rightStrike * 1.1f, beamRight ? bBeam : 0f))));
        float targetL = clamp01(Math.max(baseMagic, Math.max(castBoth,
                Math.max(leftStrike * 1.1f, !beamRight ? bBeam : 0f))));
        bArmMagicR = damp(bArmMagicR, targetR, 10f, dt);
        bArmMagicL = damp(bArmMagicL, targetL, 10f, dt);
        float targetEye = clamp01(Math.max(phase2 ? 1.0f : 0.40f, Math.max(targetR, targetL)));
        bEyeGlow = damp(bEyeGlow, targetEye, 8f, dt);

        // Evaluate limb poses (exact CastPoses.apply)
        evaluatePoses(rightStrike, leftStrike, recoil, gatherVal, burstVal);

        // Apply world-space transforms to all 17 ItemDisplays
        applyTransforms(gatherVal, burstVal, rightStrike, leftStrike);
    }

    /** Exact CastGestures.strike(start, prev, now) curve. */
    private static float strikeCurve(double startAt, float startVal, double now) {
        float dt = (float) (now - startAt);
        if (dt < 0f || dt >= 12.0f) return 0f;
        float back = startVal > 0.3f ? (startVal - 0.2f) : -0.25f;
        if (dt < 0.6f) return lerp(startVal, back, outQuad(dt / 0.6f));
        if (dt < 2.0f) return lerp(back, 1.0f, outBack((dt - 0.6f) / 1.4f));
        if (dt < 4.5f) return 1.0f;
        return 1.0f - inOutCubic((dt - 4.5f) / 7.5f);
    }

    private static final class EaseCurve {
        static float gather(float p) {
            return p < 0.25f ? outQuad(p / 0.25f) : 1.0f;
        }
        static float burst(float p) {
            if (p < 0.2f) return outBack(p / 0.2f);
            return 1.0f - inOutCubic((p - 0.2f) / 0.8f);
        }
    }

    /** Exact translation of CastPoses.apply(...) from the Fabric mod. */
    private void evaluatePoses(float rightStrike, float leftStrike,
                               float recoil, float gatherVal, float burstVal) {
        head.reset(); body.reset(); armL.reset(); armR.reset(); legL.reset(); legR.reset();
        float t = ageTicks;

        // Head look relative to body yaw
        head.xRot = (float) Math.toRadians(headPitch);
        head.yRot = (float) Math.toRadians(wrapDegrees(headYaw - bodyYaw));

        // 1. Levitate base pose
        if (bLevitate > 0.001f) {
            float leanNorm = Math.max(0f, bLean / MAX_LEAN);
            float s1 = (float) Math.sin(t * 0.08f);
            float s2 = (float) Math.sin(t * 0.05f + 1.1f);
            float spread = 0.42f + s2 * 0.05f - leanNorm * 0.16f;
            float armPitch = -0.12f + leanNorm * 0.6f;

            pose(armR, armPitch + s1 * 0.04f,  0.12f - leanNorm * 0.1f,  spread, bLevitate);
            pose(armL, armPitch - s1 * 0.04f, -0.12f + leanNorm * 0.1f, -spread, bLevitate);
            pose(legR, 0.08f + leanNorm * 0.25f + s1 * 0.03f, 0f,  0.04f, bLevitate);
            pose(legL, 0.24f + leanNorm * 0.20f - s1 * 0.03f, 0f, -0.04f, bLevitate);

            float fastFly = inOutCubic((leanNorm - 0.35f) / 0.55f) * bLevitate;
            if (fastFly > 0.001f) {
                pose(armR, -2.7f, -0.08f,  0.12f, fastFly);
                pose(armL,  0.34f, 0.04f, -0.13f, fastFly);
                head.xRot -= 0.88f * fastFly;
            }
        }

        // 2. Shield pose (anti-bow chaos barrier)
        if (bShield > 0.001f) {
            float vib = (float) Math.sin(t * 1.9f) * 0.015f;
            float pitch = -HALF_PI + head.xRot * 0.75f + recoil * 0.35f;
            float yawIn = 0.42f - recoil * 0.1f;
            pose(armR, pitch + vib, head.yRot - yawIn, 0f, bShield);
            pose(armL, pitch - vib, head.yRot + yawIn, 0f, bShield);
        }

        // 3. Hold pose (Telekinesis grip)
        if (bHold > 0.001f) {
            float vib = (float) Math.sin(t * 2.2f) * 0.02f;
            float roll = (float) Math.sin(t * 0.16f) * 0.06f;
            float pitch = -HALF_PI + head.xRot * 0.85f;
            pose(armR, pitch - 0.12f + vib, head.yRot - 0.18f,  roll, bHold);
            pose(armL, pitch + 0.10f - vib, head.yRot + 0.32f, -roll, bHold);
        }

        // 4. Control pose (Snare / Hex channeling)
        if (bControl > 0.001f) {
            float vib = (float) Math.sin(t * 2.0f) * 0.018f;
            float sway = (float) Math.sin(t * 0.12f) * 0.12f;
            float pitch = -HALF_PI + head.xRot * 0.8f;
            pose(armR, pitch - 0.28f + sway + vib, head.yRot - 0.1f,  0.06f, bControl);
            pose(armL, pitch + 0.06f - sway - vib, head.yRot + 0.3f, -0.06f, bControl);
            head.xRot += 0.12f * bControl;
        }

        // 5. Beam pose (Orbital / Chaos Beam)
        if (bBeam > 0.001f) {
            float vib = (float) Math.sin(t * 2.3f) * 0.02f;
            float sign = beamRight ? 1.0f : -1.0f;
            float pitch = -HALF_PI + Math.min(head.xRot, BEAM_LOWEST) * 0.9f;
            Limb primary = beamRight ? armR : armL;
            Limb off     = beamRight ? armL : armR;
            pose(primary, pitch + vib, head.yRot - sign * 0.3f, sign * 0.08f, bBeam);
            pose(off, -0.35f, sign * 0.15f, -sign * 0.3f, bBeam);
        }

        // 6. Raise pose (Debris / Slam lift / Orbital telegraph)
        if (bRaise > 0.001f) {
            float vib = (float) Math.sin(t * 2.0f) * 0.02f;
            float sway = (float) Math.sin(t * 0.11f) * 0.05f;
            float pitch = -1.9207964f + Math.min(head.xRot, BEAM_LOWEST) * 0.6f;
            pose(armR, pitch + vib + sway, head.yRot - 0.42f,  0.1f, bRaise);
            pose(armL, pitch - vib - sway, head.yRot + 0.42f, -0.1f, bRaise);
        }

        // 7. Meditate pose (cross-legged hover)
        if (bMeditate > 0.001f) {
            float breath = (float) Math.sin(t * 0.06f);
            pose(legR, -1.5107964f, -0.48f, 0f, bMeditate);
            pose(legL, -1.6307963f,  0.48f, 0f, bMeditate);
            float armOut = 0.28f + breath * 0.02f;
            pose(armR, -0.8f + breath * 0.03f, -0.12f,  armOut, bMeditate);
            pose(armL, -0.8f + breath * 0.03f,  0.12f, -armOut, bMeditate);
            head.xRot = lerp(head.xRot, 0.04f, bMeditate);
            head.yRot = lerp(head.yRot, 0f, bMeditate);
        }

        // 8. Tear pose (Rift parting reality)
        if (bTear > 0.001f) {
            float vib = (float) Math.sin(t * 2.4f) * 0.035f;
            float pitch = -HALF_PI + head.xRot * 0.6f + 0.1f;
            float spreadAngle = -0.3f + 1.3f * bSpread;
            pose(armR, pitch + vib, head.yRot + spreadAngle, 0f, bTear);
            pose(armL, pitch - vib, head.yRot - spreadAngle, 0f, bTear);
            head.xRot -= 0.08f * bTear * bSpread;
        }

        // 9. Gather pose (Shockwave/Repulse windup)
        if (gatherVal > 0.001f) {
            float vib = (float) Math.sin(t * 2.6f) * 0.035f;
            pose(armR, -1.2f + vib, -0.62f, 0f, gatherVal);
            pose(armL, -1.2f - vib,  0.62f, 0f, gatherVal);
            head.xRot += 0.15f * gatherVal;
        }

        // 10. Founding pose (Hex Dome / Phase 2 dramatic arched levitation!)
        if (bFound > 0.001f) {
            float s1 = (float) Math.sin(t * 0.07f);
            float vib = (float) Math.sin(t * 1.7f) * 0.02f;
            pose(armR, 0.38f + s1 * 0.05f + vib, -0.25f,  0.62f + s1 * 0.06f, bFound);
            pose(armL, 0.38f + s1 * 0.05f - vib,  0.25f, -0.62f - s1 * 0.06f, bFound);
            pose(legR, 0.18f + s1 * 0.03f, 0f,  0.06f, bFound);
            pose(legL, 0.32f - s1 * 0.03f, 0f, -0.06f, bFound);
            head.xRot = lerp(head.xRot, -0.75f, bFound);
            head.yRot = lerp(head.yRot, 0f, bFound);
        }

        // 11. Burst pose (Explosive Repulse/Wave fling)
        if (burstVal > 0.001f) {
            pose(armR, -0.5f,  0.2f,  1.35f, burstVal);
            pose(armL, -0.5f, -0.2f, -1.35f, burstVal);
            legR.zRot = lerp(legR.zRot,  0.12f, burstVal);
            legL.zRot = lerp(legL.zRot, -0.12f, burstVal);
            head.xRot -= 0.3f * burstVal;
        }

        // 12. Alternating Hand Strikes (exact CastPoses.strikes + off-hand poise!)
        if (rightStrike > 0f) {
            pose(armL, -0.53f, 0.18f, -0.96f, Math.min(1f, rightStrike));
        }
        if (leftStrike > 0f) {
            pose(armR, -0.53f, -0.18f, 0.96f, Math.min(1f, leftStrike));
        }
        if (rightStrike != 0f || leftStrike != 0f) {
            float twist = applyStrike(armR, rightStrike, 1.0f) + applyStrike(armL, leftStrike, -1.0f);
            if (twist != 0f) {
                body.yRot += twist;
                float s = (float) Math.sin(body.yRot);
                float c = (float) Math.cos(body.yRot);
                // Shoulder offsets relative to default (±5, 0, 0) in Mojang pixels
                armR.x = -5.0f * c - (-5.0f);
                armR.z =  5.0f * s;
                armL.x =  5.0f * c - 5.0f;
                armL.z = -5.0f * s;
                armR.yRot += twist * (1.0f - clamp01(rightStrike));
                armL.yRot += twist * (1.0f - clamp01(leftStrike));
            }
        }

        // 13. Spawn entrance sweep
        if (spawnTicks > 0) {
            float p = 1f - (float) spawnTicks / 28.0f;
            float w = 1f - inOutCubic(p);
            pose(armR, -1.35f, -0.25f,  0.85f, w);
            pose(armL, -1.35f,  0.25f, -0.85f, w);
            head.xRot = lerp(head.xRot, -0.45f, w);
        }

        // 14. Death collapse pose
        if (dying) {
            float p = clamp01(1f - (float) deathTicks / Math.max(1, deathTotalTicks));
            float w = inOutCubic(p);
            pose(armR, -2.2f, -0.3f,  1.25f, w);
            pose(armL, -2.0f,  0.3f, -1.25f, w);
            head.xRot = lerp(head.xRot, -0.65f, w);
        }
    }

    private void pose(Limb limb, float rx, float ry, float rz, float weight) {
        limb.xRot = lerp(limb.xRot, rx, weight);
        limb.yRot = lerp(limb.yRot, ry, weight);
        limb.zRot = lerp(limb.zRot, rz, weight);
    }

    private float applyStrike(Limb arm, float val, float sign) {
        if (val == 0f) return 0f;
        float pos = clamp(val, 0f, 1.2f);
        float neg = clamp(-val, 0f, 0.35f);
        float reach = Math.min(1f, pos);
        float over = Math.max(0f, pos - 1f);
        float targetX = -HALF_PI + head.xRot * 0.85f - over * 0.6f;
        float targetY = head.yRot - sign * 0.16f;
        arm.xRot = lerp(arm.xRot, targetX, reach) + neg * 1.15f;
        arm.yRot = lerp(arm.yRot, targetY, reach);
        arm.zRot = lerp(arm.zRot, 0f, reach) + sign * neg * 0.25f;
        return sign * (pos * 0.2f - neg * 0.12f);
    }

    // ------------------------------------------------------------ kinematic world matrices
    private void applyTransforms(float gatherVal, float burstVal, float rightStrike, float leftStrike) {
        // Compute root matrix (world yaw + exact CastPoses.rotate bob, lean, founding arch)
        float visScale = hidden ? 0.0001f : scale;
        float deathLift = 0f;
        float deathPitchDeg = 0f;
        if (dying) {
            float p = clamp01(1f - (float) deathTicks / Math.max(1, deathTotalTicks));
            deathLift = (float) Math.sin(p * Math.PI) * 0.35f - p * 0.45f;
            deathPitchDeg = -p * 55f;
            if (p > 0.65f) visScale *= Math.max(0.001f, 1f - (p - 0.65f) / 0.35f);
        }
        float spawnLift = 0f;
        if (spawnTicks > 0) {
            float p = 1f - (float) spawnTicks / 28.0f;
            spawnLift = (1f - outQuad(p)) * -0.45f;
        }

        Matrix4f root = new Matrix4f()
                .rotateY((float) Math.toRadians(-bodyYaw));

        // Forward vector in world space
        root.transformDirection(new Vector3f(0, 0, 1), forwardDir).normalize();

        // Levitation bob (CastPoses.bob)
        if (bLevitate > 0.001f) {
            float bob = (float) Math.sin(ageTicks * 0.1f) * BOB_HEIGHT * bLevitate;
            root.translate(0f, bob + spawnLift + deathLift, 0f);
        } else {
            root.translate(0f, spawnLift + deathLift, 0f);
        }

        // Founding dramatic backward arch (CastPoses.rotate)
        if (bFound > 0.001f) {
            float sway = (float) Math.sin(ageTicks * 0.06f) * 3.0f;
            root.translate(0f, FOUNDING_PIVOT, 0f)
                .rotateX((float) Math.toRadians(-(FOUNDING_ARCH + sway) * bFound))
                .translate(0f, -FOUNDING_PIVOT, 0f);
        }

        // Velocity flight lean (CastPoses.rotate)
        if (Math.abs(bLean) > 0.01f) {
            root.translate(0f, LEVITATION_PIVOT, 0f)
                .rotateX((float) Math.toRadians(bLean))
                .translate(0f, -LEVITATION_PIVOT, 0f);
        }

        if (deathPitchDeg != 0f) {
            root.translate(0f, 0.8f, 0f)
                .rotateX((float) Math.toRadians(deathPitchDeg))
                .translate(0f, -0.8f, 0f);
        }

        root.scale(visScale);

        // Apply exact Mojang ModelPart -> ItemDisplay conversion: rotateZ(-zRot).rotateY(-yRot).rotateX(xRot)
        Matrix4f mHead = new Matrix4f(root).translate(0f, 24f * PX, 0f);
        applyMojangRot(mHead, head);

        Matrix4f mBody = new Matrix4f(root).translate(0f, 24f * PX, 0f);
        applyMojangRot(mBody, body);

        // Arms (pivots at ±5px, 21.5px; Mojang +Z is world -Z so negate arm.z)
        Matrix4f mArmL = new Matrix4f(root).translate((5f + armL.x) * PX, 21.5f * PX, -armL.z * PX);
        applyMojangRot(mArmL, armL);

        Matrix4f mArmR = new Matrix4f(root).translate((-5f + armR.x) * PX, 21.5f * PX, -armR.z * PX);
        applyMojangRot(mArmR, armR);

        // Legs (pivots at ±1.9px, 12px)
        Matrix4f mLegL = new Matrix4f(root).translate(1.9f * PX, 12f * PX, 0f);
        applyMojangRot(mLegL, legL);

        Matrix4f mLegR = new Matrix4f(root).translate(-1.9f * PX, 12f * PX, 0f);
        applyMojangRot(mLegR, legR);

        // Submit core 6 slim-player limbs + 3D Tiara
        submit("head", mHead);
        submit("body", mBody);
        submit("arm_l", mArmL);
        submit("arm_r", mArmR);
        submit("leg_l", mLegL);
        submit("leg_r", mLegR);
        submit("tiara", mHead);

        // Glowing crimson eyes (scale smoothly with bEyeGlow; push slightly forward when intense)
        Matrix4f mEyes = new Matrix4f(mHead);
        if (bEyeGlow < 0.08f || hidden) {
            mEyes.scale(0.0001f);
        } else {
            float pulse = 1.0f + 0.06f * (float) Math.sin(ageTicks * 0.35f) * bEyeGlow;
            mEyes.scale(pulse, pulse, 1.0f);
        }
        submit("eyes", mEyes);

        // 5-Segment Scarlet Cloak chained from Wanda's upper back (driven by CloakMotion)
        Matrix4f mCloak = new Matrix4f(mBody)
                .translate(0f, -0.4f * PX, -2.25f * PX);
        for (int i = 0; i < 5; i++) {
            float segLift = (i == 0 ? 0.14f : 0f) + cloakLift.angle[i] * (0.28f + i * 0.05f);
            float segTwist = cloakTwist.angle[i] * (0.35f + i * 0.06f);
            float flutter = (float) Math.sin(ageTicks * 0.18f - i * 0.75f) * (0.045f + (phase2 ? 0.04f : 0f));
            mCloak.rotateX(segLift + flutter).rotateZ(segTwist);
            submit("cloak_" + i, mCloak);
            mCloak = new Matrix4f(mCloak).translate(0f, -CLOAK_SEG_H, 0f);
        }

        // Arm-attached 3D glowing chaos coils (ArmMagic)
        submitArmFx("arm_fx_l", mArmL, bArmMagicL, 1f);
        submitArmFx("arm_fx_r", mArmR, bArmMagicR, -1f);

        // Palm glowing chaos starbursts at exact fingertips
        float flareL = clamp01(bArmMagicL * 0.75f + Math.max(0f, leftStrike) * 0.7f
                + gatherVal * 0.6f + burstVal * 0.8f + bFound * 0.65f);
        float flareR = clamp01(bArmMagicR * 0.75f + Math.max(0f, rightStrike) * 0.7f
                + gatherVal * 0.6f + burstVal * 0.8f + bFound * 0.65f);

        Matrix4f mPalmL = new Matrix4f(mArmL).translate(0.5f * PX, -9.8f * PX, 0f);
        Matrix4f mPalmR = new Matrix4f(mArmR).translate(-0.5f * PX, -9.8f * PX, 0f);

        // Record exact world-relative palm / head / chest offsets for WandaVfx!
        mPalmL.getTranslation(leftPalmOffset);
        mPalmR.getTranslation(rightPalmOffset);
        mHead.transformPosition(new Vector3f(0f, 4f * PX, 0f), headOffset);
        mBody.transformPosition(new Vector3f(0f, -5f * PX, 0f), chestOffset);

        submitPalmFx("palm_l", mPalmL, flareL, 1f);
        submitPalmFx("palm_r", mPalmR, flareR, -1f);
    }

    private void submitArmFx(String name, Matrix4f armMatrix, float intensity, float dir) {
        Matrix4f m = new Matrix4f(armMatrix);
        if (hidden || intensity < 0.08f) {
            m.scale(0.0001f);
        } else {
            float spin = ageTicks * 0.16f * dir;
            float s = 0.78f + 0.34f * intensity;
            // Pivot spin around arm center
            float cx = dir > 0 ? 0.5f * PX : -0.5f * PX;
            m.translate(cx, -4f * PX, 0f)
             .rotateY(spin)
             .scale(s, 0.85f + 0.25f * intensity, s)
             .translate(-cx, 4f * PX, 0f);
        }
        submit(name, m);
    }

    private void submitPalmFx(String name, Matrix4f palmMatrix, float flare, float dir) {
        Matrix4f m = new Matrix4f(palmMatrix);
        if (hidden || flare < 0.12f) {
            m.scale(0.0001f);
        } else {
            float s = (0.35f + 0.75f * flare) * (1.0f + 0.12f * (float) Math.sin(ageTicks * 0.55f));
            m.rotateY(ageTicks * 0.24f * dir)
             .rotateX(ageTicks * 0.17f)
             .scale(s);
        }
        submit(name, m);
    }

    private static void applyMojangRot(Matrix4f m, Limb l) {
        if (l.zRot != 0f) m.rotateZ(-l.zRot);
        if (l.yRot != 0f) m.rotateY(-l.yRot);
        if (l.xRot != 0f) m.rotateX(l.xRot);
    }

    private void submit(String part, Matrix4f m) {
        ItemDisplay display = parts.get(part);
        if (display == null || !display.isValid()) return;
        if (!display.getLocation().getWorld().equals(base.getWorld())
                || display.getLocation().distanceSquared(base) > 0.00001) {
            Location at = base.clone();
            at.setYaw(0);
            at.setPitch(0);
            display.teleport(at);
        }
        // Minecraft's ItemDisplayRenderer post-multiplies rotateY(180°) onto item meshes.
        // Cancel it per-part so our +Z (south) front faces forward toward the entity's yaw
        // without changing any bone world-space translations or pivots.
        Matrix4f renderM = new Matrix4f(m).rotateY((float) Math.PI);
        Vector3f translation = renderM.getTranslation(new Vector3f());
        Quaternionf rotation = renderM.getUnnormalizedRotation(new Quaternionf());
        Vector3f sc = renderM.getScale(new Vector3f());
        display.setInterpolationDelay(0);
        display.setTransformation(new Transformation(translation, rotation, sc, new Quaternionf()));
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float wrapDegrees(float deg) {
        float d = deg % 360f;
        if (d >= 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }
}
