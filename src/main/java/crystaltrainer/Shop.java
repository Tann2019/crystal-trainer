package crystaltrainer;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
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
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Quick-buy shop, like the one you panic-open mid-fight on the SMP: one click buys, shift-click buys 5.
 * Totems go straight to an empty offhand and armor straight to an empty armor slot. The menu stays open
 * so you can keep clicking. Money comes from a starting balance, kill rewards and a respawn top-up.
 */
final class Shop implements Listener, InventoryHolder {
    /** "build:helmet" etc. = a netherite piece with the buyer's armor build. "build:set" = all four. */
    record Entry(int slot, String name, String spec, int price) {}

    private final CrystalTrainer pl;
    final List<Entry> entries = new ArrayList<>();

    Shop(CrystalTrainer pl) {
        this.pl = pl;
        load();
    }

    @Override
    public Inventory getInventory() {
        return Bukkit.createInventory(this, 9);
    }

    void load() {
        entries.clear();
        ConfigurationSection s = pl.getConfig().getConfigurationSection("shop.items");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            ConfigurationSection e = s.getConfigurationSection(k);
            if (e == null) continue;
            String spec = e.getString("item", "STONE");
            try {
                if (!spec.startsWith("build:")) Kits.parse(spec);
            } catch (RuntimeException ex) {
                pl.getLogger().warning("Shop item " + k + ": " + ex.getMessage());
                continue;
            }
            int slot = e.getInt("slot", -1);
            if (slot < 0 || slot >= 45) continue;
            entries.add(new Entry(slot, e.getString("name", k), spec, e.getInt("price", 0)));
        }
    }

    // ---- money --------------------------------------------------------------------------------

    long balance(UUID id) {
        ConfigurationSection d = pl.store.p(id);
        if (!d.contains("money")) {
            d.set("money", pl.getConfig().getLong("shop.start-balance", 20000));
            pl.store.dirty();
        }
        return d.getLong("money");
    }

    void addMoney(UUID id, long n) {
        pl.store.p(id).set("money", Math.max(0, balance(id) + n));
        pl.store.dirty();
    }

    /** Called on respawn: never leave anyone too broke to practise buying. */
    void topUp(Player p) {
        long floor = pl.getConfig().getLong("shop.respawn-floor", 5000);
        long bal = balance(p.getUniqueId());
        if (bal < floor) {
            addMoney(p.getUniqueId(), floor - bal);
            CrystalTrainer.msg(p, "Topped your balance up to <gold>" + money(floor) + "</gold>.");
        }
    }

    static String money(long n) {
        if (n >= 1_000_000) return String.format(Locale.ROOT, "$%.1fM", n / 1_000_000.0);
        if (n >= 10_000) return String.format(Locale.ROOT, "$%.1fk", n / 1000.0);
        return "$" + n;
    }

    // ---- menu ---------------------------------------------------------------------------------

    void openFor(Player p) {
        if (pl.editor.editing(p)) {
            CrystalTrainer.msg(p, "Finish editing your kit first. " + Editor.BUTTONS);
            return;
        }
        Inventory inv = Bukkit.createInventory(this, 45, CrystalTrainer.mm("<dark_green>Quick Buy"));
        fill(p, inv);
        p.openInventory(inv);
    }

    private void fill(Player p, Inventory inv) {
        inv.clear();
        Kits.Build b = pl.kits.build(p);
        for (Entry e : entries) {
            ItemStack[] items = items(e, b);
            ItemStack icon = items[0].clone();
            ItemMeta m = icon.getItemMeta();
            int amount = items.length > 1 ? 1 : items[0].getAmount();
            m.displayName(line("<white>" + e.name() + (amount > 1 ? " <gray>x" + amount : "")));
            List<Component> lore = new ArrayList<>();
            lore.add(line("<gold>" + money(e.price())));
            if (e.spec().startsWith("build:")) lore.add(line("<dark_gray>" + b.title + " enchants"));
            lore.add(line(""));
            lore.add(line("<yellow>Click</yellow> buy  <yellow>Shift-click</yellow> buy 5"));
            m.lore(lore);
            m.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            icon.setItemMeta(m);
            icon.setAmount(Math.max(1, Math.min(amount, icon.getMaxStackSize())));
            inv.setItem(e.slot(), icon);
        }
        ItemStack bal = new ItemStack(Material.GOLD_INGOT);
        ItemMeta m = bal.getItemMeta();
        m.displayName(line("<gold>Balance: " + money(balance(p.getUniqueId()))));
        m.lore(List.of(line("Kill: <gold>+" + money(pl.getConfig().getLong("shop.kill-reward", 2500))),
                line("Respawn tops you up to <gold>" + money(pl.getConfig().getLong("shop.respawn-floor", 5000)))));
        bal.setItemMeta(m);
        inv.setItem(40, bal);
    }

    private static Component line(String mm) {
        return CrystalTrainer.mm("<gray>" + mm).decoration(TextDecoration.ITALIC, false);
    }

    private static final String[] PIECES = {"boots", "leggings", "chestplate", "helmet"};

    private ItemStack[] items(Entry e, Kits.Build b) {
        if (e.spec().startsWith("build:")) {
            ItemStack[] armor = Kits.armor(b);
            String piece = e.spec().substring(6).toLowerCase(Locale.ROOT);
            if (piece.equals("set")) return new ItemStack[]{armor[3], armor[2], armor[1], armor[0]};
            for (int i = 0; i < 4; i++) if (PIECES[i].equals(piece)) return new ItemStack[]{armor[i]};
            return new ItemStack[]{armor[2]};
        }
        return new ItemStack[]{Kits.parse(e.spec())};
    }

    /** Buys entry e `times` times. Returns how many went through. */
    int buy(Player p, Entry e, int times) {
        int done = 0;
        for (int t = 0; t < times; t++) {
            if (balance(p.getUniqueId()) < e.price()) {
                if (done == 0) CrystalTrainer.msg(p, "<red>Not enough money</red> (" + money(balance(p.getUniqueId())) + ").");
                break;
            }
            ItemStack[] items = items(e, pl.kits.build(p));
            if (!fits(p, items)) {
                if (done == 0) CrystalTrainer.msg(p, "<red>Your inventory is full.");
                break;
            }
            addMoney(p.getUniqueId(), -e.price());
            for (ItemStack it : items) give(p, it.clone());
            done++;
        }
        if (done > 0) p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.6f);
        return done;
    }

    /** Auto-equips totems to an empty offhand and armor to an empty slot; everything else to the inventory. */
    private static void give(Player p, ItemStack it) {
        PlayerInventory inv = p.getInventory();
        if (it.getType() == Material.TOTEM_OF_UNDYING) {
            ItemStack off = inv.getItemInOffHand();
            if (off.getType().isAir()) {
                inv.setItemInOffHand(it);
                return;
            }
        }
        String n = it.getType().name();
        if (n.endsWith("_HELMET") && empty(inv.getHelmet())) { inv.setHelmet(it); return; }
        if (n.endsWith("_CHESTPLATE") && empty(inv.getChestplate())) { inv.setChestplate(it); return; }
        if (n.endsWith("_LEGGINGS") && empty(inv.getLeggings())) { inv.setLeggings(it); return; }
        if (n.endsWith("_BOOTS") && empty(inv.getBoots())) { inv.setBoots(it); return; }
        inv.addItem(it);
    }

    private static boolean empty(ItemStack it) {
        return it == null || it.getType().isAir();
    }

    private static boolean fits(Player p, ItemStack[] items) {
        PlayerInventory inv = p.getInventory();
        int freeSlots = 0;
        for (int i = 0; i < 36; i++) if (empty(inv.getItem(i))) freeSlots++;
        int needSlots = 0;
        for (ItemStack it : items) {
            String n = it.getType().name();
            if (it.getType() == Material.TOTEM_OF_UNDYING && empty(inv.getItemInOffHand())) continue;
            if (n.endsWith("_HELMET") && empty(inv.getHelmet())) continue;
            if (n.endsWith("_CHESTPLATE") && empty(inv.getChestplate())) continue;
            if (n.endsWith("_LEGGINGS") && empty(inv.getLeggings())) continue;
            if (n.endsWith("_BOOTS") && empty(inv.getBoots())) continue;
            int room = 0;
            for (int i = 0; i < 36; i++) {
                ItemStack s = inv.getItem(i);
                if (s != null && s.isSimilar(it)) room += Math.max(0, s.getMaxStackSize() - s.getAmount());
            }
            if (room >= it.getAmount()) continue;
            needSlots += (int) Math.ceil((it.getAmount() - room) / (double) it.getMaxStackSize());
        }
        return needSlots <= freeSlots;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Shop)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= 45) return;
        for (Entry en : entries) {
            if (en.slot() != slot) continue;
            int times = e.getClick() == ClickType.SHIFT_LEFT || e.getClick() == ClickType.SHIFT_RIGHT ? 5 : 1;
            int n = buy(p, en, times);
            if (n > 0) {
                p.sendActionBar(CrystalTrainer.mm("<green>Bought " + (n > 1 ? n + "x " : "") + en.name()
                        + "</green> <gray>-" + money((long) en.price() * n) + "</gray>  <gold>" + money(balance(p.getUniqueId()))));
                fill(p, e.getInventory());
            }
            return;
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Shop) e.setCancelled(true);
    }
}
