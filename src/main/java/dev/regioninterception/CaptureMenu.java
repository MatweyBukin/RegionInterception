package dev.regioninterception;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** Меню блока захвата: в центре лежит запрашиваемый ресурс. */
public final class CaptureMenu implements InventoryHolder {

    public static final int SLOT = 13;

    private final Capture capture;
    private final Inventory inventory;

    public CaptureMenu(RegionInterceptionPlugin plugin, Player viewer, Capture capture) {
        this.capture = capture;
        Messages m = plugin.messages();
        TagResolver r = plugin.captures().resolvers(capture);

        inventory = Bukkit.createInventory(this, 27, m.one("menu.title", viewer, r));

        Material fillerMat = Material.matchMaterial(
                plugin.getConfig().getString("menu.filler-material", "BLACK_STAINED_GLASS_PANE"));
        if (fillerMat == null || !fillerMat.isItem() || fillerMat.isAir()) {
            fillerMat = Material.BLACK_STAINED_GLASS_PANE;
        }
        ItemStack filler = new ItemStack(fillerMat);
        ItemMeta fm = filler.getItemMeta();
        fm.displayName(Component.text(" "));
        filler.setItemMeta(fm);
        for (int i = 0; i < inventory.getSize(); i++) inventory.setItem(i, filler);

        ItemStack res = new ItemStack(capture.reqMaterial,
                Math.max(1, Math.min(capture.reqAmount, capture.reqMaterial.getMaxStackSize())));
        ItemMeta meta = res.getItemMeta();
        meta.displayName(TextFormatter.noItalic(m.one("menu.item-name", viewer, r)));
        List<Component> lore = new ArrayList<>();
        for (Component line : m.lines("menu.item-lore", viewer, r)) {
            lore.add(TextFormatter.noItalic(line));
        }
        meta.lore(lore);
        res.setItemMeta(meta);
        inventory.setItem(SLOT, res);
    }

    public Capture capture() { return capture; }

    @Override
    public Inventory getInventory() { return inventory; }
}
