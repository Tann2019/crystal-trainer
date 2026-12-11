package crystaltrainer;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** Parties, random teleports, and open-world battles. */
final class Arena implements Listener {
    private final CrystalTrainer pl;
    private final Random rnd = new Random();

    // ---- parties ------------------------------------------------------------------------------

    static final class Party {
        UUID leader;
        final LinkedHashSet<UUID> members = new LinkedHashSet<>();
    }

    final Map<UUID, Party> parties = new HashMap<>();
    private final Map<UUID, UUID> invites = new HashMap<>();
    private final Map<UUID, Long> inviteAt = new HashMap<>();

    // ---- battles ------------------------------------------------------------------------------

    static final class Battle {
        final Set<UUID> all = new LinkedHashSet<>(), alive = new LinkedHashSet<>();
        final Map<UUID, Integer> team = new HashMap<>();
        boolean teams, live, over;
        String kit;
        UUID owner;
    }

    final Map<UUID, Battle> inBattle = new HashMap<>();
    final Set<UUID> frozen = new HashSet<>();
    private final Map<UUID, Long> rtpAt = new HashMap<>();
    private static final String[] TEAM = {"<red>Red</red>", "<blue>Blue</blue>"};

    // ---- duel queue & challenges --------------------------------------------------------------

    /** kit id -> players waiting for a 1v1 with that kit, oldest first. */
    final Map<String, LinkedHashSet<UUID>> queues = new HashMap<>();
    private final Map<UUID, Long> queuedAt = new HashMap<>();
    private record Challenge(UUID from, Kits.Kit kit, long at) {}
    private final Map<UUID, Challenge> challenges = new HashMap<>();

    Arena(CrystalTrainer pl) {
        this.pl = pl;
        pl.getServer().getScheduler().runTaskTimer(pl, this::queueBar, 40L, 40L);
    }

    String queuedKit(UUID u) {
        for (Map.Entry<String, LinkedHashSet<UUID>> e : queues.entrySet()) if (e.getValue().contains(u)) return e.getKey();
        return null;
    }

    void joinQueue(Player p, Kits.Kit kit) {
        if (inLiveBattle(p)) {
            CrystalTrainer.msg(p, "You're in a battle already.");
            return;
        }
        String was = queuedKit(p.getUniqueId());
        if (kit.id.equals(was)) {
            CrystalTrainer.msg(p, "You're already queued for " + kit.name + "<gray>. <white>/queue leave</white> to stop.");
            return;
        }
        leaveQueue(p, true);
        LinkedHashSet<UUID> q = queues.computeIfAbsent(kit.id, k -> new LinkedHashSet<>());
        for (UUID u : new ArrayList<>(q)) {
            Player o = Bukkit.getPlayer(u);
            if (o == null) { q.remove(u); continue; }
            if (inLiveBattle(o) || pl.combat.tagged(o)) continue;
            q.remove(u);
            queuedAt.remove(u);
            CrystalTrainer.msg(o, "<green>Match found:</green> <white>" + p.getName() + "</white>!");
            CrystalTrainer.msg(p, "<green>Match found:</green> <white>" + o.getName() + "</white>!");
            start(o, List.of(o, p), kit, false);
            return;
        }
        q.add(p.getUniqueId());
        queuedAt.put(p.getUniqueId(), System.currentTimeMillis());
        CrystalTrainer.msg(p, "Queued for a " + kit.name + "<gray> 1v1. Waiting for an opponent... <white>/queue leave</white> to stop.");
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p) || queuedKit(o.getUniqueId()) != null || inLiveBattle(o)) continue;
            CrystalTrainer.msg(o, "<white>" + p.getName() + "</white> wants a " + kit.name + "<gray> 1v1. "
                    + "<click:run_command:'/queue " + kit.id + "'><hover:show_text:'Fight them'><green><bold>[FIGHT]</bold></green></hover></click>");
        }
    }

    boolean leaveQueue(Player p, boolean quiet) {
        boolean any = false;
        for (LinkedHashSet<UUID> q : queues.values()) any |= q.remove(p.getUniqueId());
        queuedAt.remove(p.getUniqueId());
        if (any && !quiet) CrystalTrainer.msg(p, "Left the queue.");
        return any;
    }

    private void queueBar() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Long> e : queuedAt.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || pl.combat.tagged(p)) continue;
            Kits.Kit k = pl.kits.get(queuedKit(e.getKey()));
            long s = (now - e.getValue()) / 1000;
            p.sendActionBar(CrystalTrainer.mm("<yellow>Queued: </yellow>" + (k == null ? "?" : k.name) + " <white>"
                    + String.format("%d:%02d", s / 60, s % 60) + "</white>  <dark_gray>/queue leave"));
        }
    }

    void challenge(Player from, Player to, Kits.Kit kit) {
        if (from.equals(to)) {
            CrystalTrainer.msg(from, "You can't duel yourself. Try <white>/dummy</white>.");
            return;
        }
        challenges.put(to.getUniqueId(), new Challenge(from.getUniqueId(), kit, System.currentTimeMillis()));
        CrystalTrainer.msg(from, "Challenged <white>" + to.getName() + "</white> to a " + kit.name + "<gray> duel.");
        CrystalTrainer.msg(to, "<white>" + from.getName() + "</white> challenged you to a " + kit.name + "<gray> duel. "
                + "<click:run_command:'/duel accept'><hover:show_text:'Accept the duel'><green><bold>[ACCEPT]</bold></green></hover></click>");
    }

    void acceptChallenge(Player p) {
        Challenge c = challenges.remove(p.getUniqueId());
        Player from = c == null ? null : Bukkit.getPlayer(c.from());
        Kits.Kit kit = c == null ? null : c.kit();
        if (from == null || kit == null || System.currentTimeMillis() - c.at() > 120_000) {
            CrystalTrainer.msg(p, "You have no duel challenge (they last 2 minutes).");
            return;
        }
        start(from, List.of(from, p), kit, false);
    }

    private void sync(Runnable r) {
        if (Bukkit.isPrimaryThread()) r.run();
        else Bukkit.getScheduler().runTask(pl, r);
    }

    // ---- safe spot finding --------------------------------------------------------------------

    private static final Set<Material> BAD = Set.of(Material.LAVA, Material.WATER, Material.MAGMA_BLOCK,
            Material.CACTUS, Material.POWDER_SNOW, Material.FIRE, Material.CAMPFIRE, Material.SOUL_CAMPFIRE,
            Material.SWEET_BERRY_BUSH, Material.POINTED_DRIPSTONE, Material.BUBBLE_COLUMN, Material.ICE,
            Material.PACKED_ICE, Material.BLUE_ICE);

    /** Checks the surface at x,z once the chunk is loaded. Completes on the main thread. */
    CompletableFuture<Location> safeAt(World w, int x, int z) {
        return w.getChunkAtAsync(x >> 4, z >> 4).thenApply(c -> {
            Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (top.getY() <= w.getMinHeight() + 1 || top.isLiquid() || BAD.contains(top.getType())) return null;
            if (!top.getType().isSolid()) return null;
            String biome = w.getBiome(x, top.getY(), z).getKey().getKey();
            if (biome.contains("ocean") || biome.contains("river")) return null;
            if (!top.getRelative(0, 1, 0).isPassable() || !top.getRelative(0, 2, 0).isPassable()) return null;
            Location l = top.getLocation().add(0.5, 1, 0.5);
            return w.getWorldBorder().isInside(l) ? l : null;
        });
    }

    CompletableFuture<Location> randomSpot(World w, int tries) {
        if (tries <= 0) return CompletableFuture.completedFuture(null);
        double min = pl.getConfig().getDouble("rtp.min-radius", 300), max = pl.getConfig().getDouble("rtp.max-radius", 2500);
        max = Math.min(max, w.getWorldBorder().getSize() / 2 - 32);
        min = Math.min(min, max);
        double r = Math.sqrt(min * min + rnd.nextDouble() * (max * max - min * min)), a = rnd.nextDouble() * Math.PI * 2;
        Location s = w.getSpawnLocation();
        int x = (int) (s.getX() + Math.cos(a) * r), z = (int) (s.getZ() + Math.sin(a) * r);
        return safeAt(w, x, z).thenCompose(l -> l != null ? CompletableFuture.completedFuture(l) : randomSpot(w, tries - 1));
    }

    private CompletableFuture<Location> spotNear(World w, Location c, double angle, double r, int tries) {
        int x = (int) Math.floor(c.getX() + Math.cos(angle) * r), z = (int) Math.floor(c.getZ() + Math.sin(angle) * r);
        return safeAt(w, x, z).thenCompose(l -> l != null || tries <= 0 ? CompletableFuture.completedFuture(l)
                : spotNear(w, c, angle + 0.45, Math.max(4, r * 0.85), tries - 1));
    }

    // ---- rtp ----------------------------------------------------------------------------------

    void rtp(Player p) {
        long cd = pl.getConfig().getLong("rtp.cooldown-seconds", 8) * 1000L;
        Long last = rtpAt.get(p.getUniqueId());
        if (last != null && System.currentTimeMillis() - last < cd) {
            CrystalTrainer.msg(p, "Wait <white>" + (int) Math.ceil((cd - (System.currentTimeMillis() - last)) / 1000.0) + "s</white> before /rtp again.");
            return;
        }
        rtpAt.put(p.getUniqueId(), System.currentTimeMillis());
        CrystalTrainer.msg(p, "Finding a random spot...");
        randomSpot(pl.world(), 30).thenAccept(l -> sync(() -> {
            if (!p.isOnline()) return;
            if (l == null) {
                CrystalTrainer.msg(p, "<red>Couldn't find a safe spot, try again.");
                return;
            }
            eliminate(p.getUniqueId(), "left the battle");
            leaveQueue(p, true);
            l.setYaw(rnd.nextFloat() * 360f);
            p.teleportAsync(l).thenRun(() -> sync(() -> {
                if (p.getInventory().isEmpty()) {
                    Kits.Kit k = pl.kits.lastKit(p);
                    if (k != null) pl.kits.apply(p, k);
                }
                CrystalTrainer.msg(p, "Teleported to <white>" + l.getBlockX() + ", " + l.getBlockZ() + "</white>.");
            }));
        })).exceptionally(ex -> {
            pl.getLogger().warning("rtp failed: " + ex);
            return null;
        });
    }

    // ---- battles ------------------------------------------------------------------------------

    boolean sameTeam(Player a, Player b) {
        Battle x = inBattle.get(a.getUniqueId());
        if (x == null || !x.teams || x != inBattle.get(b.getUniqueId())) return false;
        return x.team.get(a.getUniqueId()).equals(x.team.get(b.getUniqueId()));
    }

    boolean inLiveBattle(Player p) {
        Battle b = inBattle.get(p.getUniqueId());
        return b != null && !b.over && b.alive.contains(p.getUniqueId());
    }

    void start(Player starter, Collection<Player> players, Kits.Kit kit, boolean teams) {
        List<Player> list = new ArrayList<>(players);
        if (list.size() < 2) {
            CrystalTrainer.msg(starter, "<red>You need at least 2 players.</red> Make a party with "
                    + "<white>/party invite <name></white>, or use <white>/battle all</white>.");
            return;
        }
        for (Player p : list) {
            if (pl.combat.tagged(p)) {
                CrystalTrainer.msg(starter, "<white>" + p.getName() + "</white> is in combat, wait a few seconds.");
                return;
            }
            if (inLiveBattle(p)) {
                CrystalTrainer.msg(starter, "<white>" + p.getName() + "</white> is already in a battle.");
                return;
            }
        }
        for (Player p : list) {
            leaveQueue(p, true);
            pl.editor.abort(p);
        }
        Battle b = new Battle();
        b.kit = kit.id;
        b.teams = teams;
        b.owner = starter.getUniqueId();
        Collections.shuffle(list, rnd);
        for (int i = 0; i < list.size(); i++) {
            UUID u = list.get(i).getUniqueId();
            b.all.add(u);
            b.alive.add(u);
            if (teams) b.team.put(u, i % 2);
            inBattle.put(u, b);
        }
        String what = list.size() == 2 ? list.get(0).getName() + " vs " + list.get(1).getName() + "</white> duel"
                : starter.getName() + "</white> started a " + (teams ? "teams " : "") + "battle";
        for (Player p : list)
            CrystalTrainer.msg(p, "<white>" + what + " with the " + kit.name + "<gray> kit. Finding an open-world spot...");
        World w = pl.world();
        randomSpot(w, 30).thenAccept(center -> sync(() -> {
            if (b.over) return;
            if (center == null) {
                abort(b, "Couldn't find a safe spot. Try /battle again.");
                return;
            }
            int n = list.size();
            double r = Math.max(pl.getConfig().getDouble("battle.spread", 14), n * 2.5);
            double base = rnd.nextDouble() * Math.PI * 2;
            List<CompletableFuture<Location>> spots = new ArrayList<>();
            int[] perTeam = new int[2];
            for (int i = 0; i < n; i++) {
                double a;
                if (teams) {
                    int t = b.team.get(list.get(i).getUniqueId());
                    int k = perTeam[t]++;
                    a = base + t * Math.PI + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 0.35;
                } else {
                    a = base + Math.PI * 2 * i / n;
                }
                spots.add(spotNear(w, center, a, r, 8));
            }
            CompletableFuture.allOf(spots.toArray(CompletableFuture[]::new)).thenRun(() -> sync(() -> {
                if (b.over) return;
                for (int i = 0; i < n; i++) {
                    Player p = list.get(i);
                    if (!p.isOnline() || inBattle.get(p.getUniqueId()) != b) continue;
                    Location s = spots.get(i).join();
                    if (s == null) s = center.clone();
                    s.setDirection(center.toVector().subtract(s.toVector()).setY(0.0001));
                    s.setPitch(0);
                    frozen.add(p.getUniqueId());
                    p.teleportAsync(s).thenRun(() -> sync(() -> pl.kits.apply(p, kit)));
                }
                if (teams) {
                    for (int t = 0; t < 2; t++) {
                        final int team = t;
                        String names = b.all.stream().filter(u -> b.team.get(u) == team).map(this::name)
                                .collect(Collectors.joining(", "));
                        tell(b, TEAM[t] + " team: <white>" + names);
                    }
                }
                tell(b, "Location: <white>" + center.getBlockX() + ", " + center.getBlockZ());
                countdown(b);
            })).exceptionally(ex -> {
                pl.getLogger().warning("battle spots failed: " + ex);
                sync(() -> abort(b, "Something went wrong finding spots."));
                return null;
            });
        })).exceptionally(ex -> {
            pl.getLogger().warning("battle failed: " + ex);
            sync(() -> abort(b, "Something went wrong finding a spot."));
            return null;
        });
    }

    private String name(UUID u) {
        Player p = Bukkit.getPlayer(u);
        return p != null ? p.getName() : pl.store.p(u).getString("name", "?");
    }

    private void tell(Battle b, String mm) {
        for (UUID u : b.all) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) CrystalTrainer.msg(p, mm);
        }
    }

    private void countdown(Battle b) {
        int secs = Math.max(1, pl.getConfig().getInt("battle.countdown", 5));
        new BukkitRunnable() {
            int left = secs;

            @Override
            public void run() {
                if (b.over) {
                    cancel();
                    return;
                }
                for (UUID u : b.alive) {
                    Player p = Bukkit.getPlayer(u);
                    if (p == null) continue;
                    if (left > 0) {
                        p.showTitle(Title.title(CrystalTrainer.mm("<gold>" + left), CrystalTrainer.mm(
                                        b.teams ? "You're on " + TEAM[b.team.get(u)] : "<gray>Free for all"),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ZERO)));
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1f);
                    } else {
                        p.showTitle(Title.title(CrystalTrainer.mm("<red><bold>FIGHT!"), CrystalTrainer.mm(""),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(300))));
                        p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.4f);
                    }
                }
                if (left <= 0) {
                    frozen.removeAll(b.all);
                    b.live = true;
                    cancel();
                }
                left--;
            }
        }.runTaskTimer(pl, 10L, 20L);
    }

    private void abort(Battle b, String why) {
        b.over = true;
        frozen.removeAll(b.all);
        for (UUID u : b.all) pl.combat.untag(u);
        tell(b, "<red>" + why);
        for (UUID u : b.all) inBattle.remove(u, b);
    }

    /** Removes a player from their battle (death, leaving, teleporting away). */
    void eliminate(UUID u, String how) {
        Battle b = inBattle.get(u);
        frozen.remove(u);
        if (b == null) return;
        inBattle.remove(u);
        if (b.over || !b.alive.remove(u)) return;
        tell(b, "<white>" + name(u) + "</white> " + how + ". <dark_gray>(" + b.alive.size() + " left)");
        checkEnd(b);
    }

    private void checkEnd(Battle b) {
        if (b.over) return;
        Set<Integer> teamsLeft = b.alive.stream().map(u -> b.teams ? b.team.get(u) : u.hashCode()).collect(Collectors.toSet());
        if (teamsLeft.size() > 1) return;
        b.over = true;
        frozen.removeAll(b.all);
        for (UUID u : b.all) pl.combat.untag(u);
        String winners = b.alive.stream().map(this::name).collect(Collectors.joining(", "));
        String head = b.alive.isEmpty() ? "<yellow>Draw!" : b.teams
                ? TEAM[b.team.get(b.alive.iterator().next())] + " team wins! <gray>(" + winners + ")"
                : "<white>" + winners + "</white> <gold>wins the battle!";
        tell(b, head);
        for (UUID u : b.all) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) continue;
            boolean won = b.alive.contains(u);
            p.showTitle(Title.title(CrystalTrainer.mm(won ? "<gold><bold>VICTORY" : "<gray>Battle over"),
                    CrystalTrainer.mm(b.alive.isEmpty() ? "<yellow>Draw" : "<white>" + winners),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(3), Duration.ofMillis(500))));
        }
        int back = pl.getConfig().getInt("battle.return-to-spawn-after", 6);
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            for (UUID u : b.alive) {
                if (inBattle.get(u) != b) continue;
                inBattle.remove(u);
                Player p = Bukkit.getPlayer(u);
                if (p == null || p.isDead()) continue;
                p.teleportAsync(pl.spawn()).thenRun(() -> sync(() -> pl.combat.autoKit(p)));
                CrystalTrainer.msg(p, "Back at spawn. <white>/battle</white> for a rematch.");
            }
            for (UUID u : b.all) inBattle.remove(u, b);
        }, back * 20L);
    }

    void stop(Player p) {
        Battle b = inBattle.get(p.getUniqueId());
        if (b == null || b.over) {
            CrystalTrainer.msg(p, "You're not in a battle.");
            return;
        }
        if (!b.owner.equals(p.getUniqueId()) && !p.hasPermission("crystaltrainer.admin")) {
            CrystalTrainer.msg(p, "Only <white>" + name(b.owner) + "</white> (who started it) can stop it.");
            return;
        }
        abort(b, p.getName() + " stopped the battle.");
    }

    // ---- freeze during countdown --------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!frozen.contains(e.getPlayer().getUniqueId())) return;
        Location f = e.getFrom(), t = e.getTo();
        if (f.getX() != t.getX() || f.getZ() != t.getZ() || t.getY() > f.getY()) {
            Location back = f.clone();
            back.setYaw(t.getYaw());
            back.setPitch(t.getPitch());
            e.setTo(back);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onFrozenInteract(PlayerInteractEvent e) {
        if (frozen.contains(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && frozen.contains(p.getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        eliminate(u, "left the game");
        leaveParty(e.getPlayer(), true);
        leaveQueue(e.getPlayer(), true);
        invites.remove(u);
        challenges.remove(u);
        inviteAt.remove(u);
        rtpAt.remove(u);
    }

    // ---- party commands -----------------------------------------------------------------------

    Party party(Player p) {
        return parties.get(p.getUniqueId());
    }

    void invite(Player leader, Player target) {
        if (target.equals(leader)) {
            CrystalTrainer.msg(leader, "You can't invite yourself.");
            return;
        }
        Party pt = parties.get(leader.getUniqueId());
        if (pt != null && !pt.leader.equals(leader.getUniqueId())) {
            CrystalTrainer.msg(leader, "Only the party leader (<white>" + name(pt.leader) + "</white>) can invite.");
            return;
        }
        if (pt != null && pt.members.contains(target.getUniqueId())) {
            CrystalTrainer.msg(leader, "<white>" + target.getName() + "</white> is already in your party.");
            return;
        }
        invites.put(target.getUniqueId(), leader.getUniqueId());
        inviteAt.put(target.getUniqueId(), System.currentTimeMillis());
        CrystalTrainer.msg(leader, "Invited <white>" + target.getName() + "</white>.");
        CrystalTrainer.msg(target, "<white>" + leader.getName() + "</white> invited you to their party. "
                + "<click:run_command:'/party accept'><hover:show_text:'Join the party'><green><bold>[ACCEPT]</bold></green></hover></click>");
    }

    void accept(Player p) {
        UUID leaderId = invites.remove(p.getUniqueId());
        Long at = inviteAt.remove(p.getUniqueId());
        Player leader = leaderId == null ? null : Bukkit.getPlayer(leaderId);
        if (leader == null || at == null || System.currentTimeMillis() - at > 120_000) {
            CrystalTrainer.msg(p, "You have no party invite (they last 2 minutes).");
            return;
        }
        leaveParty(p, false);
        Party pt = parties.get(leaderId);
        if (pt == null) {
            pt = new Party();
            pt.leader = leaderId;
            pt.members.add(leaderId);
            parties.put(leaderId, pt);
        }
        pt.members.add(p.getUniqueId());
        parties.put(p.getUniqueId(), pt);
        tellParty(pt, "<white>" + p.getName() + "</white> joined the party. <dark_gray>(" + pt.members.size() + " players)");
    }

    void leaveParty(Player p, boolean quiet) {
        Party pt = parties.remove(p.getUniqueId());
        if (pt == null) return;
        pt.members.remove(p.getUniqueId());
        if (!quiet) CrystalTrainer.msg(p, "You left the party.");
        if (pt.members.size() <= 1) {
            tellParty(pt, "The party was disbanded.");
            for (UUID u : pt.members) parties.remove(u);
            pt.members.clear();
            return;
        }
        if (pt.leader.equals(p.getUniqueId())) pt.leader = pt.members.iterator().next();
        tellParty(pt, "<white>" + p.getName() + "</white> left. Leader: <white>" + name(pt.leader));
    }

    void kick(Player leader, String target) {
        Party pt = party(leader);
        if (pt == null || !pt.leader.equals(leader.getUniqueId())) {
            CrystalTrainer.msg(leader, "You're not a party leader.");
            return;
        }
        for (UUID u : pt.members) {
            if (name(u).equalsIgnoreCase(target) && !u.equals(leader.getUniqueId())) {
                Player t = Bukkit.getPlayer(u);
                if (t != null) leaveParty(t, false);
                return;
            }
        }
        CrystalTrainer.msg(leader, "<white>" + target + "</white> isn't in your party.");
    }

    void disband(Player leader) {
        Party pt = party(leader);
        if (pt == null || !pt.leader.equals(leader.getUniqueId())) {
            CrystalTrainer.msg(leader, "You're not a party leader.");
            return;
        }
        tellParty(pt, "The party was disbanded.");
        for (UUID u : pt.members) parties.remove(u);
        pt.members.clear();
    }

    void list(Player p) {
        Party pt = party(p);
        if (pt == null) {
            CrystalTrainer.msg(p, "You're not in a party. <white>/party invite <name></white>");
            return;
        }
        String names = pt.members.stream().map(u -> (u.equals(pt.leader) ? "<gold>★</gold>" : "") + "<white>" + name(u)
                + (Bukkit.getPlayer(u) == null ? " <dark_gray>(offline)" : "") + "</white>").collect(Collectors.joining("<gray>, "));
        CrystalTrainer.msg(p, "Party (" + pt.members.size() + "): " + names);
    }

    private void tellParty(Party pt, String mm) {
        for (UUID u : pt.members) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) CrystalTrainer.msg(p, mm);
        }
    }

    List<Player> partyOnline(Party pt) {
        List<Player> out = new ArrayList<>();
        for (UUID u : pt.members) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) out.add(p);
        }
        return out;
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
