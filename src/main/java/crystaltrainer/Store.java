package crystaltrainer;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/** data.yml: per-player build, layouts, toggles and stats. Saved every minute when changed. */
final class Store {
    private final File file;
    private final Logger log;
    private final YamlConfiguration yaml;
    private boolean dirty;

    /** A data.yml that can't be parsed is kept as data.yml.broken-<time> instead of being saved over. */
    Store(File file, Logger log) throws IOException {
        this.file = file;
        this.log = log;
        YamlConfiguration y = new YamlConfiguration();
        if (file.exists()) {
            try {
                y.load(file);
            } catch (InvalidConfigurationException e) {
                File aside = new File(file.getPath() + ".broken-" + System.currentTimeMillis());
                Files.move(file.toPath(), aside.toPath());
                log.severe("data.yml can't be read, so stats, money and custom kits start empty. The old file is kept as " + aside.getName());
                y = new YamlConfiguration();
            }
        }
        this.yaml = y;
    }

    ConfigurationSection p(UUID id) {
        ConfigurationSection s = yaml.getConfigurationSection("players." + id);
        return s != null ? s : yaml.createSection("players." + id);
    }

    ConfigurationSection p(Player pl) {
        ConfigurationSection s = p(pl.getUniqueId());
        if (!pl.getName().equals(s.getString("name"))) s.set("name", pl.getName());
        return s;
    }

    ConfigurationSection players() {
        ConfigurationSection s = yaml.getConfigurationSection("players");
        return s != null ? s : yaml.createSection("players");
    }

    void add(UUID id, String key, int n) {
        ConfigurationSection s = p(id);
        s.set(key, s.getInt(key) + n);
        dirty = true;
    }

    void dirty() {
        dirty = true;
    }

    void saveIfDirty() {
        if (dirty) save();
    }

    void save() {
        try {
            file.getParentFile().mkdirs();
            // write a copy first, so a crash mid-save leaves the old file whole
            File tmp = new File(file.getPath() + ".tmp");
            yaml.save(tmp);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            log.log(Level.WARNING, "Could not save data.yml", e);
        }
    }
}
