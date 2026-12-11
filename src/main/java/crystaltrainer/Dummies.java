package crystaltrainer;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Training dummies: a frozen zombie in netherite armor (any build) with an endless totem.
 * Shows each hit's damage, running total and totem pops; resets after 4 seconds without hits.
 */
final class Dummies implements Listener {
    private final CrystalTrainer pl;
    private final NamespacedKey key;
    private final Map<UUID, Long> lastHit = new HashMap<>();
    private final Map<UUID, Integer> pops = new HashMap<>();
    private final Map<UUID, Double> total = new HashMap<>();

    Dummies(CrystalTrainer pl) {
        this.pl = pl;
        this.key = new NamespacedKey(pl, "dummy");
        pl.getServer().getScheduler().runTaskTimer(pl, this::tick, 20L, 20L);
    }

    boolean isDummy(Entity e) {
        return e instanceof Zombie && e.getPersistentDataContainer().has(key, PersistentDataType.STRING);
    }

    private String owner(Entity e) {
        return e.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    void spawn(Player p, Kits.Build build) {
        Location eye = p.getLocation();
        Location l = eye.clone().add(eye.getDirection().setY(0).normalize().multiply(3));
        l.setY(l.getWorld().getHighestBlockYAt(l) + 1);
        if (pl.inSafeZone(l)) {
            CrystalTrainer.msg(p, "Dummies can't go in the spawn safe zone. <white>/rtp</white> out first.");
            return;
        }
        int mine = 0;
        for (Zombie z : p.getWorld().getEntitiesByClass(Zombie.class))
            if (isDummy(z) && p.getUniqueId().toString().equals(owner(z))) mine++;
        if (mine >= 3) {
            CrystalTrainer.msg(p, "You already have 3 dummies. <white>/dummy clear</white> removes them.");
            return;
        }
        l.setDirection(eye.toVector().subtract(l.toVector()));
        l.setPitch(0);
        p.getWorld().spawn(l, Zombie.class, z -> {
            z.setAI(false);
            z.setAdult();
            z.setShouldBurnInDay(false);
            z.setSilent(true);
            z.setPersistent(true);
            z.setRemoveWhenFarAway(false);
            z.setCanPickupItems(false);
            z.customName(CrystalTrainer.mm("<light_purple>Dummy</light_purple> <gray>(" + build.title + ")"));
            z.setCustomNameVisible(true);
            z.getPersistentDataContainer().set(key, PersistentDataType.STRING, p.getUniqueId().toString());
            AttributeInstance own = z.getAttribute(Attribute.ARMOR);
            if (own != null) own.setBaseValue(0);        // zombies have 2 armor points of their own; players don't
            EntityEquipment eq = z.getEquipment();
            eq.setArmorContents(Kits.armor(build));
            eq.setItemInMainHand(null);
            eq.setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
            for (EquipmentSlot s : EquipmentSlot.values()) {
                try {
                    eq.setDropChance(s, 0f);
                } catch (IllegalArgumentException ignored) {
                    // body/saddle slots on mobs that don't have them
                }
            }
        });
        CrystalTrainer.msg(p, "Spawned a <light_purple>" + build.title + "</light_purple> dummy. It has endless totems; "
                + "hit it with crystals, anchors or your sword and watch the action bar.");
    }

    void clear(Player p) {
        int n = 0;
        for (World w : Bukkit.getWorlds())
            for (Zombie z : w.getEntitiesByClass(Zombie.class))
                if (isDummy(z) && (p.hasPermission("crystaltrainer.admin") || p.getUniqueId().toString().equals(owner(z)))) {
                    z.remove();
                    n++;
                }
        CrystalTrainer.msg(p, "Removed " + n + " dumm" + (n == 1 ? "y" : "ies") + ".");
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!isDummy(e.getEntity())) return;
        Zombie z = (Zombie) e.getEntity();
        UUID id = z.getUniqueId();
        double dealt = e.getFinalDamage();
        if (e.isApplicable(EntityDamageEvent.DamageModifier.ABSORPTION))
            dealt -= e.getDamage(EntityDamageEvent.DamageModifier.ABSORPTION); // absorption counts as damage taken
        lastHit.put(id, System.currentTimeMillis());
        double sum = total.merge(id, dealt, Double::sum);
        Player to = e.getDamageSource().getCausingEntity() instanceof Player p ? p : null;
        if (to == null) {
            String o = owner(z);
            to = o == null ? null : Bukkit.getPlayer(UUID.fromString(o));
        }
        if (to == null || to.getLocation().distanceSquared(z.getLocation()) > 64 * 64) return;
        String cause = e.getCause().name().toLowerCase(Locale.ROOT).replace("entity_", "").replace('_', ' ');
        to.sendActionBar(CrystalTrainer.mm("<light_purple>Dummy</light_purple>  <red>-" + fmt(dealt) + "❤</red> <dark_gray>("
                + cause + ")</dark_gray>  <gray>combo</gray> <white>" + fmt(sum) + "❤</white>  <gold>pops " + pops.getOrDefault(id, 0)));
    }

    private static String fmt(double hp) {
        return String.format(Locale.ROOT, "%.1f", hp / 2.0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPop(EntityResurrectEvent e) {
        if (!isDummy(e.getEntity())) return;
        Zombie z = (Zombie) e.getEntity();
        pops.merge(z.getUniqueId(), 1, Integer::sum);
        Bukkit.getScheduler().runTask(pl, () -> {
            if (z.isValid()) z.getEquipment().setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        });
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        if (!isDummy(e.getEntity())) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(EntityCombustEvent e) {
        if (isDummy(e.getEntity())) e.setCancelled(true);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Long> en : new HashMap<>(lastHit).entrySet()) {
            if (now - en.getValue() < 4000) continue;
            lastHit.remove(en.getKey());
            pops.remove(en.getKey());
            total.remove(en.getKey());
            Entity ent = Bukkit.getEntity(en.getKey());
            if (!(ent instanceof Zombie z) || !z.isValid()) continue;
            AttributeInstance max = z.getAttribute(Attribute.MAX_HEALTH);
            z.setHealth(max != null ? max.getValue() : 20);
            for (PotionEffect pe : z.getActivePotionEffects()) z.removePotionEffect(pe.getType());
            z.setAbsorptionAmount(0);
            z.setFireTicks(0);
            z.getEquipment().setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        }
    }
}
