package crystaltrainer;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class Commands implements CommandExecutor, TabCompleter {
    private final CrystalTrainer pl;

    Commands(CrystalTrainer pl) {
        this.pl = pl;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String name = c.getName().toLowerCase(Locale.ROOT);
        switch (name) {
            case "practice" -> { help(s); return true; }
            case "stats" -> { stats(s, a); return true; }
            case "top" -> { top(s, a); return true; }
            case "bal" -> { bal(s, a); return true; }
            case "buildspawn" -> { if (!(s instanceof Player)) { buildSpawn(s); return true; } }
            case "eco" -> { eco(s, a); return true; }
            default -> { }
        }
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        switch (name) {
            case "kit" -> kit(p, a);
            case "kits" -> {
                if (pl.editor.editing(p)) pl.editor.open(p);
                else p.openInventory(new Menu(pl, p).getInventory());
            }
            case "build" -> build(p, a);
            case "autokit" -> {
                boolean now = !pl.store.p(p).getBoolean("autokit", true);
                pl.store.p(p).set("autokit", now);
                pl.store.dirty();
                CrystalTrainer.msg(p, "Auto-kit on join/respawn: " + (now ? "<green>ON" : "<red>OFF"));
            }
            case "rtp" -> { if (!blocked(p)) pl.arena.rtp(p); }
            case "battle" -> battle(p, a);
            case "party" -> party(p, a);
            case "spawn" -> {
                if (blocked(p)) return true;
                pl.arena.eliminate(p.getUniqueId(), "went back to spawn");
                p.teleportAsync(pl.spawn());
                CrystalTrainer.msg(p, "Teleported to spawn.");
            }
            case "dummy" -> dummy(p, a);
            case "shop" -> pl.shop.openFor(p);
            case "queue" -> {
                String x = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "";
                if (x.equals("leave") || x.equals("stop") || x.equals("cancel")) {
                    if (!pl.arena.leaveQueue(p, false)) CrystalTrainer.msg(p, "You're not in a queue.");
                    return true;
                }
                Kits.Kit k = x.isEmpty() ? pl.kits.lastKit(p) : pl.kits.get(x);
                if (k != null && k.owner != null) {
                    CrystalTrainer.msg(p, "The queue uses server kits so it's fair: <white>/queue " + String.join("|", pl.kits.kits.keySet())
                            + "</white>. Fight friends with your custom kit using <white>/duel <player> " + Kits.slug(k.name) + "</white>.");
                    return true;
                }
                if (k == null) { CrystalTrainer.msg(p, "Kits: <white>" + String.join(", ", pl.kits.kits.keySet())); return true; }
                if (!blocked(p)) pl.arena.joinQueue(p, k);
            }
            case "duel" -> {
                if (a.length == 0) { CrystalTrainer.msg(p, "<white>/duel <player> [kit]</white> or <white>/duel accept</white>"); return true; }
                if (a[0].equalsIgnoreCase("accept")) { if (!blocked(p)) pl.arena.acceptChallenge(p); return true; }
                Player t = Bukkit.getPlayerExact(a[0]);
                if (t == null) { CrystalTrainer.msg(p, "<white>" + a[0] + "</white> isn't online."); return true; }
                Kits.Kit k = a.length > 1 ? pl.kits.find(p, a[1]) : pl.kits.lastKit(p);
                if (k == null) { CrystalTrainer.msg(p, "Kits: <white>" + String.join(", ", pl.kits.names(p))); return true; }
                if (!blocked(p)) pl.arena.challenge(p, t, k);
            }
            case "buildspawn" -> buildSpawn(p);
            default -> { return false; }
        }
        return true;
    }

    private boolean blocked(Player p) {
        if (pl.arena.frozen.contains(p.getUniqueId())) {
            CrystalTrainer.msg(p, "Wait for the countdown.");
            return true;
        }
        if (pl.combat.tagged(p)) {
            CrystalTrainer.msg(p, "<red>You're in combat</red> for <white>" + pl.combat.tagLeft(p) + "s</white>.");
            return true;
        }
        if (pl.editor.editing(p)) {
            CrystalTrainer.msg(p, "You're editing a kit. " + Editor.BUTTONS);
            return true;
        }
        return false;
    }

    private void help(CommandSender s) {
        String[] lines = {
                "<light_purple><bold>Crystal PvP practice</bold></light_purple>",
                "<white>/kits</white> <dark_gray>-</dark_gray> menu: pick a kit and armor build",
                "<white>/kit [name]</white> <dark_gray>-</dark_gray> load a kit (no name = reload yours). Kits: " + String.join(", ", pl.kits.kits.keySet()),
                "<white>/kit save</white> <dark_gray>-</dark_gray> save your current hotbar/inventory layout for that kit",
                "<white>/kit create [kit]</white> <dark_gray>-</dark_gray> build a custom kit (items, enchants, names, trims). <white>/kit edit <name></white>, <white>/kit delete <name></white>",
                "<white>/kit reset</white> <dark_gray>-</dark_gray> back to the default layout",
                "<white>/build prot|blastlegs|blast</white> <dark_gray>-</dark_gray> armor enchant build",
                "<white>/autokit</white> <dark_gray>-</dark_gray> toggle auto-equip on join/respawn",
                "<white>/party invite <name></white>, <white>accept</white>, <white>leave</white>, <white>list</white>, <white>kick</white>",
                "<white>/queue [kit]</white> <dark_gray>-</dark_gray> get paired with a random opponent for a 1v1 (<white>/queue leave</white>)",
                "<white>/duel <player> [kit]</white> <dark_gray>-</dark_gray> challenge someone to a 1v1 (<white>/duel accept</white>)",
                "<white>/battle [kit] [teams]</white> <dark_gray>-</dark_gray> teleport your party somewhere random and fight",
                "<white>/battle all [kit] [teams]</white> <dark_gray>-</dark_gray> same, with everyone online",
                "<white>/battle stop</white> <dark_gray>-</dark_gray> end the battle you started",
                "<white>/rtp</white> <dark_gray>-</dark_gray> random teleport alone",
                "<white>/shop</white> <dark_gray>-</dark_gray> quick-buy totems, xp, crystals, armor mid-fight (click = 1, shift = 5). <white>/bal</white>",
                "<white>/dummy [build]</white> <dark_gray>-</dark_gray> damage-reading training dummy (<white>/dummy clear</white>)",
                "<white>/stats [player]</white>, <white>/top [kills|pops|best|kdr]</white>, <white>/spawn</white>",
        };
        for (String l : lines) s.sendMessage(CrystalTrainer.mm("<gray>" + l));
    }

    // ---- kits ---------------------------------------------------------------------------------

    private void kit(Player p, String[] a) {
        String sub = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "";
        if (pl.editor.editing(p)) {
            switch (sub) {
                case "save" -> pl.editor.save(p);
                case "cancel" -> pl.editor.cancel(p, "Edit cancelled, nothing was saved.");
                default -> pl.editor.open(p);
            }
            return;
        }
        if (sub.equals("list")) {
            CrystalTrainer.msg(p, "Kits: <white>" + String.join(", ", pl.kits.names(p)));
            return;
        }
        Kits.Kit current = pl.kits.lastKit(p);
        if (sub.equals("edit") || sub.equals("editor") || sub.equals("create") || sub.equals("new")) {
            editKit(p, sub, a.length > 1 ? a[1] : null, current);
            return;
        }
        if (sub.equals("cancel")) {
            CrystalTrainer.msg(p, "You're not editing a kit.");
            return;
        }
        if (sub.equals("delete") || sub.equals("remove")) {
            Kits.Kit k = a.length > 1 ? pl.kits.find(p, a[1]) : null;
            if (k == null || k.owner == null) {
                CrystalTrainer.msg(p, "<white>/kit delete <name></white>. Your custom kits: <white>"
                        + pl.kits.customs(p).stream().map(x -> Kits.slug(x.name)).collect(Collectors.joining(", ")));
                return;
            }
            pl.kits.deleteCustom(p, k.customSlot);
            CrystalTrainer.msg(p, "Deleted " + k.name + "<gray>.");
            return;
        }
        if ((sub.equals("save") || sub.equals("reset")) && current != null && current.owner != null) {
            CrystalTrainer.msg(p, "Custom kits keep the layout you saved in the editor. <white>/kit edit " + Kits.slug(current.name) + "</white> to change it.");
            return;
        }
        if (sub.equals("save")) {
            if (current == null) return;
            String err = pl.kits.saveLayout(p, current);
            CrystalTrainer.msg(p, err == null ? "<green>Saved your layout for " + current.name + "<green>.</green> You'll get it this way from now on."
                    : "<red>" + err);
            return;
        }
        if (sub.equals("reset")) {
            if (current == null) return;
            if (blocked(p)) return;
            pl.kits.resetLayout(p, current);
            pl.kits.apply(p, current);
            CrystalTrainer.msg(p, "Layout for " + current.name + "<gray> reset to default.");
            return;
        }
        Kits.Kit k = sub.isEmpty() ? current : pl.kits.find(p, sub);
        if (k == null) {
            CrystalTrainer.msg(p, "No kit called <white>" + sub + "</white>. Kits: <white>" + String.join(", ", pl.kits.names(p)));
            return;
        }
        if (blocked(p)) return;
        if (pl.arena.inLiveBattle(p)) {
            CrystalTrainer.msg(p, "<red>No refilling mid-battle.</red>");
            return;
        }
        pl.kits.apply(p, k);
        CrystalTrainer.msg(p, "Equipped " + k.name + (k.owner != null ? "<gray>." : "<gray> with <white>" + pl.kits.build(p).title + "</white> armor."));
    }

    /** /kit edit [name], /kit create [kit|empty]. */
    private void editKit(Player p, String sub, String arg, Kits.Kit current) {
        if (blocked(p)) return;
        boolean create = sub.equals("create") || sub.equals("new");
        boolean empty = arg != null && (arg.equalsIgnoreCase("empty") || arg.equalsIgnoreCase("blank"));
        Kits.Kit base = arg == null ? current : empty ? null : pl.kits.find(p, arg);
        if (arg != null && !empty && base == null) {
            CrystalTrainer.msg(p, "No kit called <white>" + arg + "</white>. Kits: <white>" + String.join(", ", pl.kits.names(p)) + "</white>, or <white>empty</white>.");
            return;
        }
        if (!create && base != null && base.owner != null) {
            pl.editor.begin(p, base.customSlot, base, base.name);
            return;
        }
        int n = pl.kits.freeCustom(p);
        if (n < 0) {
            CrystalTrainer.msg(p, "<red>All " + pl.kits.maxCustom() + " custom kit slots are used.</red> <white>/kit delete <name></white> one first.");
            return;
        }
        String name = base == null ? "Custom " + n
                : base.owner != null ? base.name + " 2" : CrystalTrainer.MM.escapeTags(Menu.plainName(base.name)) + " Custom";
        pl.editor.begin(p, n, base, name);
    }

    private void build(Player p, String[] a) {
        Kits.Build b = a.length > 0 ? Kits.Build.of(a[0]) : null;
        if (b == null) {
            Kits.Build cur = pl.kits.build(p);
            CrystalTrainer.msg(p, "Your build: <white>" + cur.title + "</white>. Options:");
            for (Kits.Build x : Kits.Build.values())
                p.sendMessage(CrystalTrainer.mm("  <white>" + x.id + "</white> <dark_gray>-</dark_gray> <gray>" + x.lore[0] + " " + x.lore[1] + ", " + x.lore[2]));
            return;
        }
        pl.store.p(p).set("build", b.id);
        pl.store.dirty();
        CrystalTrainer.msg(p, "Armor build set to <white>" + b.title + "</white>. <white>/kit</white> to reload with it.");
    }

    // ---- battles & parties --------------------------------------------------------------------

    private void battle(Player p, String[] a) {
        boolean all = false, teams = false;
        Kits.Kit kit = null;
        for (String arg : a) {
            String x = arg.toLowerCase(Locale.ROOT);
            switch (x) {
                case "stop", "end", "cancel" -> { pl.arena.stop(p); return; }
                case "all", "everyone", "ffa" -> all = true;
                case "teams", "team", "2v2", "duos" -> teams = true;
                default -> {
                    kit = pl.kits.find(p, x);
                    if (kit == null) {
                        CrystalTrainer.msg(p, "Unknown option <white>" + arg + "</white>. <white>/battle [all] [kit] [teams]</white>, kits: "
                                + String.join(", ", pl.kits.names(p)));
                        return;
                    }
                }
            }
        }
        if (kit == null) kit = pl.kits.lastKit(p);
        if (kit == null) return;
        List<Player> players;
        if (all) {
            if (!p.hasPermission("crystaltrainer.battle.all")) {
                CrystalTrainer.msg(p, "You can't start a battle with everyone here. Use <white>/party invite <name></white> and <white>/battle</white>.");
                return;
            }
            players = Bukkit.getOnlinePlayers().stream().filter(x -> x.getGameMode() != GameMode.SPECTATOR)
                    .collect(Collectors.toCollection(ArrayList::new));
        } else {
            Arena.Party pt = pl.arena.party(p);
            if (pt == null) {
                CrystalTrainer.msg(p, "You're not in a party. <white>/party invite <name></white> first, or <white>/battle all</white>.");
                return;
            }
            if (!pt.leader.equals(p.getUniqueId())) {
                CrystalTrainer.msg(p, "Only the party leader can start a battle.");
                return;
            }
            players = pl.arena.partyOnline(pt);
        }
        pl.arena.start(p, players, kit, teams);
    }

    private void party(Player p, String[] a) {
        String sub = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "invite", "inv", "add" -> {
                if (a.length < 2) { CrystalTrainer.msg(p, "<white>/party invite <name></white>"); return; }
                Player t = Bukkit.getPlayerExact(a[1]);
                if (t == null) { CrystalTrainer.msg(p, "<white>" + a[1] + "</white> isn't online."); return; }
                pl.arena.invite(p, t);
            }
            case "accept", "join" -> pl.arena.accept(p);
            case "leave", "quit" -> {
                if (pl.arena.party(p) == null) CrystalTrainer.msg(p, "You're not in a party.");
                else pl.arena.leaveParty(p, false);
            }
            case "kick", "remove" -> {
                if (a.length < 2) { CrystalTrainer.msg(p, "<white>/party kick <name></white>"); return; }
                pl.arena.kick(p, a[1]);
            }
            case "disband" -> pl.arena.disband(p);
            case "list", "info" -> pl.arena.list(p);
            default -> {
                // "/party Steve" invites Steve
                Player t = Bukkit.getPlayerExact(a[0]);
                if (t != null) pl.arena.invite(p, t);
                else CrystalTrainer.msg(p, "<white>/party invite|accept|leave|kick|list|disband</white>");
            }
        }
    }

    private void dummy(Player p, String[] a) {
        if (a.length > 0 && (a[0].equalsIgnoreCase("clear") || a[0].equalsIgnoreCase("remove"))) {
            pl.dummies.clear(p);
            return;
        }
        Kits.Build b = a.length > 0 ? Kits.Build.of(a[0]) : pl.kits.build(p);
        if (b == null) {
            CrystalTrainer.msg(p, "<white>/dummy [prot|blastlegs|blast]</white> or <white>/dummy clear</white>");
            return;
        }
        pl.dummies.spawn(p, b);
    }

    private void buildSpawn(CommandSender s) {
        if (!s.hasPermission("crystaltrainer.admin")) { CrystalTrainer.msg(s, "<red>Ops only."); return; }
        org.bukkit.World w = pl.world();
        org.bukkit.Location c = s instanceof Player p && p.getWorld().equals(w) ? p.getLocation() : w.getSpawnLocation();
        org.bukkit.Location sp = SpawnBuilder.build(pl, w, c.getBlockX(), c.getBlockZ());
        w.getWorldBorder().setCenter(sp);
        CrystalTrainer.msg(s, "Built the spawn island at <white>" + sp.getBlockX() + " " + sp.getBlockY() + " " + sp.getBlockZ()
                + "</white> and made it world spawn.");
        if (s instanceof Player p) p.teleport(pl.spawn());
    }

    // ---- money --------------------------------------------------------------------------------

    private UUID lookup(String name) {
        Player t = Bukkit.getPlayerExact(name);
        if (t != null) return t.getUniqueId();
        ConfigurationSection ps = pl.store.players();
        for (String k : ps.getKeys(false))
            if (name.equalsIgnoreCase(ps.getString(k + ".name"))) return UUID.fromString(k);
        return null;
    }

    private void bal(CommandSender s, String[] a) {
        UUID id = a.length > 0 ? lookup(a[0]) : s instanceof Player p ? p.getUniqueId() : null;
        if (id == null) { CrystalTrainer.msg(s, "Who? <white>/bal [player]</white>"); return; }
        CrystalTrainer.msg(s, "<white>" + pl.store.p(id).getString("name", "?") + "</white>: <gold>"
                + Shop.money(pl.shop.balance(id)) + "</gold> <dark_gray>(/shop to quick-buy)");
    }

    private void eco(CommandSender s, String[] a) {
        if (!s.hasPermission("crystaltrainer.eco")) { CrystalTrainer.msg(s, "<red>Ops only."); return; }
        if (a.length < 3) { CrystalTrainer.msg(s, "<white>/eco give|set <player> <amount></white>"); return; }
        UUID id = lookup(a[1]);
        long n;
        try { n = Long.parseLong(a[2]); } catch (NumberFormatException e) { CrystalTrainer.msg(s, "Amount must be a number."); return; }
        if (id == null) { CrystalTrainer.msg(s, "No player <white>" + a[1]); return; }
        if (a[0].equalsIgnoreCase("set")) pl.shop.addMoney(id, n - pl.shop.balance(id));
        else pl.shop.addMoney(id, n);
        CrystalTrainer.msg(s, a[1] + " now has <gold>" + Shop.money(pl.shop.balance(id)));
    }

    // ---- stats --------------------------------------------------------------------------------

    private void stats(CommandSender s, String[] a) {
        UUID id = null;
        if (a.length > 0) {
            Player t = Bukkit.getPlayerExact(a[0]);
            if (t != null) id = t.getUniqueId();
            else {
                ConfigurationSection ps = pl.store.players();
                for (String k : ps.getKeys(false))
                    if (a[0].equalsIgnoreCase(ps.getString(k + ".name"))) id = UUID.fromString(k);
            }
            if (id == null) {
                CrystalTrainer.msg(s, "No stats for <white>" + a[0] + "</white>.");
                return;
            }
        } else if (s instanceof Player p) {
            id = p.getUniqueId();
        } else {
            s.sendMessage("/stats <player>");
            return;
        }
        ConfigurationSection d = pl.store.p(id);
        int k = d.getInt("kills"), de = d.getInt("deaths");
        CrystalTrainer.msg(s, "<white>" + d.getString("name", "?") + "</white>: <green>" + k + "</green> kills, <red>" + de
                + "</red> deaths, KDR <white>" + String.format(Locale.ROOT, "%.2f", de == 0 ? k : (double) k / de)
                + "</white>, streak <white>" + d.getInt("streak") + "</white> (best <gold>" + d.getInt("best")
                + "</gold>), totems popped <gold>" + d.getInt("pops") + "</gold>");
    }

    private void top(CommandSender s, String[] a) {
        String stat = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "kills";
        if (!List.of("kills", "pops", "best", "kdr", "deaths").contains(stat)) stat = "kills";
        final String st = stat;
        ConfigurationSection ps = pl.store.players();
        record Row(String name, double v) {}
        List<Row> rows = new ArrayList<>();
        for (String k : ps.getKeys(false)) {
            ConfigurationSection d = ps.getConfigurationSection(k);
            if (d == null) continue;
            double v = st.equals("kdr") ? (d.getInt("deaths") == 0 ? d.getInt("kills") : (double) d.getInt("kills") / d.getInt("deaths"))
                    : d.getInt(st);
            rows.add(new Row(d.getString("name", "?"), v));
        }
        rows.sort(Comparator.comparingDouble(Row::v).reversed());
        CrystalTrainer.msg(s, "Top <white>" + st + "</white>:");
        for (int i = 0; i < Math.min(10, rows.size()); i++) {
            Row r = rows.get(i);
            String v = st.equals("kdr") ? String.format(Locale.ROOT, "%.2f", r.v()) : String.valueOf((int) r.v());
            s.sendMessage(CrystalTrainer.mm("  <gold>" + (i + 1) + ".</gold> <white>" + r.name() + "</white> <gray>" + v));
        }
    }

    // ---- tab completion -----------------------------------------------------------------------

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        List<String> opts = switch (c.getName().toLowerCase(Locale.ROOT)) {
            case "kit" -> !(s instanceof Player p) ? List.<String>of()
                    : a.length == 1 ? Stream.concat(pl.kits.names(p).stream(), Stream.of("save", "reset", "list", "create", "edit", "delete", "cancel")).toList()
                    : a.length == 2 && a[0].equalsIgnoreCase("create") ? Stream.concat(pl.kits.names(p).stream(), Stream.of("empty")).toList()
                    : a.length == 2 && List.of("edit", "delete").contains(a[0].toLowerCase(Locale.ROOT))
                        ? pl.kits.customs(p).stream().map(k -> Kits.slug(k.name)).toList() : List.<String>of();
            case "build" -> a.length == 1 ? builds() : List.of();
            case "dummy" -> a.length == 1 ? Stream.concat(builds().stream(), Stream.of("clear")).toList() : List.of();
            case "battle" -> Stream.concat((s instanceof Player p ? pl.kits.names(p) : List.copyOf(pl.kits.kits.keySet())).stream(), Stream.of("all", "teams", "stop")).toList();
            case "party" -> a.length == 1 ? List.of("invite", "accept", "leave", "kick", "list", "disband") : online();
            case "stats" -> a.length == 1 ? online() : List.of();
            case "top" -> a.length == 1 ? List.of("kills", "pops", "best", "kdr", "deaths") : List.of();
            case "bal" -> a.length == 1 ? online() : List.of();
            case "queue" -> a.length == 1 ? Stream.concat(pl.kits.kits.keySet().stream(), Stream.of("leave")).toList() : List.of();
            case "duel" -> a.length == 1 ? Stream.concat(Stream.of("accept"), online().stream()).toList() : a.length == 2 ? (s instanceof Player p ? pl.kits.names(p) : List.copyOf(pl.kits.kits.keySet())) : List.of();
            case "eco" -> a.length == 1 ? List.of("give", "set") : a.length == 2 ? online() : List.of();
            default -> List.of();
        };
        return opts.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }

    private static List<String> builds() {
        return Stream.of(Kits.Build.values()).map(b -> b.id).toList();
    }

    private static List<String> online() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }
}
