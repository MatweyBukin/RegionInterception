package dev.regioninterception;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;

public final class RegionInterceptionPlugin extends JavaPlugin {

    private TextFormatter text;
    private Messages messages;
    private CaptureItem captureItem;
    private CaptureManager captures;
    private BukkitTask ticker;
    private CaptureVisuals visuals;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "messages.yml").exists()) {
            saveResource("messages.yml", false);
        }

        text = new TextFormatter(getServer().getPluginManager().isPluginEnabled("PlaceholderAPI"));
        messages = new Messages(this);
        captureItem = new CaptureItem(this);
        captures = new CaptureManager(this);
        captures.load();

        getServer().getPluginManager().registerEvents(new CaptureListener(this), this);

        RiCommand command = new RiCommand(this);
        var ri = getCommand("ri");
        if (ri != null) {
            ri.setExecutor(command);
            ri.setTabCompleter(command);
        }

        visuals = new CaptureVisuals(this);
        visuals.start();

        ticker = getServer().getScheduler().runTaskTimer(this, captures::tick, 20L, 20L);
        getLogger().info("RegionInterception включён. PlaceholderAPI: "
                + (text.papiEnabled() ? "да" : "нет"));
    }

    @Override
    public void onDisable() {
        if (ticker != null) ticker.cancel();
        if (visuals != null) visuals.stop();
        if (captures != null) captures.save();
    }

    public void reload() {
        reloadConfig();
        messages.reload();
        captureItem.reload();
        visuals.start();
    }

    public TextFormatter text() { return text; }
    public Messages messages() { return messages; }
    public CaptureItem captureItem() { return captureItem; }
    public CaptureManager captures() { return captures; }
}
