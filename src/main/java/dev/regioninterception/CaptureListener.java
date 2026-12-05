package dev.regioninterception;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.List;

public final class CaptureListener implements Listener {

    private final RegionInterceptionPlugin plugin;

    public CaptureListener(RegionInterceptionPlugin plugin) {
        this.plugin = plugin;
    }

    private CaptureManager captures() { return plugin.captures(); }

    /** capture.protect-block: блок захвата защищён от всех, кроме захватчика. */
    private boolean protect() {
        return plugin.getConfig().getBoolean("capture.protect-block", true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) captures().warnOnJoin(p);
        }, 40L);
    }

    // ------------------------------------------------------------ установка

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlace(BlockPlaceEvent e) {
        if (!plugin.captureItem().isCaptureItem(e.getItemInHand())) return;

        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        FileConfiguration cfg = plugin.getConfig();

        if (!p.hasPermission("regioninterception.capture")) {
            deny(e, p, "placement.no-permission");
            return;
        }
        List<String> worlds = cfg.getStringList("placement.allowed-worlds");
        if (!worlds.isEmpty() && !worlds.contains(b.getWorld().getName())) {
            deny(e, p, "placement.world-disabled");
            return;
        }
        int limit = cfg.getInt("placement.max-active-per-player", 1);
        if (limit > 0 && captures().countOf(p.getUniqueId()) >= limit) {
            deny(e, p, "placement.limit");
            return;
        }

        RegionUtil.Scan scan = RegionUtil.scan(b.getWorld(), b, p.getUniqueId());

        if (scan.region() == null) {
            deny(e, p, scan.ownNearby() ? "placement.own-region" : "placement.no-region");
            return;
        }
        // Если установку обычного блока здесь запретила защита — захват тоже не начинаем
        if (e.isCancelled()) return;

        // Один регион — один блок захвата
        Capture existing = captures().captureOf(scan.region().getId());
        if (existing != null) {
            deny(e, p, existing.owner.equals(p.getUniqueId())
                    ? "placement.duplicate" : "placement.already-captured");
            return;
        }

        Capture c = captures().create(p, b, scan.region(), scan.side());
        captures().announceStart(c);
    }

    private void deny(BlockPlaceEvent e, Player p, String key) {
        e.setCancelled(true);
        plugin.messages().send(p, key);
    }

    // ------------------------------------------------------------ свои слои

    /** В уже захваченных слоях игрок может ломать и ставить блоки, даже если защита это отменила. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onOwnLayerBreak(BlockBreakEvent e) {
        if (e.isCancelled() && captures().inOwnLayer(e.getPlayer(), e.getBlock())) {
            e.setCancelled(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onOwnLayerPlace(BlockPlaceEvent e) {
        if (plugin.captureItem().isCaptureItem(e.getItemInHand())) return; // обрабатывается в onPlace
        if (e.isCancelled() && captures().inOwnLayer(e.getPlayer(), e.getBlockPlaced())) {
            e.setCancelled(false);
            e.setBuild(true);
        }
    }

    // ------------------------------------------------------------ ПКМ по блоку

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Block b = e.getClickedBlock();
        if (b == null) return;
        Capture c = captures().at(b);
        if (c == null) return;

        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);

        Player p = e.getPlayer();
        if (plugin.getConfig().getBoolean("menu.only-owner", true) && !p.getUniqueId().equals(c.owner)) {
            plugin.messages().send(p, "capture.not-owner", captures().resolvers(c));
            return;
        }
        if (c.state == Capture.State.REACHED) {
            plugin.messages().send(p, "capture.reached-hint", captures().resolvers(c));
            return;
        }
        if (c.state == Capture.State.COOLDOWN) {
            plugin.messages().send(p, "capture.in-progress", captures().resolvers(c));
            return;
        }
        p.openInventory(new CaptureMenu(plugin, p, c).getInventory());
    }

    // ------------------------------------------------------------ меню

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof CaptureMenu menu)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
        if (e.getRawSlot() != CaptureMenu.SLOT) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;

        captures().handleMenuClick(p, menu.capture());
        // закрываем меню на следующем тике (и при успехе, и при нехватке ресурсов)
        Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof CaptureMenu) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------ поломка / защита

    /**
     * Захватчик ломает блок региона ProtectionStones, до которого дошёл захват:
     * отменяем обычную поломку (чтобы PS не удалил регион) и передаём регион игроку.
     * LOWEST — чтобы сработать раньше защиты и ProtectionStones.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onRegionBlockBreak(BlockBreakEvent e) {
        Capture c = captures().findReachedByPsBlock(e.getBlock());
        if (c == null || !e.getPlayer().getUniqueId().equals(c.owner)) return;
        e.setCancelled(true);
        captures().claimRegion(c, e.getPlayer());
    }

    /** Блок захвата не должен дропать сам себя как обычный блок. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreakPrepare(BlockBreakEvent e) {
        if (captures().at(e.getBlock()) != null) e.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Capture c = captures().at(e.getBlock());
        if (c != null) captures().broken(c, e.getPlayer());
    }

    /** Ломать блок захвата может только захватчик (если включена защита). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBreakProtect(BlockBreakEvent e) {
        if (!protect()) return;
        Capture c = captures().at(e.getBlock());
        if (c == null || e.getPlayer().getUniqueId().equals(c.owner)) return;
        e.setCancelled(true);
        plugin.messages().send(e.getPlayer(), "capture.protected", captures().resolvers(c));
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (protect()) e.blockList().removeIf(b -> captures().at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (protect()) e.blockList().removeIf(b -> captures().at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (protect() && captures().at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        if (protect() && captures().at(e.getBlock()) != null) e.setCancelled(true);
    }

    /** Жидкости (вода, лава) не должны сносить блок захвата. */
    @EventHandler(ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent e) {
        if (protect() && captures().at(e.getToBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent e) {
        if (protect() && captures().at(e.getBlock()) != null) e.setCancelled(true);
    }

    /** Эндермены, визеры, падающие блоки, зомби и другие мобы, меняющие блоки. */
    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        if (protect() && captures().at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!protect()) return;
        for (Block b : e.getBlocks()) {
            if (captures().at(b) != null) { e.setCancelled(true); return; }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!protect()) return;
        for (Block b : e.getBlocks()) {
            if (captures().at(b) != null) { e.setCancelled(true); return; }
        }
    }
}
