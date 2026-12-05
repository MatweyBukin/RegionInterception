package dev.regioninterception;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.OfflinePlayer;

/** Отдельный класс, чтобы PlaceholderAPI загружался только если он установлен. */
final class PapiHook {
    private PapiHook() {}

    static String apply(OfflinePlayer player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }
}
