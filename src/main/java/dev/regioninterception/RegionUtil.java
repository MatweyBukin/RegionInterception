package dev.regioninterception;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionType;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Вспомогательные методы для работы с регионами WorldGuard / ProtectionStones. */
final class RegionUtil {

    /** ProtectionStones называет регионы вида ps<x>x<y>y<z>z, например ps10x64y-5z. */
    private static final Pattern PS_ID = Pattern.compile("^ps(-?\\d+)x(-?\\d+)y(-?\\d+)z$");

    private RegionUtil() {}

    record Scan(ProtectedRegion region, Capture.Side side, boolean ownNearby) {}

    static RegionManager manager(World world) {
        return WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world));
    }

    static boolean isPs(ProtectedRegion r) {
        return PS_ID.matcher(r.getId()).matches();
    }

    /** Координаты блока ProtectionStones из id региона или null. */
    static BlockVector3 psBlock(String regionId) {
        Matcher m = PS_ID.matcher(regionId);
        if (!m.matches()) return null;
        return BlockVector3.at(Integer.parseInt(m.group(1)),
                Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }

    /**
     * Ищет чужой PS-регион, на границе которого стоит блок.
     * Возвращает Scan с region == null, если подходящего региона нет.
     */
    static Scan scan(World world, Block block, UUID player, int outside, int inner) {
        RegionManager rm = manager(world);
        if (rm == null) return new Scan(null, null, false);

        int reach = Math.max(1, Math.max(outside, inner));
        int x = block.getX(), y = block.getY(), z = block.getZ();
        ProtectedCuboidRegion probe = new ProtectedCuboidRegion("ri_probe",
                BlockVector3.at(x - reach, y - reach, z - reach),
                BlockVector3.at(x + reach, y + reach, z + reach));

        boolean own = false;
        for (ProtectedRegion r : rm.getApplicableRegions(probe).getRegions()) {
            if (!isPs(r) || r.getType() != RegionType.CUBOID) continue;
            if (r.getOwners().contains(player) || r.getMembers().contains(player)) {
                own = true;
                continue;
            }
            Capture.Side side = sideOf(r, x, y, z, outside, inner);
            if (side != null) return new Scan(r, side, own);
        }
        return new Scan(null, null, own);
    }

    /**
     * Блоки уже захваченных слоёв: {minX, minY, minZ, maxX, maxY, maxZ} (включительно).
     * Считается от ТЕКУЩИХ границ региона, поэтому совпадает с реально снятыми слоями.
     */
    static int[] slab(ProtectedRegion target, Capture.Side side, int stage) {
        if (stage <= 0) return null;
        BlockVector3 mn = target.getMinimumPoint();
        BlockVector3 mx = target.getMaximumPoint();
        return switch (side) {
            case WEST -> new int[]{mn.x() - stage, mn.y(), mn.z(), mn.x() - 1, mx.y(), mx.z()};
            case EAST -> new int[]{mx.x() + 1, mn.y(), mn.z(), mx.x() + stage, mx.y(), mx.z()};
            case NORTH -> new int[]{mn.x(), mn.y(), mn.z() - stage, mx.x(), mx.y(), mn.z() - 1};
            case SOUTH -> new int[]{mn.x(), mn.y(), mx.z() + 1, mx.x(), mx.y(), mx.z() + stage};
        };
    }

    /** Сколько слоёв осталось снять со стороны side, прежде чем граница дойдёт до блока PS. */
    static int layersLeft(ProtectedRegion r, Capture.Side side, BlockVector3 ps) {
        BlockVector3 mn = r.getMinimumPoint();
        BlockVector3 mx = r.getMaximumPoint();
        int left = switch (side) {
            case WEST -> ps.x() - mn.x();
            case EAST -> mx.x() - ps.x();
            case NORTH -> ps.z() - mn.z();
            case SOUTH -> mx.z() - ps.z();
        };
        return Math.max(0, left);
    }

    /** Определяет, у какой стороны региона находится блок (или null, если не на границе). */
    static Capture.Side sideOf(ProtectedRegion r, int x, int y, int z, int outside, int inner) {
        BlockVector3 mn = r.getMinimumPoint();
        BlockVector3 mx = r.getMaximumPoint();
        if (y < mn.y() - outside || y > mx.y() + outside) return null;

        boolean inX = x >= mn.x() && x <= mx.x();
        boolean inZ = z >= mn.z() && z <= mx.z();

        Capture.Side best = null;
        int bestOut = Integer.MIN_VALUE;

        if (inZ) {
            int w = mn.x() - x;
            if (w >= -inner && w <= outside && w > bestOut) { best = Capture.Side.WEST; bestOut = w; }
            int e = x - mx.x();
            if (e >= -inner && e <= outside && e > bestOut) { best = Capture.Side.EAST; bestOut = e; }
        }
        if (inX) {
            int n = mn.z() - z;
            if (n >= -inner && n <= outside && n > bestOut) { best = Capture.Side.NORTH; bestOut = n; }
            int s = z - mx.z();
            if (s >= -inner && s <= outside && s > bestOut) { best = Capture.Side.SOUTH; bestOut = s; }
        }
        return best;
    }
}
