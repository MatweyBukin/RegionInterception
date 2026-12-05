package dev.regioninterception;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionType;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Визуальный отклик захвата: захваченные слои обводятся красными частицами,
 * оставшийся регион — зелёными.
 */
public final class CaptureVisuals {

    private final RegionInterceptionPlugin plugin;
    private BukkitTask task;

    private boolean everyone;
    private double view;
    private double step;
    private int verticalRange;
    private int maxPoints;
    private Particle.DustOptions remainingDust;
    private Particle.DustOptions capturedDust;

    CaptureVisuals(RegionInterceptionPlugin plugin) {
        this.plugin = plugin;
    }

    /** Запускает (или перезапускает после /ri reload) отрисовку по настройкам из config.yml. */
    public void start() {
        stop();
        var cfg = plugin.getConfig();
        if (!cfg.getBoolean("visuals.enabled", true)) return;

        everyone = !"PARTICIPANTS".equalsIgnoreCase(cfg.getString("visuals.show-to", "ALL"));
        view = Math.max(8, cfg.getDouble("visuals.view-distance", 32));
        step = Math.max(0.25, cfg.getDouble("visuals.step", 1.0));
        verticalRange = Math.max(1, cfg.getInt("visuals.vertical-range", 8));
        maxPoints = Math.max(50, cfg.getInt("visuals.max-points", 600));
        float size = (float) Math.max(0.1, Math.min(4.0, cfg.getDouble("visuals.size", 1.2)));
        remainingDust = new Particle.DustOptions(color("visuals.remaining-color", "#55FF55"), size);
        capturedDust = new Particle.DustOptions(color("visuals.captured-color", "#FF5555"), size);

        long interval = Math.max(1, cfg.getInt("visuals.interval-ticks", 10));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, interval, interval);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private Color color(String path, String def) {
        String hex = plugin.getConfig().getString(path, def);
        try {
            return Color.fromRGB(Integer.parseInt(hex.replace("#", "").trim(), 16));
        } catch (Exception e) {
            return Color.fromRGB(Integer.parseInt(def.substring(1), 16));
        }
    }

    private void tick() {
        for (Capture c : new ArrayList<>(plugin.captures().all())) {
            World w = Bukkit.getWorld(c.worldId);
            if (w == null || w.getPlayers().isEmpty()) continue;

            ProtectedRegion r = plugin.captures().targetRegion(c);
            if (r == null || r.getType() != RegionType.CUBOID) continue;

            BlockVector3 mn = r.getMinimumPoint();
            BlockVector3 mx = r.getMaximumPoint();
            double minX = mn.x(), minY = mn.y(), minZ = mn.z();
            double maxX = mx.x() + 1, maxY = mx.y() + 1, maxZ = mx.z() + 1;

            double[] remaining = {minX, minY, minZ, maxX, maxY, maxZ};
            double[] captured = null;
            if (c.stage > 0) {
                int s = c.stage;
                captured = switch (c.side) {
                    case WEST -> new double[]{minX - s, minY, minZ, minX, maxY, maxZ};
                    case EAST -> new double[]{maxX, minY, minZ, maxX + s, maxY, maxZ};
                    case NORTH -> new double[]{minX, minY, minZ - s, maxX, maxY, minZ};
                    case SOUTH -> new double[]{minX, minY, maxZ, maxX, maxY, maxZ + s};
                };
            }

            Set<UUID> participants = null;
            if (!everyone) {
                participants = new HashSet<>(plugin.captures().defenders(c));
                participants.add(c.owner);
            }

            for (Player p : w.getPlayers()) {
                if (participants != null && !participants.contains(p.getUniqueId())) continue;
                Location l = p.getLocation();
                // быстрая проверка: игрок в пределах видимости от области захвата
                double ex = view + (captured != null ? c.stage : 0);
                if (l.getX() < minX - ex || l.getX() > maxX + ex
                        || l.getZ() < minZ - ex || l.getZ() > maxZ + ex) continue;

                drawBox(p, remaining, remainingDust);
                if (captured != null) drawBox(p, captured, capturedDust);
            }
        }
    }

    private void drawBox(Player p, double[] b, Particle.DustOptions dust) {
        double x1 = b[0], y1 = b[1], z1 = b[2], x2 = b[3], y2 = b[4], z2 = b[5];
        double py = p.getLocation().getY();
        double lo = Math.max(y1, py - verticalRange);
        double hi = Math.min(y2, py + verticalRange);
        if (lo > hi) return;

        int[] budget = {maxPoints};

        // вертикальные рёбра (только рядом с игроком по высоте)
        line(p, dust, x1, lo, z1, x1, hi, z1, budget);
        line(p, dust, x2, lo, z1, x2, hi, z1, budget);
        line(p, dust, x1, lo, z2, x1, hi, z2, budget);
        line(p, dust, x2, lo, z2, x2, hi, z2, budget);

        // горизонтальные контуры: на уровне игрока и на верхней/нижней границе, если они рядом
        List<Double> levels = new ArrayList<>();
        levels.add(Math.max(lo, Math.min(hi, py + 1)));
        if (y1 >= lo) levels.add(y1);
        if (y2 <= hi) levels.add(y2);
        for (double y : levels) {
            line(p, dust, x1, y, z1, x2, y, z1, budget);
            line(p, dust, x1, y, z2, x2, y, z2, budget);
            line(p, dust, x1, y, z1, x1, y, z2, budget);
            line(p, dust, x2, y, z1, x2, y, z2, budget);
        }
    }

    private void line(Player p, Particle.DustOptions dust,
                      double ax, double ay, double az, double bx, double by, double bz, int[] budget) {
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) return;

        int n = (int) Math.ceil(len / step);
        Location pl = p.getLocation();
        double maxDistSq = view * view;
        for (int i = 0; i <= n && budget[0] > 0; i++) {
            double t = (double) i / n;
            double x = ax + dx * t, y = ay + dy * t, z = az + dz * t;
            double ddx = x - pl.getX(), ddy = y - pl.getY(), ddz = z - pl.getZ();
            if (ddx * ddx + ddy * ddy + ddz * ddz > maxDistSq) continue;
            p.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust);
            budget[0]--;
        }
    }
}
