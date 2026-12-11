package crystaltrainer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;

/** Crystal / respawn-anchor PvP practice server: kits, builds, parties, RTP battles, dummies. */
public final class CrystalTrainer extends JavaPlugin {
    static final MiniMessage MM = MiniMessage.miniMessage();
    static final String PREFIX = "<dark_gray>[<light_purple>CPvP</light_purple>]</dark_gray> <gray>";

    Store store;
    Kits kits;
    Combat combat;
    Arena arena;
    Dummies dummies;
    Shop shop;
    Editor editor;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        File data = new File(getDataFolder(), "data.yml");
        // a config from before this setting existed: having data.yml means it was already in use
        boolean on = getConfig().contains("practice-server", true) ? getConfig().getBoolean("practice-server") : data.exists();
        if (!on) {
            getLogger().warning("CrystalTrainer is OFF. It replaces players' inventories when they join, so only use it on a");
            getLogger().warning("server that is just for practice. If this is one, set practice-server: true in its config.yml and restart.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            store = new Store(data, getLogger());
        } catch (java.io.IOException e) {
            getLogger().severe("Couldn't read data.yml or move it aside, so CrystalTrainer is NOT running: " + e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        kits = new Kits(this);
        combat = new Combat(this);
        arena = new Arena(this);
        dummies = new Dummies(this);
        shop = new Shop(this);
        editor = new Editor(this);
        var pm = getServer().getPluginManager();
        pm.registerEvents(combat, this);
        pm.registerEvents(arena, this);
        pm.registerEvents(dummies, this);
        pm.registerEvents(shop, this);
        pm.registerEvents(editor, this);
        pm.registerEvents(new Menu.Clicks(this), this);
        Commands cmds = new Commands(this);
        for (String name : List.of("practice", "kit", "kits", "build", "autokit", "rtp", "battle", "party",
                "spawn", "stats", "top", "dummy", "shop", "bal", "eco", "queue", "duel", "buildspawn")) {
            PluginCommand c = getCommand(name);
            if (c == null) continue;
            c.setExecutor(cmds);
            c.setTabCompleter(cmds);
        }
        setupWorld();
        getServer().getScheduler().runTaskTimer(this, store::saveIfDirty, 1200L, 1200L);
        getLogger().info("Loaded " + kits.kits.size() + " kits: " + String.join(", ", kits.kits.keySet()));
    }

    @Override
    public void onDisable() {
        if (store != null) store.save();
    }

    private void setupWorld() {
        World w = world();
        w.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        w.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        w.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        w.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        w.setGameRule(GameRules.RESPAWN_RADIUS, 0);
        w.setGameRule(GameRules.SPAWN_MONSTERS, getConfig().getBoolean("spawn-monsters", false));
        double border = getConfig().getDouble("world-border", 6000);
        if (border > 0 && w.getWorldBorder().getSize() > border) {
            w.getWorldBorder().setCenter(w.getSpawnLocation());
            w.getWorldBorder().setSize(border);
        }
    }

    World world() {
        return getServer().getWorlds().get(0);
    }

    Location spawn() {
        Location l = world().getSpawnLocation();
        return new Location(l.getWorld(), l.getBlockX() + 0.5, l.getY(), l.getBlockZ() + 0.5, l.getYaw(), 0);
    }

    boolean inSafeZone(Location l) {
        Location s = world().getSpawnLocation();
        if (l.getWorld() == null || !l.getWorld().equals(s.getWorld())) return false;
        int r = getConfig().getInt("spawn-safe-radius", 24);
        double dx = l.getX() - s.getX(), dz = l.getZ() - s.getZ();
        return dx * dx + dz * dz <= (double) r * r;
    }

    static Component mm(String s) {
        return MM.deserialize(s);
    }

    static void msg(CommandSender s, String miniMessage) {
        s.sendMessage(MM.deserialize(PREFIX + miniMessage));
    }
}
