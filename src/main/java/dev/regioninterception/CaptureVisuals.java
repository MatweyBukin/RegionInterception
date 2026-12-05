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
 * Визуальный отклик захвата: грани захваченных слоёв обводятся красными частицами,
 * грани оставшегося региона — зелёными. На общей границе преобладают красные.
 * В финальной стадии красным также обводится блок региона.
 */
public final class CaptureVisuals {

    private static final double EPS = 0.01;
    private static final List<double[]> NONE = List.of();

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
            // граница бокса = внешние грани крайних блоков (максимум + 1)
            double[] remaining = {mn.x(), mn.y(), mn.z(), mx.x() + 1, mx.y() + 1, mx.z() + 1};

            // красные области: захваченные слои (+ блок региона в финальной стадии)
            List<double[]> red = new ArrayList<>();
            int[] s = RegionUtil.slab(r, c.side, c.stage);
            if (s != null) {
                red.add(new double[]{s[0], s[1], s[2], s[3] + 1, s[4] + 1, s[5] + 1});
            }
            if (c.state == Capture.State.REACHED) {
                BlockVector3 ps = RegionUtil.psBlock(c.regionId);
                if (ps != null) {
                    red.add(new double[]{ps.x(), ps.y(), ps.z(), ps.x() + 1, ps.y() + 1, ps.z() + 1});
                }
            }

            Set<UUID> participants = null;
            if (!everyone) {
                participants = new HashSet<>(plugin.captures().defenders(c));
                participants.add(c.owner);
            }

            double ex = view + c.stage;
            for (Player p : w.getPlayers()) {
                if (participants != null && !participants.contains(p.getUniqueId())) continue;
                Location l = p.getLocation();
                if (l.getX() < remaining[0] - ex || l.getX() > remaining[3] + ex
                        || l.getZ() < remaining[2] - ex || l.getZ() > remaining[5] + ex) continue;

                // зелёный рисуем без точек, попадающих в красные области — там преобладает красный
                drawEdges(p, remaining, remainingDust, red);
                for (double[] box : red) drawEdges(p, box, capturedDust, NONE);
            }
        }
    }

    /** Рисует только рёбра бокса (12 рёбер); вертикальные ограничены высотой вокруг игрока. */
    private void drawEdges(Player p, double[] b, Particle.DustOptions dust, List<double[]> exclude) {
        double x1 = b[0], y1 = b[1], z1 = b[2], x2 = b[3], y2 = b[4], z2 = b[5];
        double py = p.getLocation().getY();
        double lo = Math.max(y1, py - verticalRange);
        double hi = Math.min(y2, py + verticalRange);
        if (lo > hi) return;

        int[] budget = {maxPoints};

        // 4 вертикальных ребра
        line(p, dust, x1, lo, z1, x1, hi, z1, budget, exclude);
        line(p, dust, x2, lo, z1, x2, hi, z1, budget, exclude);
        line(p, dust, x1, lo, z2, x1, hi, z2, budget, exclude);
        line(p, dust, x2, lo, z2, x2, hi, z2, budget, exclude);

        // горизонтальные рёбра — только нижняя и верхняя грань бокса, если они рядом с игроком
        if (y1 >= lo) rectangle(p, dust, x1, x2, y1, z1, z2, budget, exclude);
        if (y2 <= hi) rectangle(p, dust, x1, x2, y2, z1, z2, budget, exclude);
    }

    private void rectangle(Player p, Particle.DustOptions dust, double x1, double x2, double y,
                           double z1, double z2, int[] budget, List<double[]> exclude) {
        line(p, dust, x1, y, z1, x2, y, z1, budget, exclude);
        line(p, dust, x1, y, z2, x2, y, z2, budget, exclude);
        line(p, dust, x1, y, z1, x1, y, z2, budget, exclude);
        line(p, dust, x2, y, z1, x2, y, z2, budget, exclude);
    }

    private void line(Player p, Particle.DustOptions dust,
                      double ax, double ay, double az, double bx, double by, double bz,
                      int[] budget, List<double[]> exclude) {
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
            if (insideAny(x, y, z, exclude)) continue;
            p.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust);
            budget[0]--;
        }
    }

    private static boolean insideAny(double x, double y, double z, List<double[]> boxes) {
        for (double[] b : boxes) {
            if (x >= b[0] - EPS && x <= b[3] + EPS
                    && y >= b[1] - EPS && y <= b[4] + EPS
                    && z >= b[2] - EPS && z <= b[5] + EPS) return true;
        }
        return false;
    }
}
