package crystaltrainer;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;

import java.util.Random;

/**
 * Builds the floating spawn island: an obsidian / blackstone disc in the sky with a crystal on a
 * pillar in the middle, four signposted pillars (/kits /battle /shop /rtp), a low wall with four gaps
 * to jump off, and a rocky underside. Then makes it the world spawn.
 */
final class SpawnBuilder {
    private static final int R = 18;

    private SpawnBuilder() {}

    static Location build(CrystalTrainer pl, World w, int cx, int cz) {
        NamespacedKey key = new NamespacedKey(pl, "spawn-deco");
        int top = w.getMinHeight();
        for (int dx = -R - 4; dx <= R + 4; dx += 4)
            for (int dz = -R - 4; dz <= R + 4; dz += 4)
                top = Math.max(top, w.getHighestBlockYAt(cx + dx, cz + dz, HeightMap.MOTION_BLOCKING));
        int y = Math.min(Math.max(150, top + 30), w.getMaxHeight() - 30);

        // clear old decorations if rebuilding
        for (Entity e : w.getNearbyEntities(new Location(w, cx, y, cz), R + 6, 40, R + 6))
            if (e.getPersistentDataContainer().has(key, PersistentDataType.BYTE)) e.remove();

        Random rnd = new Random(cx * 341873128712L + cz * 132897987541L);
        for (int dx = -R; dx <= R; dx++) {
            for (int dz = -R; dz <= R; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > R + 0.5) continue;
                int x = cx + dx, z = cz + dz;
                for (int k = 1; k <= 12; k++) set(w, x, y + k, z, Material.AIR); // headroom
                set(w, x, y, z, floor(d, dx, dz));
                // rocky underside, deepest in the middle
                int depth = (int) ((R + 1 - d) * 1.1) + rnd.nextInt(3);
                for (int k = 1; k <= depth; k++) {
                    double f = (double) k / Math.max(1, depth);
                    Material m = f < 0.25 ? Material.POLISHED_BLACKSTONE
                            : rnd.nextInt(9) == 0 ? Material.CRYING_OBSIDIAN
                            : f < 0.6 ? Material.BLACKSTONE : rnd.nextBoolean() ? Material.OBSIDIAN : Material.BASALT;
                    set(w, x, y - k, z, m);
                }
                // low wall around the rim, with 4 gaps on the diagonals to jump off
                boolean rim = d > R - 0.5;
                boolean gap = Math.abs(Math.abs(dx) - Math.abs(dz)) <= 2;
                if (rim && !gap) set(w, x, y + 1, z, Material.POLISHED_BLACKSTONE_WALL);
                if (rim && gap) set(w, x, y, z, Material.CRYING_OBSIDIAN);
            }
        }

        // centre pillar + crystal
        for (int k = 1; k <= 3; k++) set(w, cx, y + k, cz, Material.OBSIDIAN);
        for (int[] o : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) set(w, cx + o[0], y + 1, cz + o[1], Material.CRYING_OBSIDIAN);
        w.spawn(new Location(w, cx + 0.5, y + 4, cz + 0.5), EnderCrystal.class, c -> {
            c.setShowingBottom(true);
            c.setInvulnerable(true);
            c.setPersistent(true);
            c.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        });
        label(w, key, cx + 0.5, y + 6.6, cz + 0.5,
                "<light_purple><bold>CRYSTAL PVP</bold></light_purple>\n<gray>/party invite <white><name></white> then <white>/battle</white>", 1.6f);

        // four signposted pillars
        String[][] signs = {
                {"0", "-12", "<light_purple>/kits</light_purple>\n<gray>kits, armor builds, auto-kit\n<dark_gray>/kit save keeps your layout"},
                {"12", "0", "<gold>/queue</gold> <dark_gray>·</dark_gray> <gold>/duel</gold>\n<gray>1v1 a random opponent\n<white>/battle</white> <gray>= party fight"},
                {"0", "12", "<green>/shop</green>\n<gray>quick-buy totems, xp, gear\n<dark_gray>click = 1, shift = 5"},
                {"-12", "0", "<aqua>/rtp</aqua>  <dark_gray>·</dark_gray>  <light_purple>/dummy</light_purple>\n<gray>random teleport, then\n<gray>practise on a dummy"},
        };
        for (String[] s : signs) {
            int px = cx + Integer.parseInt(s[0]), pz = cz + Integer.parseInt(s[1]);
            for (int k = 1; k <= 4; k++) set(w, px, y + k, pz, k == 3 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN);
            set(w, px, y + 5, pz, Material.END_ROD);
            label(w, key, px + 0.5, y + 6.8, pz + 0.5, s[2], 1.0f);
        }

        Location spawn = new Location(w, cx + 0.5, y + 1, cz + 6.5, 180f, 0f); // facing the crystal
        w.setSpawnLocation(spawn);
        return spawn;
    }

    private static Material floor(double d, int dx, int dz) {
        if (d > R - 1.5) return Material.POLISHED_BLACKSTONE_BRICKS;
        if (d > R - 2.5) return Material.OBSIDIAN;
        if (d < 2.5) return Material.CRYING_OBSIDIAN;
        if (d < 3.5) return Material.OBSIDIAN;
        if (d >= 8 && d < 9) return Material.SEA_LANTERN;
        if (d >= 13 && d < 14) return Material.AMETHYST_BLOCK;
        if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) return Material.POLISHED_BLACKSTONE_BRICKS; // paths
        return ((dx + dz) & 1) == 0 ? Material.POLISHED_DEEPSLATE : Material.POLISHED_BLACKSTONE;
    }

    private static void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, m.name().endsWith("_WALL"));
    }

    private static void label(World w, NamespacedKey key, double x, double y, double z, String mm, float scale) {
        w.spawn(new Location(w, x, y, z), TextDisplay.class, t -> {
            t.text(CrystalTrainer.mm(mm));
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setPersistent(true);
            t.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(),
                    new org.joml.Quaternionf(), new org.joml.Vector3f(scale, scale, scale), new org.joml.Quaternionf()));
            t.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        });
    }
}
