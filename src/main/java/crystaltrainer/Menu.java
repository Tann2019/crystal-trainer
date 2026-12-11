package crystaltrainer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /kits: server kits (top row), your custom kits (middle), armor build + auto-kit (bottom).
 *   row 0  server kits        left = equip, right = customise a copy
 *   row 2  custom kits        left = equip, right = edit, shift-right = delete; empty = make one
 *   row 4  book, 3 builds, auto-kit
 */
final class Menu implements InventoryHolder {
    private static final int SIZE = 45;
    private static final int[] BUILD_SLOTS = {38, 40, 42};
    private static final int BOOK_SLOT = 36, AUTOKIT_SLOT = 44, INFO_SLOT = 13;

    private final CrystalTrainer pl;
    private final Player p;
    private final Inventory inv;
    private final List<Kits.Kit> shown = new ArrayList<>();
    private final int customStart, customCount;
    private int armedDelete = -1;
    private long armedAt;

    Menu(CrystalTrainer pl, Player p) {
        this.pl = pl;
        this.p = p;
        this.customCount = pl.kits.maxCustom();
        this.customStart = 22 - customCount / 2;
        this.inv = Bukkit.createInventory(this, SIZE, CrystalTrainer.mm("<dark_purple>Kits & Builds"));
        fill();
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    static ItemStack item(Material m, String name, List<String> lore, boolean glow) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(plain(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(plain(s));
        meta.lore(l);
        if (glow) meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        it.setItemMeta(meta);
        return it;
    }

    private static Component plain(String mm) {
        return CrystalTrainer.mm("<gray>" + mm).decoration(TextDecoration.ITALIC, false);
    }

    static String plainName(String mm) {
        return PlainTextComponentSerializer.plainText().serialize(CrystalTrainer.mm(mm));
    }

    /** "12 totems · 192 crystals ..." for a custom kit's lore. */
    private static List<String> summary(Kits.Kit k) {
        Map<Material, Integer> count = new LinkedHashMap<>();
        for (ItemStack it : k.slots) if (it != null) count.merge(it.getType(), it.getAmount(), Integer::sum);
        List<String> out = new ArrayList<>();
        Object[][] keys = {{Material.TOTEM_OF_UNDYING, "totems"}, {Material.END_CRYSTAL, "crystals"},
                {Material.RESPAWN_ANCHOR, "anchors"}, {Material.GOLDEN_APPLE, "gapples"}, {Material.ENDER_PEARL, "pearls"},
                {Material.EXPERIENCE_BOTTLE, "xp bottles"}};
        StringBuilder line = new StringBuilder();
        for (Object[] kv : keys) {
            Integer n = count.get((Material) kv[0]);
            if (n == null) continue;
            if (!line.isEmpty()) line.append(" <dark_gray>·</dark_gray> ");
            line.append("<white>").append(n).append("</white> ").append(kv[1]);
            if (line.length() > 70) { out.add(line.toString()); line.setLength(0); }
        }
        if (!line.isEmpty()) out.add(line.toString());
        ItemStack chest = k.armorItems[2];
        out.add("Armor: <white>" + (chest == null ? "none" : chest.getType().name().split("_")[0].toLowerCase(Locale.ROOT)));
        int stacks = 0;
        for (ItemStack it : k.slots) if (it != null) stacks++;
        out.add(stacks + " item stacks");
        return out;
    }

    private void fill() {
        inv.clear();
        shown.clear();
        Kits.Kit last = pl.kits.lastKit(p);
        for (Kits.Kit k : pl.kits.kits.values()) {
            if (shown.size() >= 9) break;
            boolean cur = last != null && last.owner == null && k.id.equals(last.id);
            List<String> lore = new ArrayList<>(k.description);
            lore.add("");
            if (cur) lore.add("<green>Your current kit");
            lore.add("<yellow>Left: equip");
            lore.add("<yellow>Right: make a custom copy to edit");
            lore.add("<dark_gray>Rearrange it, then /kit save");
            inv.setItem(shown.size(), item(k.icon, k.name, lore, cur));
            shown.add(k);
        }
        ItemStack pane = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), false);
        for (int i = 9; i < 18; i++) inv.setItem(i, pane);
        for (int i = 27; i < 36; i++) inv.setItem(i, pane);
        inv.setItem(INFO_SLOT, item(Material.ANVIL, "<light_purple>Your custom kits <gray>(below)", List.of(
                "Build your own kit from any items,",
                "enchant levels, custom names and",
                "armor trims. Use it in <white>/duel</white> and <white>/battle</white>.",
                "<dark_gray>The /queue always uses server kits."), false));
        for (int n = 1; n <= customCount; n++) {
            int slot = customStart + n - 1;
            Kits.Kit c = pl.kits.custom(p.getUniqueId(), n);
            if (c == null) {
                inv.setItem(slot, item(Material.LIME_STAINED_GLASS_PANE, "<green>+ New custom kit <dark_gray>#" + n, List.of(
                        "<yellow>Left: start from your current kit",
                        last == null ? "" : "<dark_gray>(" + plainName(last.name) + ")",
                        "<yellow>Right: start empty"), false));
                continue;
            }
            boolean cur = last != null && c.id.equals(last.id) && last.owner != null;
            List<String> lore = new ArrayList<>(summary(c));
            lore.add("");
            if (cur) lore.add("<green>Your current kit");
            lore.add("<yellow>Left: equip");
            lore.add("<yellow>Right: edit");
            lore.add("<red>Shift-right: delete");
            lore.add("<dark_gray>/kit " + Kits.slug(c.name) + " · /duel <player> " + Kits.slug(c.name));
            inv.setItem(slot, item(c.icon, "<white>" + c.name, lore, cur));
        }
        Kits.Build curBuild = pl.kits.build(p);
        Kits.Build[] builds = Kits.Build.values();
        for (int i = 0; i < builds.length && i < BUILD_SLOTS.length; i++) {
            Kits.Build b = builds[i];
            List<String> lore = new ArrayList<>(List.of(b.lore));
            lore.add("");
            lore.add(b == curBuild ? "<green>Selected" : "<yellow>Click to use this armor");
            lore.add("<dark_gray>Server kits only; custom kits keep their own armor");
            Material m = b == Kits.Build.PROT ? Material.NETHERITE_CHESTPLATE
                    : b == Kits.Build.BLASTLEGS ? Material.NETHERITE_LEGGINGS : Material.TNT;
            inv.setItem(BUILD_SLOTS[i], item(m, "<white>Armor: " + b.title, lore, b == curBuild));
        }
        boolean auto = pl.store.p(p).getBoolean("autokit", true);
        inv.setItem(AUTOKIT_SLOT, item(auto ? Material.LIME_DYE : Material.GRAY_DYE,
                "<white>Auto-kit: " + (auto ? "<green>ON" : "<red>OFF"),
                List.of("Get your kit automatically when", "you join and when you respawn.", "", "<yellow>Click to toggle"), false));
        inv.setItem(BOOK_SLOT, item(Material.BOOK, "<white>Builds explained", List.of(
                "Protection: 1 EPF per level vs everything.",
                "Blast Prot: 2 EPF per level vs explosions.",
                "EPF caps at 20 = 80% less damage.",
                "4x Prot IV = 16 EPF (64%).",
                "3x Prot IV + Blast IV legs = 20 vs blasts."), false));
    }

    static final class Clicks implements Listener {
        private final CrystalTrainer pl;

        Clicks(CrystalTrainer pl) {
            this.pl = pl;
        }

        private boolean busy(Player p) {
            if (pl.editor.editing(p)) {
                CrystalTrainer.msg(p, "You're editing a kit. " + Editor.BUTTONS);
                return true;
            }
            if (pl.combat.tagged(p) || pl.arena.inLiveBattle(p) || pl.arena.frozen.contains(p.getUniqueId())) {
                CrystalTrainer.msg(p, "<red>You can't change kits in combat or mid-battle.");
                return true;
            }
            return false;
        }

        private void equip(Player p, Kits.Kit k) {
            if (busy(p)) return;
            p.closeInventory();
            pl.kits.apply(p, k);
            CrystalTrainer.msg(p, "Equipped " + k.name + "<gray>.");
        }

        private void edit(Player p, int n, Kits.Kit base, String name) {
            if (busy(p)) return;
            Bukkit.getScheduler().runTask(pl, () -> pl.editor.begin(p, n, base, name));
        }

        @EventHandler
        public void onClick(InventoryClickEvent e) {
            if (!(e.getInventory().getHolder(false) instanceof Menu m)) return;
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player p)) return;
            int slot = e.getRawSlot();
            if (slot < 0 || slot >= SIZE) return;
            if (slot < m.shown.size()) {
                Kits.Kit k = m.shown.get(slot);
                if (e.isRightClick()) {
                    int n = pl.kits.freeCustom(p);
                    if (n < 0) CrystalTrainer.msg(p, "<red>All your custom kit slots are used.</red> Shift-right-click one to delete it.");
                    else edit(p, n, k, CrystalTrainer.MM.escapeTags(plainName(k.name)) + " Custom");
                } else {
                    equip(p, k);
                }
                return;
            }
            int ci = slot - m.customStart;
            if (ci >= 0 && ci < m.customCount) {
                int n = ci + 1;
                Kits.Kit c = pl.kits.custom(p.getUniqueId(), n);
                if (c == null) {
                    Kits.Kit base = e.isRightClick() ? null : pl.kits.lastKit(p);
                    String name = base == null ? "Custom " + n
                            : base.owner != null ? base.name + " 2" : CrystalTrainer.MM.escapeTags(plainName(base.name)) + " Custom";
                    edit(p, n, base, name);
                } else if (e.getClick() == ClickType.SHIFT_RIGHT) {
                    long now = System.currentTimeMillis();
                    if (m.armedDelete == n && now - m.armedAt < 5000) {
                        pl.kits.deleteCustom(p, n);
                        m.armedDelete = -1;
                        CrystalTrainer.msg(p, "Deleted " + c.name + "<gray>.");
                        m.fill();
                    } else {
                        m.armedDelete = n;
                        m.armedAt = now;
                        CrystalTrainer.msg(p, "<red>Shift-right-click again</red> to delete " + c.name + "<gray>.");
                    }
                } else if (e.isRightClick()) {
                    edit(p, n, c, c.name);
                } else {
                    equip(p, c);
                }
                return;
            }
            for (int i = 0; i < BUILD_SLOTS.length; i++) {
                if (slot == BUILD_SLOTS[i] && i < Kits.Build.values().length) {
                    Kits.Build b = Kits.Build.values()[i];
                    pl.store.p(p).set("build", b.id);
                    pl.store.dirty();
                    CrystalTrainer.msg(p, "Armor build: <white>" + b.title + "</white>. It applies the next time you load a server kit.");
                    m.fill();
                    return;
                }
            }
            if (slot == AUTOKIT_SLOT) {
                boolean now = !pl.store.p(p).getBoolean("autokit", true);
                pl.store.p(p).set("autokit", now);
                pl.store.dirty();
                m.fill();
            }
        }

        @EventHandler
        public void onDrag(InventoryDragEvent e) {
            if (e.getInventory().getHolder(false) instanceof Menu) e.setCancelled(true);
        }
    }
}
