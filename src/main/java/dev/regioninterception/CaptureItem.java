package dev.regioninterception;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/** Предмет-блок захвата. Помечается значением в PersistentDataContainer. */
public final class CaptureItem {

    private final RegionInterceptionPlugin plugin;
    private final NamespacedKey key;
    private Material material = Material.CRYING_OBSIDIAN;

    CaptureItem(RegionInterceptionPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "capture_block");
        reload();
    }

    public void reload() {
        String name = plugin.getConfig().getString("capture-block.material", "CRYING_OBSIDIAN");
        Material m = Material.matchMaterial(name);
        if (m == null || !m.isBlock() || m.isAir()) {
            plugin.getLogger().warning("capture-block.material: '" + name
                    + "' не является блоком, используется CRYING_OBSIDIAN");
            m = Material.CRYING_OBSIDIAN;
        }
        material = m;
    }

    public Material material() { return material; }

    /** viewer может быть null (для PlaceholderAPI). */
    public ItemStack create(Player viewer) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        String name = plugin.getConfig().getString("capture-block.name", "<red>Блок захвата");
        meta.displayName(TextFormatter.noItalic(plugin.text().parse(name, viewer)));

        List<Component> lore = new ArrayList<>();
        for (String line : plugin.getConfig().getStringList("capture-block.lore")) {
            lore.add(TextFormatter.noItalic(plugin.text().parse(line, viewer)));
        }
        if (!lore.isEmpty()) meta.lore(lore);

        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isCaptureItem(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return false;
        return stack.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }
}
