package com.oneforall.drdoom.latveria;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

/**
 * NPC ko zamin/deewaar ke andar teleport hone se rokta hai.
 * Pehle movement sirf anchor ki height use karta tha: slope, cave
 * ya tower ke paas orbit spot solid block ke andar pad jata tha aur
 * witch/Wanda/Doom suffocation se mar jate the.
 */
final class SafeMove {
    private SafeMove() {}

    /** Entity AABB (0.6 wide, 1.8 tall) kisi collision shape se takra raha hai? */
    static boolean clear(Location loc) {
        World world = loc.getWorld();
        if (world == null) return false;
        BoundingBox box = new BoundingBox(
                loc.getX() - 0.31, loc.getY() + 0.02, loc.getZ() - 0.31,
                loc.getX() + 0.31, loc.getY() + 1.82, loc.getZ() + 0.31);
        int x0 = (int) Math.floor(box.getMinX()), x1 = (int) Math.floor(box.getMaxX());
        int y0 = (int) Math.floor(box.getMinY()), y1 = (int) Math.floor(box.getMaxY());
        int z0 = (int) Math.floor(box.getMinZ()), z1 = (int) Math.floor(box.getMaxZ());
        for (int x = x0; x <= x1; x++)
            for (int y = y0; y <= y1; y++)
                for (int z = z0; z <= z1; z++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (!b.isPassable() && b.getCollisionShape().overlaps(box)) return false;
                }
        return true;
    }

    /** Spot clear na ho to upar uthao (max +8), phir bhi na ho to null. */
    static Location liftToClear(Location loc) {
        Location at = loc.clone();
        for (double lift = 0; lift <= 8.0; lift += 0.5) {
            at.setY(loc.getY() + lift);
            if (clear(at)) return at;
        }
        return null;
    }

    /**
     * Movement step resolve karo: desired clear/lift ho to wahi,
     * warna current jagah pr ruko (lift karke agar vo bhi andar hai).
     * Kabhi bhi solid ke andar wala location return nai hoga jab
     * current ya upar koi clear jagah mil jaye.
     */
    static Location resolve(Location current, Location desired) {
        Location safe = liftToClear(desired);
        if (safe != null) {
            // Upar uthna pada ho to ek tick me pura jump nai, smooth chadho
            // — lekin current khud andar ho to turant bahar niklo.
            if (safe.getY() > current.getY() + 0.35 && clear(current)) {
                Location step = desired.clone();
                step.setY(current.getY() + 0.35);
                if (clear(step)) return step;
                Location stay = current.clone();
                stay.setYaw(desired.getYaw());
                stay.setPitch(desired.getPitch());
                return stay;
            }
            return safe;
        }
        Location stay = liftToClear(current);
        if (stay != null) {
            stay.setYaw(desired.getYaw());
            stay.setPitch(desired.getPitch());
            return stay;
        }
        return current.clone();
    }

    /** Reference ke aas-paas clear floor; search pehle se chauda hai. */
    static double groundYNear(Location loc, double referenceY) {
        World world = loc.getWorld();
        if (world == null) return referenceY;
        int x = loc.getBlockX(), z = loc.getBlockZ();
        int top = (int) Math.floor(referenceY) + 12;
        int bottom = (int) Math.floor(referenceY) - 16;
        double best = referenceY, bestDist = Double.MAX_VALUE;
        for (int y = top; y >= bottom; y--) {
            if (world.getBlockAt(x, y, z).getType().isSolid()) {
                Location feet = new Location(world, loc.getX(), y + 1.0, loc.getZ());
                if (clear(feet) && Math.abs(feet.getY() - referenceY) < bestDist) {
                    best = feet.getY();
                    bestDist = Math.abs(feet.getY() - referenceY);
                }
            }
        }
        return best;
    }
}
