package crystaltrainer;

import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The custom kit editor. While editing, the player's own inventory IS the kit: the chest GUI above it
 * is an item picker (grab stacks, bin items, equip armor/offhand), and shift-clicking any item opens the
 * item editor (enchants with levels, rename, amount, unbreakable, armor trims, potion type, glint).
 * Only works inside the spawn safe zone; leaving it, dying, quitting or starting a fight cancels.
 */
final class Editor implements Listener {
    /** Names players type: colours and styles only (no click/hover/insertion tags). */
    private static final MiniMessage NAMES = MiniMessage.builder().tags(TagResolver.resolver(StandardTags.color(),
            StandardTags.decorations(), StandardTags.gradient(), StandardTags.rainbow(), StandardTags.reset())).build();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    /** Picker slots 45-49 show these player-inventory slots: helmet, chestplate, leggings, boots, offhand. */
    private static final int[] EQUIP = {39, 38, 37, 36, 40};
    private static final String[] EQUIP_NAMES = {"Helmet", "Chestplate", "Leggings", "Boots", "Offhand"};
    private static final EquipmentSlot[] EQUIP_TYPES = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    static final String BUTTONS = "<click:run_command:'/kit editor'><hover:show_text:'Back to the editor'><aqua><bold>[EDITOR]</bold></aqua></hover></click> "
            + "<click:run_command:'/kit save'><hover:show_text:'Save the kit'><green><bold>[SAVE]</bold></green></hover></click> "
            + "<click:run_command:'/kit cancel'><hover:show_text:'Throw the changes away'><red><bold>[CANCEL]</bold></red></hover></click>";

    enum Prompt { NONE, KIT_NAME, ITEM_NAME }

    static final class Session {
        final int slot;
        String name;
        int cat, page;
        Integer editing;
        Prompt prompt = Prompt.NONE;
        boolean switching;
        long clearArmed;

        Session(int slot, String name) {
            this.slot = slot;
            this.name = name;
        }
    }

    private record Pick(ItemStack item, Kits.Build set) {}

    private record Cat(String name, Material icon, List<Pick> picks) {}

    private static final class PickerView implements InventoryHolder {
        final Session s;
        Inventory inv;

        PickerView(Session s) { this.s = s; }

        @Override
        public Inventory getInventory() { return inv; }
    }

    private static final class ItemView implements InventoryHolder {
        final Session s;
        final List<Enchantment> shown = new ArrayList<>();
        Inventory inv;

        ItemView(Session s) { this.s = s; }

        @Override
        public Inventory getInventory() { return inv; }
    }

    private final CrystalTrainer pl;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final List<Cat> cats = new ArrayList<>();

    Editor(CrystalTrainer pl) {
        this.pl = pl;
        String gear = " unbreaking:3 mending:1";
        String prot = " protection:4" + gear, blast = " blast_protection:4" + gear;
        cat("Weapons", Material.NETHERITE_SWORD,
                "NETHERITE_SWORD sharpness:5 sweeping_edge:3" + gear, "NETHERITE_SWORD sharpness:5 fire_aspect:2 knockback:1" + gear,
                "NETHERITE_SWORD", "DIAMOND_SWORD sharpness:5" + gear, "DIAMOND_SWORD", "IRON_SWORD",
                "NETHERITE_AXE sharpness:5 efficiency:5" + gear, "NETHERITE_AXE", "DIAMOND_AXE sharpness:5" + gear,
                "MACE density:5 wind_burst:1" + gear, "MACE breach:4" + gear, "MACE",
                "NETHERITE_SPEAR sharpness:5 lunge:3" + gear, "NETHERITE_SPEAR",
                "TRIDENT loyalty:3 impaling:5" + gear, "TRIDENT riptide:3" + gear,
                "BOW power:5 punch:2 flame:1 infinity:1 unbreaking:3", "BOW",
                "CROSSBOW quick_charge:3 multishot:1" + gear, "CROSSBOW quick_charge:3 piercing:4" + gear,
                "ARROW 64", "SPECTRAL_ARROW 64", "TIPPED_ARROW 64 potion:slowness", "TIPPED_ARROW 64 potion:strong_harming",
                "SHIELD" + gear, "WIND_CHARGE 64", "FISHING_ROD" + gear, "SNOWBALL 16", "EGG 16");
        cat("Armor", Material.NETHERITE_CHESTPLATE,
                "set:prot", "set:blastlegs", "set:blast",
                "NETHERITE_HELMET" + prot, "NETHERITE_CHESTPLATE" + prot, "NETHERITE_LEGGINGS" + prot,
                "NETHERITE_BOOTS feather_falling:4 depth_strider:3" + prot,
                "NETHERITE_HELMET" + blast, "NETHERITE_CHESTPLATE" + blast, "NETHERITE_LEGGINGS" + blast,
                "NETHERITE_BOOTS feather_falling:4" + blast,
                "DIAMOND_HELMET" + prot, "DIAMOND_CHESTPLATE" + prot, "DIAMOND_LEGGINGS" + prot, "DIAMOND_BOOTS feather_falling:4" + prot,
                "NETHERITE_HELMET", "NETHERITE_CHESTPLATE", "NETHERITE_LEGGINGS", "NETHERITE_BOOTS",
                "IRON_HELMET", "IRON_CHESTPLATE", "IRON_LEGGINGS", "IRON_BOOTS",
                "ELYTRA" + gear, "TURTLE_HELMET" + prot);
        cat("Crystal PvP", Material.END_CRYSTAL,
                "END_CRYSTAL 64", "OBSIDIAN 64", "RESPAWN_ANCHOR 64", "GLOWSTONE 64", "TOTEM_OF_UNDYING",
                "EXPERIENCE_BOTTLE 64", "ENDER_PEARL 16", "GOLDEN_APPLE 64", "ENCHANTED_GOLDEN_APPLE 64", "CHORUS_FRUIT 64",
                "NETHERITE_PICKAXE efficiency:5" + gear, "NETHERITE_PICKAXE efficiency:5 silk_touch:1" + gear,
                "COBWEB 64", "TNT_MINECART", "RAIL 64", "FLINT_AND_STEEL", "TNT 64");
        cat("Potions", Material.SPLASH_POTION,
                "POTION potion:strong_strength", "POTION potion:strength", "POTION potion:strong_swiftness", "POTION potion:long_swiftness",
                "POTION potion:long_fire_resistance", "POTION potion:long_slow_falling", "POTION potion:strong_turtle_master",
                "POTION potion:strong_regeneration", "POTION potion:long_invisibility", "POTION potion:strong_healing",
                "SPLASH_POTION potion:strong_healing", "SPLASH_POTION potion:strong_harming", "SPLASH_POTION potion:strong_strength",
                "SPLASH_POTION potion:strong_swiftness", "SPLASH_POTION potion:long_fire_resistance", "SPLASH_POTION potion:strong_poison",
                "SPLASH_POTION potion:long_weakness", "SPLASH_POTION potion:long_slowness", "SPLASH_POTION potion:strong_turtle_master",
                "LINGERING_POTION potion:strong_harming", "LINGERING_POTION potion:strong_healing", "MILK_BUCKET", "HONEY_BOTTLE 16");
        cat("Food", Material.GOLDEN_CARROT,
                "GOLDEN_CARROT 64", "COOKED_BEEF 64", "COOKED_PORKCHOP 64", "GOLDEN_APPLE 64", "ENCHANTED_GOLDEN_APPLE 64",
                "BREAD 64", "BAKED_POTATO 64", "CHORUS_FRUIT 64", "HONEY_BOTTLE 16", "MILK_BUCKET");
        cat("Blocks & Tools", Material.WATER_BUCKET,
                "WATER_BUCKET", "LAVA_BUCKET", "POWDER_SNOW_BUCKET", "BUCKET", "COBWEB 64", "OBSIDIAN 64", "COBBLESTONE 64",
                "OAK_PLANKS 64", "SCAFFOLDING 64", "LADDER 64", "HAY_BLOCK 64", "SLIME_BLOCK 64", "ANVIL 64",
                "NETHERITE_PICKAXE efficiency:5" + gear, "NETHERITE_SHOVEL efficiency:5" + gear, "NETHERITE_AXE efficiency:5" + gear,
                "SHEARS", "FLINT_AND_STEEL", "FIRE_CHARGE 64");
        pl.getServer().getScheduler().runTaskTimer(pl, this::watch, 20L, 20L);
    }

    private void cat(String name, Material icon, String... specs) {
        List<Pick> picks = new ArrayList<>();
        for (String spec : specs) {
            if (spec.startsWith("set:")) {
                Kits.Build b = Kits.Build.of(spec.substring(4));
                if (b != null) picks.add(new Pick(null, b));
                continue;
            }
            try {
                picks.add(new Pick(Kits.parse(spec), null));
            } catch (RuntimeException ex) {
                // item or enchant doesn't exist in this Minecraft version: just leave it out
            }
        }
        cats.add(new Cat(name, icon, picks.subList(0, Math.min(36, picks.size()))));
    }

    // ---- sessions -----------------------------------------------------------------------------

    boolean editing(Player p) {
        return sessions.containsKey(p.getUniqueId());
    }

    int maxLevel(Enchantment e) {
        return pl.getConfig().getBoolean("editor.allow-over-max-levels", false) ? Math.max(10, e.getMaxLevel()) : e.getMaxLevel();
    }

    /** Starts editing custom kit #slot, starting from base (null = empty with your armor build). */
    void begin(Player p, int slot, Kits.Kit base, String name) {
        if (editing(p)) {
            open(p);
            return;
        }
        if (pl.arena.frozen.contains(p.getUniqueId()) || pl.arena.inLiveBattle(p)) {
            CrystalTrainer.msg(p, "<red>You can't edit kits mid-battle.");
            return;
        }
        if (pl.combat.tagged(p)) {
            CrystalTrainer.msg(p, "<red>You're in combat</red> for <white>" + pl.combat.tagLeft(p) + "s</white>.");
            return;
        }
        if (!pl.inSafeZone(p.getLocation())) {
            p.teleport(pl.spawn());
            CrystalTrainer.msg(p, "Kits are edited at spawn, so you were sent there.");
        }
        pl.arena.leaveQueue(p, true);
        if (base != null) {
            pl.kits.apply(p, base);
        } else {
            p.getInventory().clear();
            p.getInventory().setArmorContents(Kits.armor(pl.kits.build(p)));
            Kits.heal(p);
        }
        sessions.put(p.getUniqueId(), new Session(slot, name));
        open(p);
        CrystalTrainer.msg(p, "Editing custom kit <white>#" + slot + "</white>. Your inventory <white>is</white> the kit: grab items above, "
                + "<white>shift-click</white> one of yours to enchant/rename it. " + BUTTONS);
    }

    /** Opens (or reopens) the picker for the current session. */
    void open(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null) {
            CrystalTrainer.msg(p, "You're not editing a kit. <white>/kits</white> to start.");
            return;
        }
        s.prompt = Prompt.NONE;
        s.editing = null;
        PickerView v = new PickerView(s);
        v.inv = Bukkit.createInventory(v, 54, CrystalTrainer.mm("<dark_purple>Kit editor <dark_gray>· </dark_gray>").append(CrystalTrainer.mm(s.name)));
        fillPicker(p, v);
        show(p, s, v.inv);
    }

    private void show(Player p, Session s, Inventory inv) {
        s.switching = true;
        try {
            p.openInventory(inv);
        } finally {
            s.switching = false;
        }
    }

    void save(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null) {
            CrystalTrainer.msg(p, "You're not editing a kit.");
            return;
        }
        p.setItemOnCursor(null);
        String err = pl.kits.saveCustom(p, s.slot, s.name);
        if (err != null) {
            CrystalTrainer.msg(p, "<red>" + err);
            return;
        }
        end(p);
        Kits.Kit k = pl.kits.custom(p.getUniqueId(), s.slot);
        if (k != null) pl.kits.apply(p, k);
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.6f, 1.4f);
        CrystalTrainer.msg(p, "<green>Saved</green> " + s.name + "<gray>. It's your kit now (auto-kit uses it). Load it with <white>/kit "
                + Kits.slug(s.name) + "</white>, duel a friend with it: <white>/duel <player> " + Kits.slug(s.name) + "</white>.");
    }

    void cancel(Player p, String why) {
        if (!editing(p)) {
            CrystalTrainer.msg(p, "You're not editing a kit.");
            return;
        }
        end(p);
        p.setItemOnCursor(null);
        Kits.Kit k = pl.kits.lastKit(p);
        if (k != null) pl.kits.apply(p, k);
        else p.getInventory().clear();
        if (why != null) CrystalTrainer.msg(p, why);
    }

    /** Ends a session without touching the inventory (a battle is about to replace it). */
    void abort(Player p) {
        if (editing(p)) {
            p.setItemOnCursor(null);
            end(p);
        }
    }

    private void end(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        if (s == null) return;
        s.prompt = Prompt.NONE;
        InventoryHolder h = p.getOpenInventory().getTopInventory().getHolder(false);
        if (h instanceof PickerView || h instanceof ItemView) {
            s.switching = true;
            p.closeInventory();
            s.switching = false;
        }
    }

    private void watch() {
        for (UUID u : new ArrayList<>(sessions.keySet())) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) sessions.remove(u);
            else if (!pl.inSafeZone(p.getLocation())) cancel(p, "<red>You left spawn, so the kit edit was cancelled.");
        }
    }

    // ---- picker -------------------------------------------------------------------------------

    private void fillPicker(Player p, PickerView v) {
        Session s = v.s;
        Inventory inv = v.inv;
        inv.clear();
        for (int i = 0; i < cats.size() && i < 7; i++) {
            Cat c = cats.get(i);
            boolean on = i == s.cat;
            inv.setItem(i, Menu.item(c.icon(), (on ? "<green>" : "<white>") + c.name(),
                    List.of(on ? "<green>Showing" : "<yellow>Click to show"), on));
        }
        inv.setItem(7, Menu.item(Material.NAME_TAG, "<white>Kit name: </white>" + s.name,
                List.of("Custom kit #" + s.slot, "", "<yellow>Click to rename"), false));
        inv.setItem(8, Menu.item(Material.KNOWLEDGE_BOOK, "<white>How it works", List.of(
                "Your inventory <white>is</white> the kit.",
                "<white>Click</white> an item up here to grab a stack,",
                "<white>right-click</white> for one, <white>shift</white> to drop it in.",
                "Arrange your hotbar however you like.",
                "<white>Shift-click</white> an item in your inventory",
                "to enchant, rename, trim or restack it.",
                "Click up here while holding an item to bin it.",
                "Close this and press <white>E</white> to arrange freely;",
                "<white>/kit editor</white> brings this back."), false));
        List<Pick> picks = cats.get(s.cat).picks();
        for (int i = 0; i < picks.size(); i++) inv.setItem(9 + i, icon(picks.get(i)));
        PlayerInventory pi = p.getInventory();
        for (int i = 0; i < EQUIP.length; i++) {
            ItemStack cur = pi.getItem(EQUIP[i]);
            if (cur == null || cur.getType().isAir()) {
                inv.setItem(45 + i, Menu.item(Material.GRAY_STAINED_GLASS_PANE, "<gray>" + EQUIP_NAMES[i] + " <dark_gray>(empty)",
                        List.of("Click here holding an item", "to put it in this slot."), false));
            } else {
                inv.setItem(45 + i, withLore(cur.clone(), "", "<aqua>" + EQUIP_NAMES[i] + " slot",
                        "<yellow>Click: take it · Shift-click: edit it"));
            }
        }
        inv.setItem(50, Menu.item(Material.LAVA_BUCKET, "<red>Bin", List.of("Click here holding an item to delete it."), false));
        inv.setItem(51, Menu.item(Material.TNT, "<red>Clear everything", List.of("Empties your whole inventory and armor.", "", "<yellow>Click twice to confirm"), false));
        inv.setItem(52, Menu.item(Material.BARRIER, "<red>Cancel", List.of("Throw these changes away."), false));
        inv.setItem(53, Menu.item(Material.EMERALD_BLOCK, "<green><bold>Save kit", List.of(
                "Saves your inventory as", "custom kit #" + s.slot + ": " + s.name, "",
                "Load it from /kits or /kit " + Kits.slug(s.name) + ",", "or fight friends with it in /duel."), true));
    }

    private ItemStack icon(Pick pk) {
        if (pk.set() != null) {
            Kits.Build b = pk.set();
            List<String> lore = new ArrayList<>(List.of(b.lore));
            lore.add("");
            lore.add("<yellow>Click: put all 4 pieces on");
            Material m = b == Kits.Build.PROT ? Material.NETHERITE_CHESTPLATE : b == Kits.Build.BLASTLEGS ? Material.NETHERITE_LEGGINGS : Material.TNT;
            return Menu.item(m, "<white>Equip set: " + b.title, lore, true);
        }
        ItemStack it = pk.item().clone();
        it.setAmount(it.getMaxStackSize());
        return withLore(it, "", "<yellow>Click: stack · Right: one · Shift: add");
    }

    private static ItemStack withLore(ItemStack it, String... extra) {
        ItemMeta m = it.getItemMeta();
        List<Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        for (String s : extra) lore.add(line(s));
        m.lore(lore);
        it.setItemMeta(m);
        return it;
    }

    private static Component line(String mm) {
        return CrystalTrainer.mm("<gray>" + mm).decoration(TextDecoration.ITALIC, false);
    }

    private static boolean empty(ItemStack it) {
        return it == null || it.getType().isAir();
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getInventory().getHolder(false);
        if (!(h instanceof PickerView) && !(h instanceof ItemView)) return;
        if (!(e.getWhoClicked() instanceof Player p)) {
            e.setCancelled(true);
            return;
        }
        Session s = h instanceof PickerView v ? v.s : ((ItemView) h).s;
        if (sessions.get(p.getUniqueId()) != s) {
            e.setCancelled(true);
            Bukkit.getScheduler().runTask(pl, () -> p.closeInventory());
            return;
        }
        if (h instanceof PickerView v) pickerClick(e, p, v);
        else itemClick(e, p, (ItemView) h);
    }

    private void pickerClick(InventoryClickEvent e, Player p, PickerView v) {
        Session s = v.s;
        int raw = e.getRawSlot();
        if (raw >= 54) { // their own inventory: normal clicks arrange it, shift-click edits an item
            if (e.isShiftClick()) {
                e.setCancelled(true);
                int slot = e.getSlot();
                if (!empty(e.getCurrentItem())) later(() -> openItem(p, s, slot));
            } else if (e.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
                e.setCancelled(true);
            }
            return;
        }
        e.setCancelled(true);
        if (raw < 0) return;
        ItemStack cursor = p.getItemOnCursor();
        boolean holding = !empty(cursor);
        PlayerInventory pi = p.getInventory();
        if (raw < Math.min(7, cats.size())) {
            s.cat = raw;
            fillPicker(p, v);
        } else if (raw == 7) {
            prompt(p, s, Prompt.KIT_NAME);
        } else if (raw >= 9 && raw < 45) {
            if (holding) {
                p.setItemOnCursor(null);
                return;
            }
            List<Pick> picks = cats.get(s.cat).picks();
            if (raw - 9 >= picks.size()) return;
            Pick pk = picks.get(raw - 9);
            if (pk.set() != null) {
                pi.setArmorContents(Kits.armor(pk.set()));
                fillPicker(p, v);
                return;
            }
            ItemStack give = pk.item().clone();
            give.setAmount(e.isRightClick() ? 1 : give.getMaxStackSize());
            if (e.isShiftClick()) {
                if (!pi.addItem(give).isEmpty()) CrystalTrainer.msg(p, "<red>Your inventory is full.");
            } else {
                p.setItemOnCursor(give);
            }
        } else if (raw >= 45 && raw <= 49) {
            int i = raw - 45, idx = EQUIP[i];
            ItemStack cur = pi.getItem(idx);
            if (e.isShiftClick()) {
                if (!empty(cur)) later(() -> openItem(p, s, idx));
                return;
            }
            if (holding && i < 4) {
                if (cursor.getType().getEquipmentSlot() != EQUIP_TYPES[i]) {
                    CrystalTrainer.msg(p, "<red>That doesn't go in the " + EQUIP_NAMES[i].toLowerCase(Locale.ROOT) + " slot.");
                    return;
                }
                if (cursor.getAmount() > 1) {
                    CrystalTrainer.msg(p, "<red>Hold just one.</red> Right-click a stack to pick up half.");
                    return;
                }
            }
            if (!holding && empty(cur)) return;
            pi.setItem(idx, holding ? cursor.clone() : null);
            p.setItemOnCursor(empty(cur) ? null : cur);
            fillPicker(p, v);
        } else if (raw == 50) {
            if (holding) p.setItemOnCursor(null);
        } else if (raw == 51) {
            long now = System.currentTimeMillis();
            if (now - s.clearArmed < 4000) {
                pi.clear();
                p.setItemOnCursor(null);
                s.clearArmed = 0;
                fillPicker(p, v);
            } else {
                s.clearArmed = now;
                CrystalTrainer.msg(p, "Click <red>Clear everything</red> again to empty your inventory.");
            }
        } else if (raw == 52) {
            later(() -> cancel(p, "Edit cancelled, nothing was saved."));
        } else if (raw == 53) {
            later(() -> save(p));
        }
    }

    // ---- item editor --------------------------------------------------------------------------

    private void openItem(Player p, Session s, int idx) {
        if (sessions.get(p.getUniqueId()) != s) return;
        ItemStack it = p.getInventory().getItem(idx);
        if (empty(it)) {
            open(p);
            return;
        }
        if (s.editing == null || s.editing != idx) s.page = 0;
        s.editing = idx;
        s.prompt = Prompt.NONE;
        ItemView v = new ItemView(s);
        v.inv = Bukkit.createInventory(v, 54, CrystalTrainer.mm("<dark_purple>Edit item"));
        fillItem(p, v);
        show(p, s, v.inv);
    }

    private ItemStack current(Player p, Session s) {
        return s.editing == null ? null : p.getInventory().getItem(s.editing);
    }

    private List<Enchantment> enchantsFor(ItemStack it) {
        boolean any = pl.getConfig().getBoolean("editor.any-enchant-on-any-item", false);
        Registry<Enchantment> reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        return reg.stream().filter(e -> any || e.canEnchantItem(it) || it.getEnchantmentLevel(e) > 0)
                .sorted(Comparator.comparing((Enchantment e) -> e.isCursed()).thenComparing(e -> reg.getKeyOrThrow(e).value()))
                .toList();
    }

    private static String where(int idx) {
        if (idx >= 0 && idx <= 8) return "hotbar slot " + (idx + 1);
        if (idx <= 35) return "inventory";
        for (int i = 0; i < EQUIP.length; i++) if (EQUIP[i] == idx) return EQUIP_NAMES[i].toLowerCase(Locale.ROOT) + " slot";
        return "slot " + idx;
    }

    private void fillItem(Player p, ItemView v) {
        Session s = v.s;
        Inventory inv = v.inv;
        inv.clear();
        v.shown.clear();
        ItemStack it = current(p, s);
        if (empty(it)) return;
        ItemStack pane = Menu.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), false);
        for (int i = 0; i < 9; i++) inv.setItem(i, pane);
        inv.setItem(4, withLore(it.clone(), "", "<aqua>Editing: " + where(s.editing),
                "<dark_gray>Click any item in your inventory to edit that one"));

        List<Enchantment> all = enchantsFor(it);
        int pages = Math.max(1, (all.size() + 35) / 36);
        s.page = Math.max(0, Math.min(s.page, pages - 1));
        if (s.page > 0) inv.setItem(0, Menu.item(Material.ARROW, "<white>Previous page", List.of(), false));
        if (s.page < pages - 1) inv.setItem(8, Menu.item(Material.ARROW, "<white>Next page", List.of(), false));
        for (int i = 0; i < 36 && s.page * 36 + i < all.size(); i++) {
            Enchantment en = all.get(s.page * 36 + i);
            v.shown.add(en);
            inv.setItem(9 + i, enchantIcon(it, en));
        }
        if (all.isEmpty()) inv.setItem(22, Menu.item(Material.GRAY_DYE, "<gray>No enchantments fit this item", List.of(), false));

        ItemMeta m = it.getItemMeta();
        inv.setItem(45, Menu.item(Material.NAME_TAG, "<white>Rename", List.of(
                m.hasDisplayName() ? "Now: " + CrystalTrainer.MM.serialize(m.displayName()) : "No custom name",
                "", "<yellow>Click, then type the name in chat", "<yellow>Shift-click: remove the name"), false));
        inv.setItem(46, Menu.item(Material.PAPER, "<white>Amount: " + it.getAmount() + " <dark_gray>/ " + it.getMaxStackSize(),
                List.of("<yellow>Left +1 · Right -1", "<yellow>Shift-left: full stack · Shift-right: 1"), false));
        if (pl.getConfig().getBoolean("editor.allow-unbreakable", true) && it.getType().getMaxDurability() > 0) {
            inv.setItem(47, Menu.item(Material.ANVIL, "<white>Unbreakable: " + (m.isUnbreakable() ? "<green>ON" : "<red>OFF"),
                    List.of("Never loses durability.", "", "<yellow>Click to toggle"), m.isUnbreakable()));
        }
        Boolean glint = m.hasEnchantmentGlintOverride() ? m.getEnchantmentGlintOverride() : null;
        inv.setItem(48, Menu.item(Material.GLOWSTONE_DUST, "<white>Glint: " + (glint == null ? "normal" : glint ? "<green>always" : "<red>never"),
                List.of("The enchanted shimmer.", "", "<yellow>Click to cycle"), Boolean.TRUE.equals(glint)));
        inv.setItem(49, Menu.item(Material.ARROW, "<green>Back to the kit", List.of(), false));
        if (m instanceof ArmorMeta am) {
            ArmorTrim t = am.getTrim();
            inv.setItem(50, Menu.item(Material.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE,
                    "<white>Trim pattern: " + (t == null ? "<gray>none" : pretty(t.getPattern())),
                    List.of("<yellow>Left: next · Right: previous", "<yellow>Shift-right: remove trim"), t != null));
            inv.setItem(51, Menu.item(Material.AMETHYST_SHARD,
                    "<white>Trim colour: " + (t == null ? "<gray>none" : pretty(t.getMaterial())),
                    List.of("<yellow>Left: next · Right: previous"), t != null));
        } else if (m instanceof PotionMeta pm) {
            PotionType type = pm.getBasePotionType();
            inv.setItem(50, Menu.item(Material.BREWING_STAND, "<white>Potion: " + (type == null ? "none" : pretty(type.name())),
                    List.of("<yellow>Left: next · Right: previous"), false));
        }
        inv.setItem(52, Menu.item(Material.ENCHANTING_TABLE, "<white>Max everything", List.of(
                "Every enchant that fits at max level", "(skips curses and clashing ones).", "", "<yellow>Click"), true));
        inv.setItem(53, Menu.item(Material.GRINDSTONE, "<red>Remove all enchants", List.of("<yellow>Click"), false));
    }

    private ItemStack enchantIcon(ItemStack it, Enchantment en) {
        int lvl = it.getEnchantmentLevel(en);
        boolean allowConflicts = pl.getConfig().getBoolean("editor.allow-conflicting-enchants", false);
        ItemStack b = new ItemStack(lvl > 0 ? Material.ENCHANTED_BOOK : Material.BOOK);
        ItemMeta m = b.getItemMeta();
        Component name = lvl > 0 ? en.displayName(lvl) : en.description();
        m.displayName(Component.empty().decoration(TextDecoration.ITALIC, false)
                .color(lvl > 0 ? NamedTextColor.GREEN : NamedTextColor.WHITE).append(name));
        List<Component> lore = new ArrayList<>();
        lore.add(line("Level: <white>" + lvl + "</white> / " + maxLevel(en)));
        List<Component> clash = new ArrayList<>();
        for (Enchantment o : it.getEnchantments().keySet())
            if (!o.equals(en) && en.conflictsWith(o)) clash.add(o.description());
        if (!clash.isEmpty() && lvl == 0) {
            Component c = Component.text(allowConflicts ? "Clashes with (allowed): " : "Replaces: ",
                    allowConflicts ? NamedTextColor.YELLOW : NamedTextColor.RED).decoration(TextDecoration.ITALIC, false);
            for (int i = 0; i < clash.size(); i++) c = c.append(i > 0 ? Component.text(", ") : Component.empty()).append(clash.get(i));
            lore.add(c);
        }
        lore.add(Component.empty());
        lore.add(line("<yellow>Left +1 · Right -1"));
        lore.add(line("<yellow>Shift-left: max · Shift-right: remove"));
        m.lore(lore);
        if (lvl > 0) m.setEnchantmentGlintOverride(true);
        b.setItemMeta(m);
        return b;
    }

    private void itemClick(InventoryClickEvent e, Player p, ItemView v) {
        e.setCancelled(true);
        Session s = v.s;
        int raw = e.getRawSlot();
        if (raw < 0) return;
        if (raw >= 54) { // pick another item of theirs to edit
            int slot = e.getSlot();
            if (!empty(e.getCurrentItem())) later(() -> openItem(p, s, slot));
            return;
        }
        ItemStack it = current(p, s);
        if (empty(it)) {
            later(() -> open(p));
            return;
        }
        ClickType click = e.getClick();
        ItemMeta m = it.getItemMeta();
        switch (raw) {
            case 0 -> { if (s.page > 0) s.page--; }
            case 8 -> s.page++;
            case 45 -> {
                if (e.isShiftClick()) {
                    m.displayName(null);
                    it.setItemMeta(m);
                } else {
                    prompt(p, s, Prompt.ITEM_NAME);
                    return;
                }
            }
            case 46 -> {
                int n = switch (click) {
                    case SHIFT_LEFT -> it.getMaxStackSize();
                    case SHIFT_RIGHT -> 1;
                    case RIGHT -> it.getAmount() - 1;
                    default -> it.getAmount() + 1;
                };
                it.setAmount(Math.max(1, Math.min(n, it.getMaxStackSize())));
            }
            case 47 -> {
                if (pl.getConfig().getBoolean("editor.allow-unbreakable", true) && it.getType().getMaxDurability() > 0) {
                    m.setUnbreakable(!m.isUnbreakable());
                    it.setItemMeta(m);
                }
            }
            case 48 -> {
                Boolean g = m.hasEnchantmentGlintOverride() ? m.getEnchantmentGlintOverride() : null;
                m.setEnchantmentGlintOverride(g == null ? Boolean.TRUE : g ? Boolean.FALSE : null);
                it.setItemMeta(m);
            }
            case 49 -> {
                later(() -> open(p));
                return;
            }
            case 50 -> {
                if (m instanceof ArmorMeta am) {
                    List<TrimPattern> pats = sorted(RegistryKey.TRIM_PATTERN);
                    List<TrimMaterial> mats = sorted(RegistryKey.TRIM_MATERIAL);
                    ArmorTrim t = am.getTrim();
                    if (click == ClickType.SHIFT_RIGHT || pats.isEmpty() || mats.isEmpty()) {
                        am.setTrim(null);
                    } else {
                        TrimMaterial mat = t != null ? t.getMaterial() : prefer(mats, "amethyst");
                        am.setTrim(new ArmorTrim(mat, step(pats, t == null ? null : t.getPattern(), e.isRightClick())));
                    }
                    it.setItemMeta(am);
                } else if (m instanceof PotionMeta pm) {
                    List<PotionType> types = List.of(PotionType.values());
                    pm.setBasePotionType(step(types, pm.getBasePotionType(), e.isRightClick()));
                    it.setItemMeta(pm);
                }
            }
            case 51 -> {
                if (m instanceof ArmorMeta am) {
                    List<TrimPattern> pats = sorted(RegistryKey.TRIM_PATTERN);
                    List<TrimMaterial> mats = sorted(RegistryKey.TRIM_MATERIAL);
                    if (pats.isEmpty() || mats.isEmpty()) return;
                    ArmorTrim t = am.getTrim();
                    TrimPattern pat = t != null ? t.getPattern() : prefer(pats, "silence");
                    am.setTrim(new ArmorTrim(step(mats, t == null ? null : t.getMaterial(), e.isRightClick()), pat));
                    it.setItemMeta(am);
                }
            }
            case 52 -> {
                boolean allowConflicts = pl.getConfig().getBoolean("editor.allow-conflicting-enchants", false);
                for (Enchantment en : enchantsFor(it)) {
                    if (en.isCursed() || !en.canEnchantItem(it)) continue;
                    boolean clash = false;
                    for (Enchantment o : it.getEnchantments().keySet()) clash |= !o.equals(en) && en.conflictsWith(o);
                    if (!clash || allowConflicts) it.addUnsafeEnchantment(en, maxLevel(en));
                }
            }
            case 53 -> {
                for (Enchantment en : new ArrayList<>(it.getEnchantments().keySet())) it.removeEnchantment(en);
            }
            default -> {
                if (raw >= 9 && raw < 45 && raw - 9 < v.shown.size()) changeEnchant(p, it, v.shown.get(raw - 9), click);
                else return;
            }
        }
        p.getInventory().setItem(s.editing, it);
        fillItem(p, v);
    }

    private void changeEnchant(Player p, ItemStack it, Enchantment en, ClickType click) {
        int cur = it.getEnchantmentLevel(en), cap = maxLevel(en);
        int next = switch (click) {
            case LEFT -> cur + 1;
            case RIGHT -> cur - 1;
            case SHIFT_LEFT -> cur >= en.getMaxLevel() ? cap : en.getMaxLevel();
            case SHIFT_RIGHT -> 0;
            default -> cur;
        };
        next = Math.max(0, Math.min(next, cap));
        if (next == cur) return;
        if (next == 0) {
            it.removeEnchantment(en);
            return;
        }
        if (cur == 0 && !pl.getConfig().getBoolean("editor.allow-conflicting-enchants", false)) {
            for (Enchantment o : new ArrayList<>(it.getEnchantments().keySet())) {
                if (!o.equals(en) && en.conflictsWith(o)) {
                    it.removeEnchantment(o);
                    p.sendMessage(CrystalTrainer.mm(CrystalTrainer.PREFIX).append(o.description())
                            .append(Component.text(" was removed: it clashes with ", NamedTextColor.GRAY)).append(en.description()));
                }
            }
        }
        it.addUnsafeEnchantment(en, next);
    }

    private static <T extends Keyed> List<T> sorted(RegistryKey<T> key) {
        Registry<T> reg = RegistryAccess.registryAccess().getRegistry(key);
        return reg.stream().sorted(Comparator.comparing(t -> reg.getKeyOrThrow(t).value())).toList();
    }

    private static <T extends Keyed> T prefer(List<T> list, String id) {
        for (T t : list) if (t.getKey().value().equals(id)) return t;
        return list.get(0);
    }

    private static <T> T step(List<T> list, T cur, boolean back) {
        int i = cur == null ? -1 : list.indexOf(cur);
        if (i < 0) return back ? list.get(list.size() - 1) : list.get(0);
        return list.get(Math.floorMod(i + (back ? -1 : 1), list.size()));
    }

    private static String pretty(Keyed k) {
        return pretty(k.getKey().value());
    }

    private static String pretty(String id) {
        StringBuilder b = new StringBuilder();
        for (String w : id.toLowerCase(Locale.ROOT).split("_")) {
            if (w.isEmpty()) continue;
            if (!b.isEmpty()) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    // ---- typed names --------------------------------------------------------------------------

    private void prompt(Player p, Session s, Prompt what) {
        s.prompt = what;
        later(() -> {
            p.closeInventory();
            CrystalTrainer.msg(p, (what == Prompt.KIT_NAME ? "Type a <white>name for the kit</white> in chat (max 24 letters)."
                    : "Type the <white>item's new name</white> in chat (max 40 letters).")
                    + " Colours work: <red>\\<red></red>, <gold>\\<gold></gold>, <gradient:#ff55ff:#55ffff>\\<gradient:#ff55ff:#55ffff></gradient>, "
                    + "<bold>\\<bold></bold> or <aqua>&b</aqua> codes. Type <white>cancel</white> to keep the old one.");
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.prompt == Prompt.NONE) return;
        e.setCancelled(true);
        String text = PLAIN.serialize(e.message()).trim();
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(pl, () -> answer(p, s, text));
    }

    private void answer(Player p, Session s, String text) {
        if (sessions.get(p.getUniqueId()) != s || s.prompt == Prompt.NONE) return;
        Prompt what = s.prompt;
        s.prompt = Prompt.NONE;
        if (!text.equalsIgnoreCase("cancel")) {
            Component c = text.indexOf('&') >= 0 || text.indexOf('§') >= 0
                    ? LegacyComponentSerializer.legacyAmpersand().deserialize(text.replace('§', '&'))
                    : NAMES.deserialize(text);
            String plain = PLAIN.serialize(c).trim();
            int max = what == Prompt.KIT_NAME ? 24 : 40;
            if (plain.isEmpty() || Kits.slug(CrystalTrainer.MM.serialize(c)).isEmpty()) {
                CrystalTrainer.msg(p, "<red>That name needs at least one letter or number.");
            } else if (plain.length() > max) {
                CrystalTrainer.msg(p, "<red>Too long</red> (" + plain.length() + "/" + max + ").");
            } else if (what == Prompt.KIT_NAME) {
                s.name = CrystalTrainer.MM.serialize(c);
            } else {
                ItemStack it = current(p, s);
                if (!empty(it)) {
                    ItemMeta m = it.getItemMeta();
                    m.displayName(c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
                    it.setItemMeta(m);
                    p.getInventory().setItem(s.editing, it);
                }
            }
        }
        if (what == Prompt.ITEM_NAME && s.editing != null) openItem(p, s, s.editing);
        else open(p);
    }

    // ---- guards -------------------------------------------------------------------------------

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getInventory().getHolder(false);
        if (h instanceof ItemView) {
            e.setCancelled(true);
        } else if (h instanceof PickerView) {
            for (int r : e.getRawSlots()) {
                if (r < 54) {
                    e.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        InventoryHolder h = e.getInventory().getHolder(false);
        Session s = h instanceof PickerView v ? v.s : h instanceof ItemView v ? v.s : null;
        if (s == null || s.switching || s.prompt != Prompt.NONE) return;
        if (!(e.getPlayer() instanceof Player p) || sessions.get(p.getUniqueId()) != s) return;
        CrystalTrainer.msg(p, "Still editing " + s.name + "<gray>. Press <white>E</white> to arrange armor and offhand by hand. " + BUTTONS);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (editing(e.getPlayer())) {
            e.setCancelled(true);
            CrystalTrainer.msg(e.getPlayer(), "Use the <red>Bin</red> in the editor to get rid of items.");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (editing(e.getPlayer())) cancel(e.getPlayer(), null);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        abort(e.getEntity());
    }

    private void later(Runnable r) {
        Bukkit.getScheduler().runTask(pl, r);
    }
}
