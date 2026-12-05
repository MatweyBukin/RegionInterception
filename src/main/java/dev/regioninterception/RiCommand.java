package dev.regioninterception;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class RiCommand implements TabExecutor {

    private final RegionInterceptionPlugin plugin;

    public RiCommand(RegionInterceptionPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            plugin.messages().send(sender, "command.usage");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "get" -> get(sender, args);
            case "reload" -> {
                if (!sender.hasPermission("regioninterception.admin")) {
                    plugin.messages().send(sender, "command.no-permission");
                    return true;
                }
                plugin.reload();
                plugin.messages().send(sender, "command.reloaded");
            }
            default -> plugin.messages().send(sender, "command.usage");
        }
        return true;
    }

    private void get(CommandSender sender, String[] args) {
        Player target;
        boolean other = args.length >= 2;
        if (other) {
            if (!sender.hasPermission("regioninterception.admin")) {
                plugin.messages().send(sender, "command.no-permission");
                return;
            }
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                plugin.messages().send(sender, "command.player-not-found",
                        Placeholder.unparsed("name", args[1]));
                return;
            }
        } else {
            if (!(sender instanceof Player p)) {
                plugin.messages().send(sender, "command.player-only");
                return;
            }
            if (!p.hasPermission("regioninterception.get")) {
                plugin.messages().send(sender, "command.no-permission");
                return;
            }
            target = p;
        }

        ItemStack item = plugin.captureItem().create(target);
        Map<Integer, ItemStack> left = target.getInventory().addItem(item);
        for (ItemStack rest : left.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), rest);
        }
        if (!left.isEmpty()) plugin.messages().send(target, "command.inventory-full");

        if (other) {
            plugin.messages().send(sender, "command.given-other",
                    Placeholder.unparsed("name", target.getName()));
        }
        plugin.messages().send(target, "command.given");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("get");
            if (sender.hasPermission("regioninterception.admin")) out.add("reload");
            out.removeIf(s -> !s.startsWith(args[0].toLowerCase(Locale.ROOT)));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("get")
                && sender.hasPermission("regioninterception.admin")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }
}
