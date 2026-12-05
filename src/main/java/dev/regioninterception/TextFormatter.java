package dev.regioninterception;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.OfflinePlayer;

/** MiniMessage + PlaceholderAPI. */
public final class TextFormatter {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final boolean papi;

    TextFormatter(boolean papi) {
        this.papi = papi;
    }

    public boolean papiEnabled() { return papi; }

    /** viewer может быть null — тогда PlaceholderAPI не применяется. */
    public Component parse(String raw, OfflinePlayer viewer, TagResolver... resolvers) {
        if (raw == null) return Component.empty();
        if (papi && viewer != null) {
            raw = PapiHook.apply(viewer, raw);
        }
        return MM.deserialize(raw, resolvers);
    }

    /** Для названий и описаний предметов: убирает курсив по умолчанию. */
    public static Component noItalic(Component c) {
        return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
