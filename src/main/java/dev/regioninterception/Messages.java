package dev.regioninterception;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Загрузка и отправка сообщений из messages.yml. */
public final class Messages {

    private final RegionInterceptionPlugin plugin;
    private YamlConfiguration cfg;

    Messages(RegionInterceptionPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) plugin.saveResource("messages.yml", false);
        cfg = YamlConfiguration.loadConfiguration(file);
        // Недостающие ключи берём из встроенного файла
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                cfg.setDefaults(YamlConfiguration.loadConfiguration(
                        new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (IOException ignored) {
        }
    }

    private List<String> raw(String key) {
        if (cfg.isList(key)) return cfg.getStringList(key);
        String s = cfg.getString(key);
        if (s == null) return List.of("<red>[RegionInterception] Нет сообщения: " + key);
        return s.isBlank() ? List.of() : List.of(s);
    }

    /** Простая строка без разбора (первая строка ключа). */
    public String plain(String key) {
        List<String> l = raw(key);
        return l.isEmpty() ? "" : l.get(0);
    }

    private TagResolver merged(TagResolver[] extra) {
        return TagResolver.builder()
                .resolver(Placeholder.parsed("prefix", cfg.getString("prefix", "")))
                .resolvers(extra)
                .build();
    }

    public List<Component> lines(String key, OfflinePlayer viewer, TagResolver... extra) {
        TagResolver r = merged(extra);
        List<Component> out = new ArrayList<>();
        for (String line : raw(key)) {
            out.add(plugin.text().parse(line, viewer, r));
        }
        return out;
    }

    public Component one(String key, OfflinePlayer viewer, TagResolver... extra) {
        List<Component> l = lines(key, viewer, extra);
        return l.isEmpty() ? Component.empty() : l.get(0);
    }

    public void send(CommandSender to, String key, TagResolver... extra) {
        OfflinePlayer viewer = to instanceof Player p ? p : null;
        for (Component c : lines(key, viewer, extra)) {
            to.sendMessage(c);
        }
    }
}
