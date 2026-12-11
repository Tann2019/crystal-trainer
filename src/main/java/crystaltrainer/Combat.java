package crystaltrainer;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.GameMode;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Combat tag, kill credit (crystals and anchors too), totem pops, deaths, spawn protection, join/respawn. */
final class Combat implements Listener {
    private final CrystalTrainer pl;
    private final Map<UUID, Long> tagUntil = new HashMap<>();
    private final Map<UUID, UUID> lastHit = new HashMap<>();
    private final Map<UUID, Long> lastHitAt = new HashMap<>();
    final Map<UUID, Integer> lifePops = new HashMap<>();

    /** Recent anchor detonations, so anchor damage (which has no attacker in vanilla) can be credited. */
    private record AnchorUse(UUID player, Location at, long time) {}
    private final Deque<AnchorUse> anchors = new ArrayDeque<>();

    Combat(CrystalTrainer pl) {
        this.pl = pl;
        pl.getServer().getScheduler().runTaskTimer(pl, this::tick, 10L, 10L);
    }

    private long tagMillis() {
        return pl.getConfig().getInt("combat-tag-seconds", 15) * 1000L;
    }

    boolean tagged(Player p) {
        Long t = tagUntil.get(p.getUniqueId());
        return t != null && t > System.currentTimeMillis();
    }

    int tagLeft(Player p) {
        Long t = tagUntil.get(p.getUniqueId());
        return t == null ? 0 : (int) Math.max(0, Math.ceil((t - System.currentTimeMillis()) / 1000.0));
    }

    void untag(UUID id) {
        tagUntil.remove(id);
    }

    private void tag(Player... ps) {
        long until = System.currentTimeMillis() + tagMillis();
        for (Player p : ps) {
            if (!tagged(p)) CrystalTrainer.msg(p, "<red>You're in combat.</red> Logging out now kills you.");
            tagUntil.put(p.getUniqueId(), until);
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        while (!anchors.isEmpty() && now - anchors.peekFirst().time() > 1500) anchors.pollFirst();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Long t = tagUntil.get(p.getUniqueId());
            if (t == null) continue;
            if (t > now) {
                p.sendActionBar(CrystalTrainer.mm("<red>⚔ Combat <white>" + tagLeft(p) + "s</white></red>"
                        + "  <dark_gray>|</dark_gray>  <gold>Totems <white>" + totems(p) + "</white></gold>"
                        + "  <dark_gray>|</dark_gray>  <green>" + Shop.money(pl.shop.balance(p.getUniqueId())) + "</green> <dark_gray>/shop</dark_gray>"));
            } else {
                tagUntil.remove(p.getUniqueId());
                p.sendActionBar(CrystalTrainer.mm("<green>You're out of combat."));
            }
        }
    }

    static int totems(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents())
            if (it != null && it.getType() == Material.TOTEM_OF_UNDYING) n += it.getAmount();
        return n;
    }

    // ---- damage & kill credit -----------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player v)) return;
        if (pl.arena.frozen.contains(v.getUniqueId())) {
            e.setCancelled(true);
            return;
        }
        EntityDamageEvent.DamageCause cause = e.getCause();
        boolean bypass = cause == EntityDamageEvent.DamageCause.VOID || cause == EntityDamageEvent.DamageCause.KILL
                || cause == EntityDamageEvent.DamageCause.WORLD_BORDER;
        if (!bypass && pl.inSafeZone(v.getLocation())) {
            e.setCancelled(true);
            return;
        }
        Player attacker = null;
        Entity src = e.getDamageSource().getCausingEntity();
        if (src instanceof Player a) attacker = a;
        else if (src == null && cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) attacker = anchorUser(v);
        if (attacker == null || attacker.equals(v)) return;
        if (pl.inSafeZone(attacker.getLocation()) && e.getDamageSource().getDirectEntity() == attacker) {
            e.setCancelled(true);
            return;
        }
        if (pl.arena.sameTeam(attacker, v)) {
            e.setCancelled(true);
            return;
        }
        tag(attacker, v);
        lastHit.put(v.getUniqueId(), attacker.getUniqueId());
        lastHitAt.put(v.getUniqueId(), System.currentTimeMillis());
    }

    private Player anchorUser(Player victim) {
        long now = System.currentTimeMillis();
        AnchorUse best = null;
        for (AnchorUse a : anchors) {
            if (now - a.time() > 1500 || !a.at().getWorld().equals(victim.getWorld())) continue;
            if (a.at().distanceSquared(victim.getLocation()) > 14 * 14) continue;
            if (best == null || a.time() > best.time()) best = a;
        }
        return best == null ? null : Bukkit.getPlayer(best.player());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        if (b.getType() != Material.RESPAWN_ANCHOR || !(b.getBlockData() instanceof RespawnAnchor ra)) return;
        if (e.useInteractedBlock() == Event.Result.DENY) return;       // frozen or protected: it won't go off
        if (ra.getCharges() > 0)
            anchors.addLast(new AnchorUse(e.getPlayer().getUniqueId(), b.getLocation().add(0.5, 0.5, 0.5),
                    System.currentTimeMillis()));
    }

    // ---- totem pops ---------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPop(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        int n = lifePops.merge(p.getUniqueId(), 1, Integer::sum);
        pl.store.add(p.getUniqueId(), "pops", 1);
        Component c = CrystalTrainer.mm("<gold>⛨</gold> <white>" + p.getName() + "</white> popped <gold>" + n
                + "</gold> " + (n == 1 ? "totem" : "totems") + " <dark_gray>(" + Math.max(0, totems(p) - 1)
                + " left)</dark_gray>");
        for (Player o : p.getWorld().getPlayers())
            if (o.getLocation().distanceSquared(p.getLocation()) < 96 * 96) o.sendMessage(c);
    }

    // ---- deaths -------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        Player v = e.getEntity();
        UUID vid = v.getUniqueId();
        if (!pl.getConfig().getBoolean("drop-items-on-death", false)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
        Player killer = v.getKiller();
        if (killer == null || killer.equals(v)) {
            killer = null;
            UUID a = lastHit.get(vid);
            Long at = lastHitAt.get(vid);
            if (a != null && at != null && System.currentTimeMillis() - at < tagMillis()) killer = Bukkit.getPlayer(a);
        }
        int pops = lifePops.getOrDefault(vid, 0);
        String popped = "<dark_gray>(popped " + pops + ")</dark_gray>";
        pl.store.add(vid, "deaths", 1);
        pl.store.p(vid).set("streak", 0);
        if (killer != null) {
            UUID kid = killer.getUniqueId();
            pl.store.p(killer);
            pl.store.add(kid, "kills", 1);
            pl.store.add(kid, "streak", 1);
            int streak = pl.store.p(kid).getInt("streak");
            if (streak > pl.store.p(kid).getInt("best")) pl.store.p(kid).set("best", streak);
            double hearts = (killer.getHealth() + killer.getAbsorptionAmount()) / 2.0;
            e.deathMessage(CrystalTrainer.mm("<red>☠</red> <white>" + v.getName() + "</white> " + popped
                    + " <gray>was killed by</gray> <white>" + killer.getName() + "</white> <red>["
                    + String.format("%.1f", hearts) + "❤]</red> <gold>[" + totems(killer) + " totems]</gold>"));
            killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.4f);
            long reward = pl.getConfig().getLong("shop.kill-reward", 2500);
            if (reward > 0) {
                pl.shop.addMoney(kid, reward);
                CrystalTrainer.msg(killer, "<gold>+" + Shop.money(reward) + "</gold> for killing <white>" + v.getName()
                        + "</white>. Balance <gold>" + Shop.money(pl.shop.balance(kid)) + "</gold>");
            }
            if (streak % 5 == 0)
                Bukkit.broadcast(CrystalTrainer.mm(CrystalTrainer.PREFIX + "<white>" + killer.getName()
                        + "</white> is on a <gold>" + streak + " kill streak</gold>!"));
        } else {
            Component base = e.deathMessage();
            Component tail = CrystalTrainer.mm(" " + popped);
            e.deathMessage(base == null ? CrystalTrainer.mm("<white>" + v.getName() + "</white> died ").append(tail)
                    : base.append(tail));
        }
        lifePops.remove(vid);
        tagUntil.remove(vid);
        lastHit.remove(vid);
        lastHitAt.remove(vid);
        pl.arena.eliminate(vid, killer == null ? "died" : "was killed by " + killer.getName());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        e.setRespawnLocation(pl.spawn());
        Player p = e.getPlayer();
        pl.getServer().getScheduler().runTask(pl, () -> {
            autoKit(p);
            pl.shop.topUp(p);
        });
    }

    void autoKit(Player p) {
        if (!p.isOnline() || p.isDead()) return;
        if (!pl.store.p(p).getBoolean("autokit", true)) return;
        Kits.Kit k = pl.kits.lastKit(p);
        if (k != null) pl.kits.apply(p, k);
    }

    // ---- join / quit --------------------------------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        boolean first = !pl.store.p(p.getUniqueId()).contains("name");
        pl.store.p(p);
        pl.store.dirty();
        if (pl.getConfig().getBoolean("join-at-spawn", true)) p.teleport(pl.spawn());
        if (p.getGameMode() == GameMode.ADVENTURE || p.getGameMode() == GameMode.SPECTATOR)
            p.setGameMode(GameMode.SURVIVAL);
        pl.getServer().getScheduler().runTaskLater(pl, () -> {
            autoKit(p);
            CrystalTrainer.msg(p, (first ? "Welcome! " : "") + "<white>/kits</white> menu  <dark_gray>·</dark_gray>  "
                    + "<white>/party invite</white>  <dark_gray>·</dark_gray>  <white>/battle</white>  "
                    + "<dark_gray>·</dark_gray>  <white>/rtp</white>  <dark_gray>·</dark_gray>  "
                    + "<white>/practice</white> for everything");
        }, 5L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (tagged(p) && !p.isDead()) {
            Bukkit.broadcast(CrystalTrainer.mm(CrystalTrainer.PREFIX + "<white>" + p.getName()
                    + "</white> <red>logged out in combat.</red>"));
            p.setHealth(0);
        }
        tagUntil.remove(p.getUniqueId());
        lifePops.remove(p.getUniqueId());
    }

    // ---- spawn protection ---------------------------------------------------------------------

    private boolean protectedFor(Player p, Location l) {
        if (!pl.inSafeZone(l)) return false;
        if (p != null && p.hasPermission("crystaltrainer.admin") && p.getGameMode() == GameMode.CREATIVE) return false;
        if (p != null) p.sendActionBar(CrystalTrainer.mm("<red>Spawn is protected. /rtp or /battle to fight."));
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (protectedFor(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (protectedFor(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        if (protectedFor(e.getPlayer(), e.getEntity().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (protectedFor(e.getPlayer(), e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> pl.inSafeZone(b.getLocation()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> pl.inSafeZone(b.getLocation()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && pl.inSafeZone(p.getLocation()) && e.getFoodLevel() < p.getFoodLevel())
            e.setCancelled(true);
    }
}
