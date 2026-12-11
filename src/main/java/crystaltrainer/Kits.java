package crystaltrainer;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

/** Kit definitions (from config), armor builds, and each player's saved layout per kit. */
final class Kits {

    /**
     * Armor enchant builds. Protection gives 1 EPF per level against everything; Blast Protection
     * gives 2 EPF per level against explosions only. EPF caps at 20 = 80% reduction.
     */
    enum Build {
        PROT("prot", "Full Protection",
                "Protection IV on all 4 pieces (16 EPF).",
                "Melee & arrows: <green>-64%</green>",
                "Crystals & anchors: <yellow>-64%</yellow>",
                "Best all-rounder; what most SMP gear is."),
        BLASTLEGS("blastlegs", "Blast Legs",
                "Blast Prot IV leggings, Prot IV elsewhere.",
                "Melee & arrows: <yellow>-48%</yellow>",
                "Crystals & anchors: <green>-80% (the cap)</green>",
                "Crystal meta: one blast piece hits the cap."),
        BLAST("blast", "Full Blast",
                "Blast Protection IV on all 4 pieces.",
                "Melee & arrows: <red>no enchant bonus</red>",
                "Crystals & anchors: <green>-80% (the cap)</green>",
                "Only worth it for pure explosive drills.");

        final String id, title;
        final String[] lore;

        Build(String id, String title, String... lore) {
            this.id = id;
            this.title = title;
            this.lore = lore;
        }

        static Build of(String s) {
            if (s == null) return null;
            for (Build b : values()) if (b.id.equalsIgnoreCase(s) || b.name().equalsIgnoreCase(s)) return b;
            return null;
        }

        /** piece: 0 boots, 1 leggings, 2 chestplate, 3 helmet. */
        Enchantment enchant(int piece) {
            return switch (this) {
                case PROT -> Enchantment.PROTECTION;
                case BLAST -> Enchantment.BLAST_PROTECTION;
                case BLASTLEGS -> piece == 1 ? Enchantment.BLAST_PROTECTION : Enchantment.PROTECTION;
            };
        }
    }

    static final class Kit {
        String id, name;
        Material icon;
        List<String> description;
        boolean armor;
        /** 0-35 inventory, 40 offhand. */
        final ItemStack[] slots = new ItemStack[41];
        /** Distinct items in the kit (amount 1) and how many of each the kit gives. */
        final List<ItemStack> protos = new ArrayList<>();
        int[] totals;
        String hash;
        /** Custom kits: who made it, which of their slots, and the exact armor (boots..helmet). */
        UUID owner;
        int customSlot;
        ItemStack[] armorItems;

        int protoIndex(ItemStack it) {
            int sameType = -1, typeCount = 0;
            for (int i = 0; i < protos.size(); i++) {
                ItemStack p = protos.get(i);
                if (p.isSimilar(it)) return i;
                if (p.getType() == it.getType()) {
                    sameType = i;
                    typeCount++;
                }
            }
            // a used sword is no longer "similar" (durability) - still the same kit item
            return typeCount == 1 ? sameType : -1;
        }
    }

    private final CrystalTrainer pl;
    final Map<String, Kit> kits = new LinkedHashMap<>();

    Kits(CrystalTrainer pl) {
        this.pl = pl;
        load();
    }

    void load() {
        kits.clear();
        ConfigurationSection root = pl.getConfig().getConfigurationSection("kits");
        if (root == null) return;
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Kit k = new Kit();
            k.id = id.toLowerCase(Locale.ROOT);
            k.name = s.getString("name", id);
            Material icon = Material.matchMaterial(s.getString("icon", "CHEST"));
            k.icon = icon != null ? icon : Material.CHEST;
            k.description = s.getStringList("description");
            k.armor = s.getBoolean("armor", true);
            StringBuilder hash = new StringBuilder(String.valueOf(k.armor));
            ConfigurationSection items = s.getConfigurationSection("items");
            if (items != null) {
                for (String key : items.getKeys(false)) {
                    String spec = items.getString(key, "");
                    hash.append(key).append('=').append(spec).append(';');
                    try {
                        ItemStack it = parse(spec);
                        for (int slot : slots(key)) k.slots[slot] = it.clone();
                    } catch (RuntimeException e) {
                        pl.getLogger().warning("Kit " + id + " slot " + key + ": " + e.getMessage());
                    }
                }
            }
            List<Integer> tot = new ArrayList<>();
            for (ItemStack it : k.slots) {
                if (it == null) continue;
                int idx = -1;
                for (int i = 0; i < k.protos.size(); i++) if (k.protos.get(i).isSimilar(it)) idx = i;
                if (idx < 0) {
                    ItemStack p = it.clone();
                    p.setAmount(1);
                    k.protos.add(p);
                    tot.add(0);
                    idx = k.protos.size() - 1;
                }
                tot.set(idx, tot.get(idx) + it.getAmount());
            }
            k.totals = tot.stream().mapToInt(Integer::intValue).toArray();
            k.hash = Integer.toHexString(hash.toString().hashCode());
            kits.put(k.id, k);
        }
    }

    Kit get(String id) {
        return id == null ? null : kits.get(id.toLowerCase(Locale.ROOT));
    }

    // ---- custom kits --------------------------------------------------------------------------

    int maxCustom() {
        return Math.max(1, Math.min(7, pl.getConfig().getInt("editor.custom-kits", 5)));
    }

    /** Lower-case letters and digits of a (MiniMessage) kit name, used to type it in commands. */
    static String slug(String name) {
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(CrystalTrainer.mm(name));
        return plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    Kit custom(UUID u, int n) {
        ConfigurationSection s = pl.store.p(u).getConfigurationSection("custom." + n);
        if (s == null) return null;
        Kit k = new Kit();
        k.owner = u;
        k.customSlot = n;
        k.id = "custom" + n;
        k.name = s.getString("name", "Custom " + n);
        k.description = List.of();
        k.armor = false;
        k.armorItems = new ItemStack[4];
        k.totals = new int[0];
        k.hash = "";
        ConfigurationSection items = s.getConfigurationSection("items");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                try {
                    int slot = Integer.parseInt(key);
                    ItemStack it = ItemStack.deserializeBytes(Base64.getDecoder().decode(items.getString(key, "")));
                    if (slot >= 36 && slot <= 39) k.armorItems[slot - 36] = it;
                    else if (slot >= 0 && slot <= 40) k.slots[slot] = it;
                } catch (RuntimeException e) {
                    pl.getLogger().warning("Custom kit " + n + " of " + u + " slot " + key + ": " + e);
                }
            }
        }
        k.icon = Material.CHEST;
        for (int i = 0; i < 9; i++) if (k.slots[i] != null) { k.icon = k.slots[i].getType(); break; }
        return k;
    }

    List<Kit> customs(Player p) {
        List<Kit> out = new ArrayList<>();
        for (int n = 1; n <= maxCustom(); n++) {
            Kit k = custom(p.getUniqueId(), n);
            if (k != null) out.add(k);
        }
        return out;
    }

    /** First empty custom slot, or -1. */
    int freeCustom(Player p) {
        for (int n = 1; n <= maxCustom(); n++) if (!pl.store.p(p).isConfigurationSection("custom." + n)) return n;
        return -1;
    }

    /** Saves the player's whole inventory (incl. armor and offhand) as custom kit n. Returns an error or null. */
    String saveCustom(Player p, int n, String name) {
        PlayerInventory inv = p.getInventory();
        Map<String, Object> items = new LinkedHashMap<>();
        for (int i = 0; i <= 40; i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || it.getType().isAir()) continue;
            items.put(String.valueOf(i), Base64.getEncoder().encodeToString(it.serializeAsBytes()));
        }
        if (items.isEmpty()) return "The kit is empty. Grab some items first.";
        ConfigurationSection s = pl.store.p(p);
        s.set("custom." + n, null);
        s.set("custom." + n + ".name", name);
        s.createSection("custom." + n + ".items", items);
        pl.store.dirty();
        return null;
    }

    void deleteCustom(Player p, int n) {
        ConfigurationSection s = pl.store.p(p);
        s.set("custom." + n, null);
        if (("custom" + n).equals(s.getString("last-kit"))) s.set("last-kit", null);
        pl.store.dirty();
    }

    /** A server kit by id, or one of p's custom kits by name, "customN" or its number. */
    Kit find(Player p, String arg) {
        Kit k = get(arg);
        if (k != null || arg == null) return k;
        String a = arg.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        for (Kit c : customs(p))
            if (c.id.equals(a) || slug(c.name).equals(a) || String.valueOf(c.customSlot).equals(a)) return c;
        return null;
    }

    List<String> names(Player p) {
        List<String> out = new ArrayList<>(kits.keySet());
        for (Kit c : customs(p)) out.add(slug(c.name).isEmpty() ? c.id : slug(c.name));
        return out;
    }

    Kit lastKit(Player p) {
        String last = pl.store.p(p).getString("last-kit");
        Kit k = null;
        if (last != null && last.startsWith("custom")) {
            try {
                k = custom(p.getUniqueId(), Integer.parseInt(last.substring(6)));
            } catch (NumberFormatException ignored) {
            }
        } else {
            k = get(last);
        }
        if (k == null) k = get(pl.getConfig().getString("default-kit", "crystal"));
        if (k == null && !kits.isEmpty()) k = kits.values().iterator().next();
        return k;
    }

    Build build(Player p) {
        Build b = Build.of(pl.store.p(p).getString("build"));
        if (b == null) b = Build.of(pl.getConfig().getString("default-build", "prot"));
        return b != null ? b : Build.PROT;
    }

    // ---- applying -----------------------------------------------------------------------------

    void apply(Player p, Kit k) {
        PlayerInventory inv = p.getInventory();
        inv.clear();
        p.setItemOnCursor(null);
        if (k.owner != null) {
            for (int s = 0; s < k.slots.length; s++) if (k.slots[s] != null) inv.setItem(s, k.slots[s].clone());
            ItemStack[] armor = new ItemStack[4];
            for (int i = 0; i < 4; i++) armor[i] = k.armorItems[i] == null ? null : k.armorItems[i].clone();
            inv.setArmorContents(armor);
            heal(p);
            if (k.owner.equals(p.getUniqueId())) {
                pl.store.p(p).set("last-kit", k.id);
                pl.store.dirty();
            }
            return;
        }
        if (k.armor) inv.setArmorContents(armor(build(p)));
        List<String> layout = layout(p, k);
        if (layout == null) {
            for (int s = 0; s < k.slots.length; s++) if (k.slots[s] != null) inv.setItem(s, k.slots[s].clone());
        } else {
            int[] left = k.totals.clone();
            for (String e : layout) {
                String[] f = e.split(":");
                if (f.length != 3) continue;
                int slot = Integer.parseInt(f[0]), idx = Integer.parseInt(f[1]), amt = Integer.parseInt(f[2]);
                if (idx < 0 || idx >= left.length || amt <= 0 || amt > left[idx]) continue;
                ItemStack it = k.protos.get(idx).clone();
                it.setAmount(amt);
                inv.setItem(slot, it);
                left[idx] -= amt;
            }
            // anything the saved layout didn't place (used up when it was saved) goes in free slots
            for (int i = 0; i < left.length; i++) {
                ItemStack proto = k.protos.get(i);
                while (left[i] > 0) {
                    int n = Math.min(left[i], proto.getMaxStackSize());
                    ItemStack it = proto.clone();
                    it.setAmount(n);
                    left[i] -= n;
                    if (!inv.addItem(it).isEmpty()) break;
                }
            }
        }
        heal(p);
        pl.store.p(p).set("last-kit", k.id);
        pl.store.dirty();
    }

    static void heal(Player p) {
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max != null ? max.getValue() : 20);
        p.setAbsorptionAmount(0);
        p.setFoodLevel(20);
        p.setSaturation(20);
        p.setFireTicks(0);
        p.setFallDistance(0);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
    }

    /** boots, leggings, chestplate, helmet - the order setArmorContents wants. */
    static ItemStack[] armor(Build b) {
        Material[] mats = {Material.NETHERITE_BOOTS, Material.NETHERITE_LEGGINGS, Material.NETHERITE_CHESTPLATE,
                Material.NETHERITE_HELMET};
        ItemStack[] out = new ItemStack[4];
        for (int i = 0; i < 4; i++) {
            ItemStack it = new ItemStack(mats[i]);
            ItemMeta m = it.getItemMeta();
            m.addEnchant(b.enchant(i), 4, true);
            m.addEnchant(Enchantment.UNBREAKING, 3, true);
            m.addEnchant(Enchantment.MENDING, 1, true);
            if (i == 0) m.addEnchant(Enchantment.FEATHER_FALLING, 4, true);
            it.setItemMeta(m);
            out[i] = it;
        }
        return out;
    }

    // ---- layouts ------------------------------------------------------------------------------

    private List<String> layout(Player p, Kit k) {
        ConfigurationSection s = pl.store.p(p).getConfigurationSection("layouts." + k.id);
        if (s == null) return null;
        if (!k.hash.equals(s.getString("hash"))) {
            CrystalTrainer.msg(p, "The <white>" + k.id + "</white> kit changed, so your saved layout was reset.");
            pl.store.p(p).set("layouts." + k.id, null);
            return null;
        }
        return s.getStringList("slots");
    }

    /** Saves the player's current inventory arrangement as their layout for k. Returns an error or null. */
    String saveLayout(Player p, Kit k) {
        PlayerInventory inv = p.getInventory();
        int[] got = new int[k.protos.size()];
        List<String> entries = new ArrayList<>();
        int[] slots = IntStream.concat(IntStream.rangeClosed(0, 35), IntStream.of(40)).toArray();
        for (int slot : slots) {
            ItemStack it = inv.getItem(slot);
            if (it == null || it.getType().isAir()) continue;
            int idx = k.protoIndex(it);
            if (idx < 0) return "The " + k.id + " kit has no " + it.getType().name().toLowerCase(Locale.ROOT) + ".";
            got[idx] += it.getAmount();
            entries.add(slot + ":" + idx + ":" + it.getAmount());
        }
        for (int i = 0; i < got.length; i++) {
            if (got[i] > k.totals[i])
                return "You have more " + k.protos.get(i).getType().name().toLowerCase(Locale.ROOT)
                        + " than the kit gives. Load the kit fresh with /kit " + k.id + " first.";
        }
        if (entries.isEmpty()) return "Your inventory is empty. Load the kit, arrange it, then /kit save.";
        ConfigurationSection s = pl.store.p(p);
        s.set("layouts." + k.id + ".hash", k.hash);
        s.set("layouts." + k.id + ".slots", entries);
        pl.store.dirty();
        return null;
    }

    void resetLayout(Player p, Kit k) {
        pl.store.p(p).set("layouts." + k.id, null);
        pl.store.dirty();
    }

    // ---- parsing ------------------------------------------------------------------------------

    static int[] slots(String key) {
        key = key.trim().toLowerCase(Locale.ROOT);
        if (key.equals("offhand")) return new int[]{40};
        int a, b;
        if (key.contains("-")) {
            String[] f = key.split("-");
            a = Integer.parseInt(f[0].trim());
            b = Integer.parseInt(f[1].trim());
        } else {
            a = b = Integer.parseInt(key);
        }
        if (a < 0 || b > 35 || a > b) throw new IllegalArgumentException("slots must be 0-35 or offhand");
        return IntStream.rangeClosed(a, b).toArray();
    }

    static ItemStack parse(String spec) {
        String[] t = spec.trim().split("\\s+");
        Material m = Material.matchMaterial(t[0]);
        if (m == null || !m.isItem()) throw new IllegalArgumentException("unknown item '" + t[0] + "'");
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        Registry<Enchantment> enchants = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        int amount = 1;
        for (int i = 1; i < t.length; i++) {
            String tok = t[i].toLowerCase(Locale.ROOT);
            if (tok.matches("\\d+")) {
                amount = Integer.parseInt(tok);
            } else if (tok.startsWith("potion:")) {
                if (!(meta instanceof PotionMeta pm)) throw new IllegalArgumentException(m + " can't hold a potion");
                pm.setBasePotionType(PotionType.valueOf(tok.substring(7).toUpperCase(Locale.ROOT)));
            } else if (tok.contains(":")) {
                String[] kv = tok.split(":");
                Enchantment e = enchants.get(NamespacedKey.minecraft(kv[0]));
                if (e == null) throw new IllegalArgumentException("unknown enchant '" + kv[0] + "'");
                meta.addEnchant(e, Integer.parseInt(kv[1]), true);
            } else {
                throw new IllegalArgumentException("don't understand '" + tok + "'");
            }
        }
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, Math.min(amount, it.getMaxStackSize())));
        return it;
    }
}
