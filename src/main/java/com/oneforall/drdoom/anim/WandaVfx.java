package com.oneforall.drdoom.anim;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Wanda Maximoff VFX engine recreating the Scarlet Witch Fabric mod's visual
 * effects (ArmMagic, BoltFx, CastFx, HexSigil, LevitationFx, MagicBeam, MistFx,
 * ShieldFx, ShockwaveFx, TelekinesisFx) using fullbright resource-pack
 * ItemDisplay models + ScarletPalette particles.
 */
public final class WandaVfx {

    private interface Effect {
        /** Return false when finished and cleaned up. */
        boolean tick();
        void remove();
    }

    private final NamespacedKey tagKey;
    private final List<Effect> active = new ArrayList<>();
    private final Random random = new Random();
    private int tickCounter;

    public WandaVfx(NamespacedKey tagKey) {
        this.tagKey = tagKey;
    }

    public void tick() {
        tickCounter++;
        Iterator<Effect> it = active.iterator();
        while (it.hasNext()) {
            Effect fx = it.next();
            if (!fx.tick()) {
                fx.remove();
                it.remove();
            }
        }
    }

    public void clearAll() {
        for (Effect fx : active) fx.remove();
        active.clear();
    }

    public int activeCount() { return active.size(); }

    // ------------------------------------------------------------ ItemDisplay helper
    public ItemDisplay spawnVfxDisplay(Location at, String partName) {
        World w = at.getWorld();
        if (w == null) return null;
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("drdoom", "wanda_vfx"));
        var cmd = meta.getCustomModelDataComponent();
        cmd.setStrings(List.of(partName));
        meta.setCustomModelDataComponent(cmd);
        item.setItemMeta(meta);

        Location clean = at.clone();
        clean.setYaw(0);
        clean.setPitch(0);
        return w.spawn(clean, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBillboard(Display.Billboard.FIXED);
            d.setViewRange(2.5f);
            d.setShadowRadius(0f);
            d.setInterpolationDuration(1);
            d.setTeleportDuration(1);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setPersistent(false);
            d.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, "wanda_vfx:" + partName);
        });
    }

    private static void setTransform(ItemDisplay d, Vector3f translation, Quaternionf rot, Vector3f scale) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setTransformation(new Transformation(translation, rot, scale, new Quaternionf()));
    }

    private static void moveDisplay(ItemDisplay d, Location to) {
        if (d == null || !d.isValid() || to == null || to.getWorld() == null) return;
        if (!d.getLocation().getWorld().equals(to.getWorld())
                || d.getLocation().distanceSquared(to) > 0.0001) {
            Location clean = to.clone();
            clean.setYaw(0);
            clean.setPitch(0);
            d.teleport(clean);
        }
    }

    /** Build a quaternion rotating +Y onto unit direction `dir`, with axial spin. */
    private static Quaternionf alignUpTo(Vector3f dir, float spinRad) {
        Vector3f n = new Vector3f(dir);
        if (n.lengthSquared() < 1e-6f) n.set(0, 1, 0);
        else n.normalize();
        Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), n);
        if (spinRad != 0f) q.rotateY(spinRad);
        return q;
    }

    // ------------------------------------------------------------ 1. Ambient CastFx + LevitationFx
    public void tickAmbient(WandaRig rig) {
        if (rig == null || rig.isHidden()) return;
        World w = rig.base().getWorld();
        if (w == null) return;

        // Hand chaos trails (CastFx.handDust) from Wanda's exact animated palms
        float rInt = rig.armIntensityR();
        float lInt = rig.armIntensityL();
        if (rInt > 0.30f && (tickCounter % 2 == 0 || rInt > 0.65f)) {
            Location rp = rig.rightPalmWorld();
            w.spawnParticle(Particle.DUST_COLOR_TRANSITION, rp, rInt > 0.65f ? 3 : 1,
                    0.07, 0.07, 0.07, 0.01, ScarletPalette.chaosDust(0.85f + rInt * 0.45f));
            if (rInt > 0.72f) {
                w.spawnParticle(Particle.DUST_COLOR_TRANSITION, rp, 1,
                        0.04, 0.04, 0.04, 0, ScarletPalette.coreFlare(0.65f));
            }
        }
        if (lInt > 0.30f && (tickCounter % 2 == 1 || lInt > 0.65f)) {
            Location lp = rig.leftPalmWorld();
            w.spawnParticle(Particle.DUST_COLOR_TRANSITION, lp, lInt > 0.65f ? 3 : 1,
                    0.07, 0.07, 0.07, 0.01, ScarletPalette.chaosDust(0.85f + lInt * 0.45f));
            if (lInt > 0.72f) {
                w.spawnParticle(Particle.DUST_COLOR_TRANSITION, lp, 1,
                        0.04, 0.04, 0.04, 0, ScarletPalette.coreFlare(0.65f));
            }
        }

        // Levitation hover shimmer beneath Wanda's feet (LevitationFx.drawHover)
        if (rig.isPhase2() && tickCounter % 3 == 0) {
            double ang = tickCounter * 0.45;
            Location feet = rig.base().clone().add(Math.cos(ang) * 0.55, 0.08, Math.sin(ang) * 0.55);
            w.spawnParticle(Particle.DUST_COLOR_TRANSITION, feet, 2,
                    0.05, 0.04, 0.05, 0, ScarletPalette.chaosDust(1.1f));
        }
    }

    // ------------------------------------------------------------ 2. BoltFx (release starburst + 3D bolt + impact)
    public void spawnPalmRelease(Location palm) {
        if (palm == null || palm.getWorld() == null) return;
        ItemDisplay d = spawnVfxDisplay(palm, "burst");
        if (d == null) return;
        palm.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, palm, 10,
                0.15, 0.15, 0.15, 0.04, ScarletPalette.coreFlare(1.1f));
        active.add(new Effect() {
            int age;
            final int max = 6;
            @Override public boolean tick() {
                age++;
                if (age > max || !d.isValid()) return false;
                float p = (float) age / max;
                float s = p < 0.35f
                        ? WandaRig.lerp(0.35f, 1.35f, WandaRig.outQuad(p / 0.35f))
                        : WandaRig.lerp(1.35f, 0.05f, (p - 0.35f) / 0.65f);
                Quaternionf q = new Quaternionf().rotateY(age * 0.55f).rotateX(age * 0.35f);
                setTransform(d, new Vector3f(), q, new Vector3f(s));
                return true;
            }
            @Override public void remove() { if (d.isValid()) d.remove(); }
        });
    }

    public void updateBoltDisplay(ItemDisplay d, Location pos, int spinTick) {
        if (d == null || !d.isValid() || pos == null || pos.getWorld() == null) return;
        moveDisplay(d, pos);
        float pulse = 0.85f + 0.18f * (float) Math.sin(spinTick * 0.7f);
        Quaternionf q = new Quaternionf().rotateY(spinTick * 0.45f).rotateX(spinTick * 0.32f);
        setTransform(d, new Vector3f(), q, new Vector3f(pulse));
        pos.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, pos, 2,
                0.08, 0.08, 0.08, 0.01, ScarletPalette.chaosDust(1.15f));
        if (spinTick % 2 == 0) {
            pos.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, pos, 1,
                    0.03, 0.03, 0.03, 0, ScarletPalette.coreFlare(0.75f));
        }
    }

    public void spawnBoltImpact(Location at) {
        if (at == null || at.getWorld() == null) return;
        spawnPalmRelease(at);
        spawnShockwave(at.clone().add(0, 0.1, 0), 2.1f, 9);
        at.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, at, 18,
                0.35, 0.35, 0.35, 0.08, ScarletPalette.chaosDust(1.4f));
    }

    // ------------------------------------------------------------ 3. ShockwaveFx (gather knot + expanding blast ring)
    public void spawnGatherKnot(WandaRig rig, int durationTicks) {
        if (rig == null || rig.base().getWorld() == null) return;
        Location start = rig.chestWorld();
        ItemDisplay d = spawnVfxDisplay(start, "orb_knot");
        if (d == null) return;
        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks || !d.isValid() || rig.isHidden()) return false;
                Location lp = rig.leftPalmWorld();
                Location rp = rig.rightPalmWorld();
                Location mid = lp.clone().add(rp).multiply(0.5);
                moveDisplay(d, mid);
                float p = (float) age / Math.max(1, durationTicks);
                float s = (0.35f + 0.95f * WandaRig.outQuad(p))
                        * (1f + 0.14f * (float) Math.sin(age * 0.9f));
                Quaternionf q = new Quaternionf().rotateY(age * 0.45f).rotateZ(age * 0.3f);
                setTransform(d, new Vector3f(), q, new Vector3f(s));
                if (mid.getWorld() != null && age % 2 == 0) {
                    mid.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, mid, 4,
                            0.25, 0.25, 0.25, 0.03, ScarletPalette.coreFlare(1.0f));
                }
                return true;
            }
            @Override public void remove() { if (d.isValid()) d.remove(); }
        });
    }

    public void spawnShockwave(Location center, float maxRadius, int durationTicks) {
        if (center == null || center.getWorld() == null) return;
        ItemDisplay ring = spawnVfxDisplay(center, "shock_ring");
        if (ring == null) return;
        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks || !ring.isValid()) return false;
                float p = (float) age / Math.max(1, durationTicks);
                float eased = WandaRig.outQuad(p);
                float diameter = WandaRig.lerp(0.5f, maxRadius * 2.0f, eased);
                float thickness = p > 0.7f ? Math.max(0.05f, 1f - (p - 0.7f) / 0.3f) : 1.0f;
                Quaternionf q = new Quaternionf().rotateY(age * 0.18f);
                setTransform(ring, new Vector3f(0, 0.05f, 0), q,
                        new Vector3f(diameter, thickness, diameter));
                if (age % 2 == 0 && center.getWorld() != null) {
                    double r = diameter * 0.48;
                    for (int k = 0; k < 8; k++) {
                        double a = (Math.PI * 2 * k / 8.0) + age * 0.25;
                        Location pt = center.clone().add(Math.cos(a) * r, 0.15, Math.sin(a) * r);
                        center.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, pt, 1,
                                0.05, 0.05, 0.05, 0, ScarletPalette.chaosDust(1.3f));
                    }
                }
                return true;
            }
            @Override public void remove() { if (ring.isValid()) ring.remove(); }
        });
    }

    // ------------------------------------------------------------ 4. TelekinesisFx (palm-to-target tendrils + chaos wrap)
    public void spawnTelekinesisLink(WandaRig rig, Entity target, int durationTicks) {
        if (rig == null || target == null || !target.isValid()) return;
        ItemDisplay tendrilR = spawnVfxDisplay(rig.rightPalmWorld(), "beam_seg");
        ItemDisplay tendrilL = spawnVfxDisplay(rig.leftPalmWorld(), "beam_seg");
        ItemDisplay wrapRing = spawnVfxDisplay(target.getLocation().add(0, 1.0, 0), "shock_ring");
        if (tendrilR == null || tendrilL == null || wrapRing == null) {
            if (tendrilR != null) tendrilR.remove();
            if (tendrilL != null) tendrilL.remove();
            if (wrapRing != null) wrapRing.remove();
            return;
        }
        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks || !target.isValid() || rig.isHidden()) return false;
                Location dest = target.getLocation().add(0, 1.0, 0);
                if (!dest.getWorld().equals(rig.base().getWorld())) return false;
                updateTendril(tendrilR, rig.rightPalmWorld(), dest, 0.22f, age * 0.4f);
                updateTendril(tendrilL, rig.leftPalmWorld(),  dest, 0.20f, -age * 0.35f);

                // Orbiting scarlet grip ring around target
                moveDisplay(wrapRing, dest);
                float s = 1.45f + 0.18f * (float) Math.sin(age * 0.45f);
                Quaternionf q = new Quaternionf()
                        .rotateY(age * 0.28f)
                        .rotateX((float) Math.sin(age * 0.18f) * 0.45f);
                setTransform(wrapRing, new Vector3f(), q, new Vector3f(s, 1.0f, s));

                if (age % 2 == 0) {
                    double ang = age * 0.65;
                    Location swirl = dest.clone().add(Math.cos(ang) * 0.75, Math.sin(age * 0.3) * 0.4, Math.sin(ang) * 0.75);
                    dest.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, swirl, 2,
                            0.06, 0.06, 0.06, 0, ScarletPalette.chaosDust(1.2f));
                }
                return true;
            }
            @Override public void remove() {
                if (tendrilR.isValid()) tendrilR.remove();
                if (tendrilL.isValid()) tendrilL.remove();
                if (wrapRing.isValid()) wrapRing.remove();
            }
        });
    }

    private static void updateTendril(ItemDisplay d, Location from, Location to, float width, float spin) {
        if (!d.isValid() || from == null || to == null || !from.getWorld().equals(to.getWorld())) return;
        moveDisplay(d, from);
        Vector3f delta = new Vector3f(
                (float) (to.getX() - from.getX()),
                (float) (to.getY() - from.getY()),
                (float) (to.getZ() - from.getZ()));
        float len = Math.max(0.05f, delta.length());
        Quaternionf q = alignUpTo(delta, spin);
        setTransform(d, new Vector3f(), q, new Vector3f(width, len, width));
    }

    // ------------------------------------------------------------ 5. ShieldFx (hexagonal crimson chaos barrier)
    public void spawnShield(WandaRig rig, Vector3f aimDir, int durationTicks) {
        if (rig == null || rig.base().getWorld() == null) return;
        Vector3f dir = new Vector3f(aimDir);
        if (dir.lengthSquared() < 1e-4f) dir = rig.forward();
        dir.normalize();
        Location at = rig.chestWorld().add(dir.x * 1.15, dir.y * 0.6, dir.z * 1.15);
        ItemDisplay d = spawnVfxDisplay(at, "shield");
        if (d == null) return;
        Vector3f finalDir = new Vector3f(dir);
        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks || !d.isValid() || rig.isHidden()) return false;
                Location pos = rig.chestWorld().add(finalDir.x * 1.15, finalDir.y * 0.5, finalDir.z * 1.15);
                moveDisplay(d, pos);
                float p = (float) age / Math.max(1, durationTicks);
                float s;
                if (age <= 4) s = WandaRig.outBack(age / 4.0f) * 1.85f;
                else if (p > 0.78f) s = Math.max(0.05f, 1.85f * (1f - (p - 0.78f) / 0.22f));
                else s = 1.85f + 0.08f * (float) Math.sin(age * 0.9f);
                Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), finalDir);
                q.rotateZ(age * 0.06f);
                setTransform(d, new Vector3f(), q, new Vector3f(s, s, 1.0f));
                if (age == 3 && pos.getWorld() != null) {
                    pos.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, pos, 14,
                            0.55, 0.55, 0.55, 0.04, ScarletPalette.coreFlare(1.1f));
                }
                return true;
            }
            @Override public void remove() { if (d.isValid()) d.remove(); }
        });
    }

    // ------------------------------------------------------------ 6. HexSigil / RuneFx (rotating ground magic circle)
    public void spawnHexSigil(Location center, float radius, int durationTicks, boolean spinFast) {
        if (center == null || center.getWorld() == null) return;
        Location grounded = center.clone().add(0, 0.08, 0);
        ItemDisplay d = spawnVfxDisplay(grounded, "hex_sigil");
        if (d == null) return;
        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks || !d.isValid()) return false;
                float p = (float) age / Math.max(1, durationTicks);
                float open = age < 6 ? WandaRig.outBack(age / 6.0f) : 1.0f;
                float close = p > 0.82f ? Math.max(0.02f, 1f - (p - 0.82f) / 0.18f) : 1.0f;
                float dia = radius * 2.0f * open * close;
                Quaternionf q = new Quaternionf().rotateY(age * (spinFast ? 0.16f : 0.07f));
                setTransform(d, new Vector3f(), q, new Vector3f(dia, 1.0f, dia));
                if (age % 4 == 0 && grounded.getWorld() != null) {
                    double a = age * 0.7;
                    Location rim = grounded.clone().add(Math.cos(a) * radius * 0.85, 0.12, Math.sin(a) * radius * 0.85);
                    grounded.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, rim, 2,
                            0.08, 0.12, 0.08, 0, ScarletPalette.chaosDust(1.15f));
                }
                return true;
            }
            @Override public void remove() { if (d.isValid()) d.remove(); }
        });
    }

    // ------------------------------------------------------------ 7. MagicBeam (continuous crimson chaos stream/pillar)
    public void spawnMagicBeam(Supplier<Location> fromSup, Supplier<Location> toSup,
                               float thickness, int durationTicks) {
        Location initFrom = fromSup.get();
        if (initFrom == null || initFrom.getWorld() == null) return;
        ItemDisplay beam = spawnVfxDisplay(initFrom, "beam_seg");
        ItemDisplay splash = spawnVfxDisplay(initFrom, "burst");
        if (beam == null || splash == null) {
            if (beam != null) beam.remove();
            if (splash != null) splash.remove();
            return;
        }
        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks || !beam.isValid()) return false;
                Location from = fromSup.get();
                Location to = toSup.get();
                if (from == null || to == null || !from.getWorld().equals(to.getWorld())) return false;
                float p = (float) age / Math.max(1, durationTicks);
                float env = age <= 3 ? (age / 3.0f) : (p > 0.8f ? Math.max(0.05f, 1f - (p - 0.8f) / 0.2f) : 1.0f);
                float w = thickness * env * (0.92f + 0.14f * (float) Math.sin(age * 1.1f));
                updateTendril(beam, from, to, w, age * 0.55f);

                moveDisplay(splash, to);
                float spS = thickness * 1.8f * env * (0.85f + 0.25f * (float) Math.sin(age * 0.8f));
                setTransform(splash, new Vector3f(),
                        new Quaternionf().rotateY(age * 0.4f).rotateX(age * 0.3f),
                        new Vector3f(spS));
                if (age % 2 == 0) {
                    to.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, to, 5,
                            0.3, 0.3, 0.3, 0.04, ScarletPalette.coreFlare(1.3f));
                }
                return true;
            }
            @Override public void remove() {
                if (beam.isValid()) beam.remove();
                if (splash.isValid()) splash.remove();
            }
        });
    }

    // ------------------------------------------------------------ 8. MistFx (red mist dissolve / streak / reform)
    public void spawnMistBurst(Location center, int count, float spread) {
        if (center == null || center.getWorld() == null) return;
        center.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, center, 28,
                spread * 0.5, 0.7, spread * 0.5, 0.05, ScarletPalette.chaosDust(1.6f));
        for (int i = 0; i < count; i++) {
            double ox = (random.nextDouble() - 0.5) * spread;
            double oy = random.nextDouble() * 1.4;
            double oz = (random.nextDouble() - 0.5) * spread;
            Location start = center.clone().add(ox, oy, oz);
            ItemDisplay puff = spawnVfxDisplay(start, "mist_puff");
            if (puff == null) continue;
            Vector3f vel = new Vector3f(
                    (float) (ox * 0.08 + (random.nextFloat() - 0.5f) * 0.08f),
                    0.02f + random.nextFloat() * 0.05f,
                    (float) (oz * 0.08 + (random.nextFloat() - 0.5f) * 0.08f));
            int life = 11 + random.nextInt(6);
            float baseScale = 0.75f + random.nextFloat() * 0.65f;
            float spinSpeed = (random.nextBoolean() ? 1 : -1) * (0.14f + random.nextFloat() * 0.14f);
            active.add(new Effect() {
                int age;
                final Location cur = start.clone();
                @Override public boolean tick() {
                    age++;
                    if (age > life || !puff.isValid()) return false;
                    cur.add(vel.x, vel.y, vel.z);
                    vel.mul(0.88f);
                    moveDisplay(puff, cur);
                    float p = (float) age / life;
                    float s = baseScale * (p < 0.25f ? WandaRig.outQuad(p / 0.25f) : (1f - (p - 0.25f) / 0.75f));
                    Quaternionf q = new Quaternionf().rotateY(age * spinSpeed).rotateX(age * spinSpeed * 0.6f);
                    setTransform(puff, new Vector3f(), q, new Vector3f(Math.max(0.02f, s)));
                    return true;
                }
                @Override public void remove() { if (puff.isValid()) puff.remove(); }
            });
        }
    }

    public void spawnMistStreak(Location from, Location to) {
        if (from == null || to == null || !from.getWorld().equals(to.getWorld())) return;
        for (int i = 0; i <= 5; i++) {
            double f = i / 5.0;
            Location pt = from.clone().add(
                    (to.getX() - from.getX()) * f,
                    (to.getY() - from.getY()) * f + 0.8,
                    (to.getZ() - from.getZ()) * f);
            from.getWorld().spawnParticle(Particle.DUST_COLOR_TRANSITION, pt, 6,
                    0.22, 0.35, 0.22, 0.02, ScarletPalette.chaosDust(1.5f));
        }
        spawnMistBurst(from.clone().add(0, 0.2, 0), 4, 1.0f);
        spawnMistBurst(to.clone().add(0, 0.2, 0), 4, 1.0f);
    }

    // ------------------------------------------------------------ 9. Hex Dome (translucent crimson Hex barrier wall)
    public void spawnHexDome(Location center, float radius, int durationTicks) {
        if (center == null || center.getWorld() == null) return;
        spawnHexSigil(center, radius, durationTicks, false);
        spawnShockwave(center.clone().add(0, 0.2, 0), radius, 18);

        int panels = 12;
        float chord = (float) (2.0 * radius * Math.sin(Math.PI / panels)) + 0.15f;
        float wallHeight = 5.5f;
        List<ItemDisplay> walls = new ArrayList<>();
        List<Quaternionf> rots = new ArrayList<>();

        for (int i = 0; i < panels; i++) {
            double ang = (Math.PI * 2.0 * i) / panels;
            Location pLoc = center.clone().add(Math.cos(ang) * radius, wallHeight * 0.5, Math.sin(ang) * radius);
            ItemDisplay d = spawnVfxDisplay(pLoc, "hex_wall");
            if (d != null) {
                walls.add(d);
                // Face outward radially (panel default faces +Z)
                float yaw = (float) Math.atan2(Math.cos(ang), Math.sin(ang));
                rots.add(new Quaternionf().rotateY(yaw));
            }
        }
        if (walls.isEmpty()) return;

        active.add(new Effect() {
            int age;
            @Override public boolean tick() {
                age++;
                if (age > durationTicks) return false;
                float p = (float) age / Math.max(1, durationTicks);
                float rise = age < 14 ? WandaRig.outQuad(age / 14.0f) : 1.0f;
                float fade = p > 0.88f ? Math.max(0.02f, 1f - (p - 0.88f) / 0.12f) : 1.0f;
                float h = wallHeight * rise * fade;
                float yOff = -(wallHeight - h) * 0.5f;
                for (int i = 0; i < walls.size(); i++) {
                    ItemDisplay d = walls.get(i);
                    if (!d.isValid()) continue;
                    setTransform(d, new Vector3f(0, yOff, 0), rots.get(i),
                            new Vector3f(chord, Math.max(0.05f, h), 1.0f));
                }
                return true;
            }
            @Override public void remove() {
                for (ItemDisplay d : walls) if (d.isValid()) d.remove();
            }
        });
    }
}
