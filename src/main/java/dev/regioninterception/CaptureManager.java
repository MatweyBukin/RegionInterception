package dev.regioninterception;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.domains.DefaultDomain;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.managers.RemovalStrategy;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Вся логика захватов: создание, оплата, переход между этапами, сохранение. */
public final class CaptureManager {

    record Requirement(Material material, int min, int max, double weight) {}

    record BlockKey(UUID world, int x, int y, int z) {
        static BlockKey of(Block b) {
            return new BlockKey(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
        }
        static BlockKey of(Capture c) {
            return new BlockKey(c.worldId, c.x, c.y, c.z);
        }
    }

    private final RegionInterceptionPlugin plugin;
    private final Map<BlockKey, Capture> captures = new HashMap<>();
    private final Random random = new Random();
    private boolean dirty;
    private long lastSave = System.currentTimeMillis();

    CaptureManager(RegionInterceptionPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------ доступ

    /** Все активные захваты (только для чтения). */
    public Collection<Capture> all() {
        return Collections.unmodifiableCollection(captures.values());
    }

    /** Находится ли блок в уже захваченных слоях этого игрока. */
    public boolean inOwnLayer(Player p, Block b) {
        for (Capture c : captures.values()) {
            if (c.stage <= 0 || !c.owner.equals(p.getUniqueId())
                    || !c.worldId.equals(b.getWorld().getUID())) continue;
            ProtectedRegion r = targetRegion(c);
            if (r == null || r.getType() != RegionType.CUBOID) continue;
            int[] s = RegionUtil.slab(r, c.side, c.stage);
            if (s != null
                    && b.getX() >= s[0] && b.getX() <= s[3]
                    && b.getY() >= s[1] && b.getY() <= s[4]
                    && b.getZ() >= s[2] && b.getZ() <= s[5]) {
                return true;
            }
        }
        return false;
    }

    public Capture at(Block b) {
        return captures.get(BlockKey.of(b));
    }

    public boolean isActive(Capture c) {
        return captures.get(BlockKey.of(c)) == c;
    }

    public int countOf(UUID owner) {
        int n = 0;
        for (Capture c : captures.values()) if (c.owner.equals(owner)) n++;
        return n;
    }

    /** Активный захват указанного региона (любым игроком) или null. */
    public Capture captureOf(String regionId) {
        for (Capture c : captures.values()) {
            if (c.regionId.equals(regionId)) return c;
        }
        return null;
    }

    public boolean hasDuplicate(UUID owner, String regionId, Capture.Side side) {
        for (Capture c : captures.values()) {
            if (c.owner.equals(owner) && c.regionId.equals(regionId) && c.side == side) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ создание

    public Capture create(Player player, Block block, ProtectedRegion region, Capture.Side side) {
        Capture c = new Capture(UUID.randomUUID(), block.getWorld().getUID(),
                block.getX(), block.getY(), block.getZ(),
                player.getUniqueId(), player.getName(), region.getId(), side);
        pickRequirement(c);
        BlockVector3 ps = RegionUtil.psBlock(region.getId());
        if (ps != null && RegionUtil.layersLeft(region, side, ps) == 0) {
            c.state = Capture.State.REACHED;
        } else {
            startWaiting(c);
        }
        captures.put(BlockKey.of(c), c);
        dirty = true;
        return c;
    }

    // ------------------------------------------------------------ требования

    private List<Requirement> requirements() {
        List<Requirement> list = new ArrayList<>();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("requirements.list");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(key);
                if (s == null) continue;
                Material m = Material.matchMaterial(s.getString("material", ""));
                if (m == null || !m.isItem() || m.isAir()) {
                    plugin.getLogger().warning("requirements.list." + key + ": неверный материал");
                    continue;
                }
                int min = Math.max(1, s.getInt("amount", 1));
                int max = Math.max(min, s.getInt("amount-max", min));
                double weight = Math.max(0.0001, s.getDouble("weight", 1.0));
                list.add(new Requirement(m, min, max, weight));
            }
        }
        if (list.isEmpty()) {
            plugin.getLogger().warning("В requirements.list нет корректных ресурсов, используется 10 алмазов");
            list.add(new Requirement(Material.DIAMOND, 10, 10, 1));
        }
        return list;
    }

    private void pickRequirement(Capture c) {
        List<Requirement> list = requirements();
        String mode = plugin.getConfig().getString("requirements.mode", "RANDOM");
        Requirement r;
        if ("SEQUENTIAL".equalsIgnoreCase(mode)) {
            r = list.get(c.stage % list.size());
        } else {
            double total = 0;
            for (Requirement q : list) total += q.weight();
            double roll = random.nextDouble() * total;
            r = list.get(list.size() - 1);
            for (Requirement q : list) {
                roll -= q.weight();
                if (roll <= 0) { r = q; break; }
            }
        }
        c.reqMaterial = r.material();
        c.reqAmount = r.min() + random.nextInt(r.max() - r.min() + 1);
    }

    private long randomDelayMs() {
        int min = Math.max(0, plugin.getConfig().getInt("capture.delay.min", 5));
        int max = Math.max(min, plugin.getConfig().getInt("capture.delay.max", 10));
        return (min + random.nextInt(max - min + 1)) * 1000L;
    }

    // ------------------------------------------------------------ плейсхолдеры

    public TagResolver resolvers(Capture c) {
        long remaining = c.state == Capture.State.COOLDOWN
                ? Math.max(0, (c.endTime - System.currentTimeMillis() + 999) / 1000) : 0;
        String sideName = plugin.messages().plain("sides." + c.side.name().toLowerCase());
        return TagResolver.builder()
                .resolver(Placeholder.unparsed("player", c.ownerName))
                .resolver(Placeholder.unparsed("owners", ownersString(c)))
                .resolver(Placeholder.unparsed("region", c.regionId))
                .resolver(Placeholder.unparsed("stage", String.valueOf(c.stage + 1)))
                .resolver(Placeholder.unparsed("layers", String.valueOf(c.stage)))
                .resolver(Placeholder.unparsed("timeout", timeLeft(c)))
                .resolver(Placeholder.unparsed("remaining", remainingLayers(c)))
                .resolver(Placeholder.unparsed("ps-x", psCoord(c, 0)))
                .resolver(Placeholder.unparsed("ps-y", psCoord(c, 1)))
                .resolver(Placeholder.unparsed("ps-z", psCoord(c, 2)))
                .resolver(Placeholder.component("resource", Component.translatable(c.reqMaterial.translationKey())))
                .resolver(Placeholder.unparsed("amount", String.valueOf(c.reqAmount)))
                .resolver(Placeholder.unparsed("seconds", String.valueOf(remaining)))
                .resolver(Placeholder.unparsed("delay-min", String.valueOf(plugin.getConfig().getInt("capture.delay.min", 5))))
                .resolver(Placeholder.unparsed("delay-max", String.valueOf(plugin.getConfig().getInt("capture.delay.max", 10))))
                .resolver(Placeholder.unparsed("x", String.valueOf(c.x)))
                .resolver(Placeholder.unparsed("y", String.valueOf(c.y)))
                .resolver(Placeholder.unparsed("z", String.valueOf(c.z)))
                .resolver(Placeholder.parsed("side", sideName))
                .build();
    }

    /** Начинает ожидание ресурса и запускает таймер оплаты (capture.payment-timeout). */
    private void startWaiting(Capture c) {
        c.state = Capture.State.WAITING_PAYMENT;
        long seconds = Math.max(0, plugin.getConfig().getLong("capture.payment-timeout", 600));
        c.deadline = seconds > 0 ? System.currentTimeMillis() + seconds * 1000L : 0;
        dirty = true;
    }

    private String timeLeft(Capture c) {
        if (c.state != Capture.State.WAITING_PAYMENT || c.deadline <= 0) return "∞";
        long s = Math.max(0, (c.deadline - System.currentTimeMillis() + 999) / 1000);
        return String.format("%d:%02d", s / 60, s % 60);
    }

    private void showActionbar(Capture c, World w, Block b, String key, double radius) {
        Player owner = Bukkit.getPlayer(c.owner);
        if (owner != null && owner.getWorld().equals(w)
                && owner.getLocation().distanceSquared(b.getLocation().add(0.5, 0.5, 0.5)) <= radius * radius) {
            Component msg = plugin.messages().one(key, owner, resolvers(c));
            if (msg != Component.empty()) owner.sendActionBar(msg);
        }
    }

    private String remainingLayers(Capture c) {
        ProtectedRegion r = targetRegion(c);
        BlockVector3 ps = RegionUtil.psBlock(c.regionId);
        if (r == null || ps == null) return "?";
        return String.valueOf(RegionUtil.layersLeft(r, c.side, ps));
    }

    private String psCoord(Capture c, int axis) {
        BlockVector3 ps = RegionUtil.psBlock(c.regionId);
        if (ps == null) return "?";
        return String.valueOf(axis == 0 ? ps.x() : axis == 1 ? ps.y() : ps.z());
    }

    // ------------------------------------------------------------ оповещения

    ProtectedRegion targetRegion(Capture c) {
        World w = Bukkit.getWorld(c.worldId);
        if (w == null) return null;
        RegionManager rm = RegionUtil.manager(w);
        return rm == null ? null : rm.getRegion(c.regionId);
    }

    Set<UUID> defenders(Capture c) {
        Set<UUID> set = new HashSet<>();
        ProtectedRegion r = targetRegion(c);
        if (r != null) {
            set.addAll(r.getOwners().getUniqueIds());
            set.addAll(r.getMembers().getUniqueIds());
        }
        return set;
    }

    private String ownersString(Capture c) {
        ProtectedRegion r = targetRegion(c);
        if (r == null) return "?";
        List<String> names = new ArrayList<>();
        for (UUID u : r.getOwners().getUniqueIds()) {
            String n = Bukkit.getOfflinePlayer(u).getName();
            names.add(n != null ? n : u.toString().substring(0, 8));
        }
        return names.isEmpty() ? "?" : String.join(", ", names);
    }

    private void notifyOwner(Capture c, String key, TagResolver... extra) {
        Player p = Bukkit.getPlayer(c.owner);
        if (p != null) plugin.messages().send(p, key, merge(c, extra));
    }

    private void notifyDefenders(Capture c, String key, TagResolver... extra) {
        for (UUID u : defenders(c)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) plugin.messages().send(p, key, merge(c, extra));
        }
    }

    private TagResolver merge(Capture c, TagResolver[] extra) {
        return TagResolver.builder().resolver(resolvers(c)).resolvers(extra).build();
    }

    /** Вызывается слушателем сразу после установки блока. */
    public void announceStart(Capture c) {
        notifyDefenders(c, "capture.started-defender");
        alertDefenders(c);
        if (c.state == Capture.State.REACHED) {
            notifyOwner(c, "capture.reached");
        } else {
            notifyOwner(c, "capture.stage-started");
        }
        if (plugin.getConfig().getBoolean("capture.broadcast-start", false)) {
            for (Component line : plugin.messages().lines("capture.started-broadcast", null, resolvers(c))) {
                Bukkit.broadcast(line);
            }
        }
    }

    /** Заголовок на экране и звук для онлайн-владельцев (и участников) захватываемого региона. */
    private void alertDefenders(Capture c) {
        var cfg = plugin.getConfig();
        boolean title = cfg.getBoolean("notifications.title.enabled", true);
        String sound = cfg.getString("notifications.sound", "");
        TagResolver r = resolvers(c);
        for (UUID u : defenders(c)) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) continue;
            if (title) {
                p.showTitle(Title.title(
                        plugin.messages().one("capture.title-defender", p, r),
                        plugin.messages().one("capture.subtitle-defender", p, r)));
            }
            if (sound != null && !sound.isBlank()) {
                p.playSound(p.getLocation(), sound, 1f, 1f);
            }
        }
    }

    /** При входе на сервер: предупредить игрока, если его регион сейчас захватывают. */
    public void warnOnJoin(Player player) {
        for (Capture c : new ArrayList<>(captures.values())) {
            if (defenders(c).contains(player.getUniqueId())) {
                plugin.messages().send(player, "capture.join-warning", resolvers(c));
            }
        }
    }

    // ------------------------------------------------------------ оплата

    /** Нажатие на ресурс в меню. */
    public void handleMenuClick(Player player, Capture c) {
        if (!isActive(c)) return;
        if (c.state != Capture.State.WAITING_PAYMENT) {
            plugin.messages().send(player, "capture.in-progress", resolvers(c));
            return;
        }

        PlayerInventory inv = player.getInventory();
        ItemStack[] contents = inv.getStorageContents();
        int have = 0;
        for (ItemStack it : contents) {
            if (it != null && it.getType() == c.reqMaterial) have += it.getAmount();
        }
        if (have < c.reqAmount) {
            plugin.messages().send(player, "capture.not-enough", resolvers(c));
            return;
        }

        int left = c.reqAmount;
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType() != c.reqMaterial) continue;
            int take = Math.min(left, it.getAmount());
            if (take == it.getAmount()) contents[i] = null;
            else it.setAmount(it.getAmount() - take);
            left -= take;
        }
        inv.setStorageContents(contents);

        c.state = Capture.State.COOLDOWN;
        c.deadline = 0;
        c.endTime = System.currentTimeMillis() + randomDelayMs();
        dirty = true;
        plugin.messages().send(player, "capture.accepted", resolvers(c));
    }

    // ------------------------------------------------------------ тик

    public void tick() {
        long now = System.currentTimeMillis();
        boolean actionbar = plugin.getConfig().getBoolean("capture.actionbar.enabled", true);
        double radius = plugin.getConfig().getDouble("capture.actionbar.radius", 16);

        for (Capture c : new ArrayList<>(captures.values())) {
            World w = Bukkit.getWorld(c.worldId);
            if (w == null || !w.isChunkLoaded(c.x >> 4, c.z >> 4)) continue;

            Block b = w.getBlockAt(c.x, c.y, c.z);
            if (b.getType() != plugin.captureItem().material()) {
                notifyOwner(c, "capture.cancelled");
                cancel(c, false);
                continue;
            }
            if (c.state == Capture.State.REACHED) {
                if (targetRegion(c) == null) {
                    notifyOwner(c, "capture.target-lost");
                    cancel(c, true);
                }
                continue;
            }
            if (c.state == Capture.State.WAITING_PAYMENT && c.deadline > 0) {
                if (now >= c.deadline) {
                    // ресурс не принесли вовремя: блок ломается, слои удаляются, регион восстанавливается
                    notifyOwner(c, "capture.timeout");
                    notifyDefenders(c, "capture.timeout-defender");
                    cancel(c, true);
                } else if (actionbar) {
                    showActionbar(c, w, b, "capture.actionbar-waiting", radius);
                }
                continue;
            }
            if (c.state != Capture.State.COOLDOWN) continue;

            if (now >= c.endTime) {
                advance(c, w);
            } else if (actionbar) {
                Player owner = Bukkit.getPlayer(c.owner);
                if (owner != null && owner.getWorld().equals(w)
                        && owner.getLocation().distanceSquared(b.getLocation().add(0.5, 0.5, 0.5)) <= radius * radius) {
                    Component msg = plugin.messages().one("capture.actionbar", owner, resolvers(c));
                    if (msg != Component.empty()) owner.sendActionBar(msg);
                }
            }
        }

        if (dirty && now - lastSave > 30_000L) save();
    }

    // ------------------------------------------------------------ переход на этап

    private void advance(Capture c, World w) {
        RegionManager rm = RegionUtil.manager(w);
        ProtectedRegion target = rm == null ? null : rm.getRegion(c.regionId);
        if (target == null || target.getType() != RegionType.CUBOID) {
            notifyOwner(c, "capture.target-lost");
            cancel(c, true);
            return;
        }

        BlockVector3 min = target.getMinimumPoint();
        BlockVector3 max = target.getMaximumPoint();
        int minX = min.x(), minY = min.y(), minZ = min.z();
        int maxX = max.x(), maxY = max.y(), maxZ = max.z();

        // новые границы региона и границы забираемого слоя
        int nMinX = minX, nMaxX = maxX, nMinZ = minZ, nMaxZ = maxZ;
        int lMinX = minX, lMaxX = maxX, lMinZ = minZ, lMaxZ = maxZ;
        switch (c.side) {
            case WEST -> { nMinX = minX + 1; lMaxX = minX; }
            case EAST -> { nMaxX = maxX - 1; lMinX = maxX; }
            case NORTH -> { nMinZ = minZ + 1; lMaxZ = minZ; }
            case SOUTH -> { nMaxZ = maxZ - 1; lMinZ = maxZ; }
        }

        boolean ok = nMinX <= nMaxX && nMinZ <= nMaxZ;
        BlockVector3 ps = RegionUtil.psBlock(c.regionId);
        if (ok && ps != null) {
            // блок ProtectionStones должен остаться внутри региона
            ok = ps.x() >= nMinX && ps.x() <= nMaxX
                    && ps.z() >= nMinZ && ps.z() <= nMaxZ;
        }
        if (!ok) {
            reach(c);
            return;
        }

        // Уменьшаем регион (границы у WorldGuard неизменяемы — пересоздаём с тем же id)
        ProtectedCuboidRegion shrunk = new ProtectedCuboidRegion(target.getId(),
                BlockVector3.at(nMinX, minY, nMinZ), BlockVector3.at(nMaxX, maxY, nMaxZ));
        shrunk.copyFrom(target);
        rm.addRegion(shrunk);

        // Отдаём слой захватчику
        if (plugin.getConfig().getBoolean("capture.captured-layer.create-region", true)) {
            String prefix = plugin.getConfig().getString("capture.captured-layer.region-prefix", "ri_");
            String base = (prefix + c.ownerName + "_" + (c.stage + 1)).toLowerCase();
            String id = base;
            int n = 1;
            while (rm.hasRegion(id)) id = base + "_" + (n++);
            try {
                ProtectedCuboidRegion layer = new ProtectedCuboidRegion(id,
                        BlockVector3.at(lMinX, minY, lMinZ), BlockVector3.at(lMaxX, maxY, lMaxZ));
                layer.getOwners().addPlayer(c.owner);
                layer.setPriority(target.getPriority());
                rm.addRegion(layer);
                c.layerIds.add(id);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Не удалось создать регион слоя '" + id + "': " + ex.getMessage());
            }
        }

        c.stage++;
        dirty = true;

        // 1) слой открыт игроку, 2) защитники узнают о потере слоя
        notifyOwner(c, "capture.layer-opened");
        notifyDefenders(c, "capture.layer-lost");

        // Граница дошла до блока региона — теперь его можно сломать и забрать регион
        if (ps != null && RegionUtil.layersLeft(shrunk, c.side, ps) == 0) {
            reach(c);
            return;
        }

        pickRequirement(c);
        startWaiting(c);
        notifyOwner(c, "capture.stage-started"); // начался следующий этап
    }

    private void reach(Capture c) {
        c.state = Capture.State.REACHED;
        c.deadline = 0;
        dirty = true;
        notifyOwner(c, "capture.reached");
        notifyDefenders(c, "capture.reached-defender");
    }

    /** Ищет захват в состоянии REACHED, у которого блок региона PS находится в данной позиции. */
    public Capture findReachedByPsBlock(Block b) {
        for (Capture c : captures.values()) {
            if (c.state != Capture.State.REACHED || !c.worldId.equals(b.getWorld().getUID())) continue;
            BlockVector3 ps = RegionUtil.psBlock(c.regionId);
            if (ps != null && ps.x() == b.getX() && ps.y() == b.getY() && ps.z() == b.getZ()) return c;
        }
        return null;
    }

    /** Игрок сломал блок региона — регион переходит к нему. */
    public void claimRegion(Capture c, Player player) {
        ProtectedRegion r = targetRegion(c);
        if (r == null) {
            notifyOwner(c, "capture.target-lost");
            cancel(c, true);
            return;
        }
        notifyDefenders(c, "capture.region-lost");

        DefaultDomain owners = new DefaultDomain();
        owners.addPlayer(c.owner);
        r.setOwners(owners);
        r.setMembers(new DefaultDomain());

        // Регионы-слои захватчика больше не нужны — удаляем их
        World w = Bukkit.getWorld(c.worldId);
        RegionManager rm = w == null ? null : RegionUtil.manager(w);
        if (rm != null) {
            for (String id : c.layerIds) {
                rm.removeRegion(id, RemovalStrategy.UNSET_PARENT_IN_CHILDREN);
            }
        }

        notifyOwner(c, "capture.region-claimed");
        remove(c, true);
    }

    /**
     * Отмена захвата: слои-регионы захватчика удаляются, а захватываемый регион
     * (WorldGuard/ProtectionStones) возвращается к прежним границам.
     */
    public void cancel(Capture c, boolean removeBlock) {
        boolean hadLayers = c.stage > 0;
        rollback(c);
        if (hadLayers) notifyDefenders(c, "capture.restored-defender");
        remove(c, removeBlock);
    }

    private void rollback(Capture c) {
        World w = Bukkit.getWorld(c.worldId);
        RegionManager rm = w == null ? null : RegionUtil.manager(w);
        if (rm == null) return;

        for (String id : c.layerIds) {
            rm.removeRegion(id, RemovalStrategy.UNSET_PARENT_IN_CHILDREN);
        }
        c.layerIds.clear();

        ProtectedRegion target = rm.getRegion(c.regionId);
        if (target == null || target.getType() != RegionType.CUBOID || c.stage <= 0) return;

        // Возвращаем снятые слои со стороны захвата (регион мог меняться с других сторон)
        BlockVector3 mn = target.getMinimumPoint();
        BlockVector3 mx = target.getMaximumPoint();
        int minX = mn.x(), minZ = mn.z(), maxX = mx.x(), maxZ = mx.z();
        switch (c.side) {
            case WEST -> minX -= c.stage;
            case EAST -> maxX += c.stage;
            case NORTH -> minZ -= c.stage;
            case SOUTH -> maxZ += c.stage;
        }
        ProtectedCuboidRegion restored = new ProtectedCuboidRegion(target.getId(),
                BlockVector3.at(minX, mn.y(), minZ), BlockVector3.at(maxX, mx.y(), maxZ));
        restored.copyFrom(target);
        rm.addRegion(restored);
        c.stage = 0;
    }

    // ------------------------------------------------------------ удаление

    public void remove(Capture c, boolean removeBlock) {
        captures.remove(BlockKey.of(c));
        dirty = true;
        if (removeBlock) {
            World w = Bukkit.getWorld(c.worldId);
            if (w != null) w.getBlockAt(c.x, c.y, c.z).setType(Material.AIR);
        }
    }

    /** Блок захвата сломали. */
    public void broken(Capture c, Player breaker) {
        TagResolver who = Placeholder.unparsed("breaker", breaker != null ? breaker.getName() : "?");
        notifyOwner(c, "capture.broken", who);
        notifyDefenders(c, "capture.broken", who);

        if (plugin.getConfig().getBoolean("capture.drop-item-on-break", false)) {
            World w = Bukkit.getWorld(c.worldId);
            if (w != null) {
                w.dropItemNaturally(w.getBlockAt(c.x, c.y, c.z).getLocation().add(0.5, 0.5, 0.5),
                        plugin.captureItem().create(Bukkit.getPlayer(c.owner)));
            }
        }
        cancel(c, false);
    }

    // ------------------------------------------------------------ сохранение

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Capture c : captures.values()) {
            ConfigurationSection s = y.createSection("captures." + c.id);
            s.set("world", c.worldId.toString());
            s.set("x", c.x);
            s.set("y", c.y);
            s.set("z", c.z);
            s.set("owner", c.owner.toString());
            s.set("owner-name", c.ownerName);
            s.set("region", c.regionId);
            s.set("side", c.side.name());
            s.set("stage", c.stage);
            s.set("state", c.state.name());
            s.set("end-time", c.endTime);
            s.set("deadline", c.deadline);
            s.set("req-material", c.reqMaterial.name());
            s.set("req-amount", c.reqAmount);
            s.set("layers", c.layerIds);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "captures.yml"));
            dirty = false;
            lastSave = System.currentTimeMillis();
        } catch (IOException e) {
            plugin.getLogger().warning("Не удалось сохранить captures.yml: " + e.getMessage());
        }
    }

    public void load() {
        File f = new File(plugin.getDataFolder(), "captures.yml");
        if (!f.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        ConfigurationSection root = y.getConfigurationSection("captures");
        if (root == null) return;

        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null) continue;
            try {
                Capture c = new Capture(UUID.fromString(key),
                        UUID.fromString(Objects.requireNonNull(s.getString("world"))),
                        s.getInt("x"), s.getInt("y"), s.getInt("z"),
                        UUID.fromString(Objects.requireNonNull(s.getString("owner"))),
                        s.getString("owner-name", "?"),
                        Objects.requireNonNull(s.getString("region")),
                        Capture.Side.valueOf(s.getString("side", "WEST")));
                c.stage = s.getInt("stage");
                c.state = Capture.State.valueOf(s.getString("state", "WAITING_PAYMENT"));
                c.endTime = s.getLong("end-time");
                c.deadline = s.getLong("deadline", 0);
                // после рестарта даём минимум минуту, чтобы захватчик успел зайти
                if (c.state == Capture.State.WAITING_PAYMENT && c.deadline > 0) {
                    c.deadline = Math.max(c.deadline, System.currentTimeMillis() + 60_000L);
                }
                Material m = Material.matchMaterial(s.getString("req-material", "DIAMOND"));
                c.reqMaterial = m != null ? m : Material.DIAMOND;
                c.reqAmount = Math.max(1, s.getInt("req-amount", 1));
                c.layerIds.addAll(s.getStringList("layers"));
                captures.put(BlockKey.of(c), c);
            } catch (Exception ex) {
                plugin.getLogger().warning("Пропущен повреждённый захват " + key + ": " + ex.getMessage());
            }
        }
        plugin.getLogger().info("Загружено активных захватов: " + captures.size());
    }
}
