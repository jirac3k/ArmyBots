package dev.army;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

public final class ArmyPlugin extends JavaPlugin implements Listener {
    private static final int MAX_BOTS = 150;
    private final Map<UUID, Bot> bots = new LinkedHashMap<>();
    private final Map<UUID, Menu> menus = new HashMap<>();
    private int tick, pathBudget;
    private final Blocks blocks = new Blocks();
    private final Map<UUID, Bot.Team> playerTeams = new HashMap<>();
    private final Map<Bot.Team, Deque<Blocks.Job>> jobs = new EnumMap<>(Bot.Team.class);

    @Override public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tickAll, 1L, 1L);
    }

    @Override public void onDisable() {
        bots.values().forEach(b -> b.body.remove());
        bots.clear();
        for (Bot.Team t : Bot.Team.values()) {
            var st = Bukkit.getScoreboardManager().getMainScoreboard().getTeam("army_" + t.name().toLowerCase(Locale.ROOT));
            if (st != null) st.unregister();
        }
    }

    // ---------- commands and menu ----------

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        Menu m = menus.computeIfAbsent(p.getUniqueId(), k -> new Menu());
        if (args.length >= 3 && args[0].equalsIgnoreCase("say")) {
            // /army say <botName> <message>
            String text = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
            Bukkit.broadcast(Component.text("<" + args[1] + "> " + text));
        } else {
            m.playerPage = false;
            m.blocksOn = blocks.enabled;
            m.open(p);
        }
        return true;
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) return;
        int step = e.isRightClick() ? -1 : 1;
        if (m.playerPage) {
            List<Player> online = List.copyOf(Bukkit.getOnlinePlayers());
            if (e.getSlot() < Math.min(online.size(), 53)) {
                Player who = online.get(e.getSlot());
                Bot.Team now = playerTeams.get(who.getUniqueId());
                int next = now == null ? 0 : now.ordinal() + 1;
                join(who, next < Bot.Team.values().length ? Bot.Team.values()[next] : null);
                drawPlayers(m);
            } else if (e.getSlot() == 53) { m.playerPage = false; reopen(p, m); }
            return;
        }
        switch (e.getSlot()) {
            case 0 -> m.team = cycle(m.team, step);
            case 28 -> { m.playerPage = true; reopen(p, m); return; }
            case 29 -> join(p, m.team);
            case 36 -> wall(p, m.team);
            case 37 -> demolish(p, m.team);
            case 38 -> { blocks.enabled = !blocks.enabled; m.blocksOn = blocks.enabled; }
            case 44 -> { jobs.clear(); bots.values().forEach(b -> { blocks.stop(b); b.order = Bot.Order.IDLE; b.job = null; b.target = null; b.pillarY = null; b.path.clear(); }); blocks.reset(); }
            case 1 -> m.amount = Math.clamp(m.amount + step * (e.isShiftClick() ? 10 : 1), 1, 50);
            case 2 -> m.kit = cycle(m.kit, step);
            case 3 -> m.skill = cycle(m.skill, step);
            case 4 -> m.formation = cycle(m.formation, step);
            case 8 -> spawn(p, m);
            case 18 -> order(m.team, b -> { b.order = Bot.Order.FOLLOW; b.post = null; leaders.put(b.team, p.getUniqueId()); });
            case 19 -> hold(p, m);
            case 20 -> order(m.team, b -> b.order = Bot.Order.FIGHT);
            case 21 -> m.targetIndex += step;
            case 22 -> { UUID id = m.target().getUniqueId(); order(m.team, b -> { b.order = Bot.Order.HUNT; b.hunted = id; }); }
            case 23 -> order(m.team, b -> { b.order = Bot.Order.IDLE; b.target = null; });
            case 27 -> bots.values().forEach(b -> b.order = Bot.Order.FIGHT);
            case 34 -> remove(b -> b.team == m.team);
            case 35 -> remove(b -> true);
            default -> {}
        }
        formations.put(m.team, m.formation);
        m.draw();
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    private void reopen(Player p, Menu m) {
        getServer().getScheduler().runTask(this, () -> {
            m.open(p);
            if (m.playerPage) drawPlayers(m);
        });
    }

    private void drawPlayers(Menu m) {
        m.getInventory().clear();
        int i = 0;
        for (Player who : Bukkit.getOnlinePlayers()) {
            if (i >= 53) break;
            Bot.Team t = playerTeams.get(who.getUniqueId());
            m.set(i++, t == null ? Material.PLAYER_HEAD : Material.valueOf(t.name() + "_WOOL"),
                  who.getName() + ": " + (t == null ? "no team" : t.name()));
        }
        m.set(53, Material.ARROW, "Back");
    }

    private static NamedTextColor color(Bot.Team t) {
        return NamedTextColor.NAMES.value(t.name().toLowerCase(Locale.ROOT));
    }

    private void join(Player p, Bot.Team team) {
        var board = Bukkit.getScoreboardManager().getMainScoreboard();
        var old = board.getEntryTeam(p.getName());
        if (old != null && old.getName().startsWith("army_")) old.removeEntry(p.getName());
        if (team == null) { playerTeams.remove(p.getUniqueId()); return; }
        playerTeams.put(p.getUniqueId(), team);
        String id = "army_" + team.name().toLowerCase(Locale.ROOT);
        var st = board.getTeam(id) != null ? board.getTeam(id) : board.registerNewTeam(id);
        st.color(color(team));
        st.setAllowFriendlyFire(false);
        st.addEntry(p.getName());
    }

    private Bot.Team teamOf(Entity e) {
        Bot b = bots.get(e.getUniqueId());
        return b != null ? b.team : playerTeams.get(e.getUniqueId());
    }

    private void work(Bot.Team team, Deque<Blocks.Job> list) {
        jobs.put(team, list);
        order(team, b -> { blocks.stop(b); b.order = Bot.Order.WORK; b.job = null; b.target = null; });
    }

    private void wall(Player p, Bot.Team team) {
        Deque<Blocks.Job> list = new ArrayDeque<>();
        Location base = p.getLocation().getBlock().getLocation();
        var front = p.getFacing().getDirection();
        for (int y = 0; y < 3; y++)
            for (int s = -5; s <= 5; s++)
                list.add(new Blocks.Job(base.clone().add(front.getX() * 4 - front.getZ() * s, y, front.getZ() * 4 + front.getX() * s), true));
        work(team, list);
    }

    private void demolish(Player p, Bot.Team team) {
        var hit = p.getTargetBlockExact(40);
        if (hit == null) return;
        Deque<Blocks.Job> list = new ArrayDeque<>();
        for (int y = 3; y >= -1; y--)
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++) {
                    var block = hit.getRelative(x, y, z);
                    if (Blocks.breakable(block)) list.add(new Blocks.Job(block.getLocation(), false));
                }
        work(team, list);
    }

    private void doJob(Bot b) {
        if (b.job == null) {
            var queue = jobs.get(b.team);
            b.job = queue == null ? null : queue.poll();
            b.jobTime = 0;
            if (b.job == null) { b.order = Bot.Order.IDLE; b.body.getEquipment().setItemInMainHand(weapon(b.kit)); return; }
        }
        if (++b.jobTime > 300 || !blocks.enabled) { blocks.stop(b); b.job = null; return; }
        Location centre = b.job.at().clone().add(0.5, 0.5, 0.5);
        if (!centre.getWorld().equals(b.body.getWorld())) { b.job = null; return; }
        if (b.body.getEyeLocation().distance(centre) > 4.5) { walk(b, centre, 0.22); return; }
        face(b.body, centre);
        move(b.body, new Vector());
        if (b.job.place()) {
            if (b.attackWait == 0) { blocks.place(b, centre.getBlock()); b.job = null; b.attackWait = 6; }
        } else if (blocks.mine(b, centre.getBlock())) b.job = null;
    }

    private static <E extends Enum<E>> E cycle(E value, int step) {
        E[] all = value.getDeclaringClass().getEnumConstants();
        return all[Math.floorMod(value.ordinal() + step, all.length)];
    }

    private final Map<Bot.Team, UUID> leaders = new EnumMap<>(Bot.Team.class);
    private final Map<Bot.Team, Menu.Formation> formations = new EnumMap<>(Bot.Team.class);

    private void order(Bot.Team team, java.util.function.Consumer<Bot> action) {
        bots.values().stream().filter(b -> b.team == team).forEach(b -> { b.path.clear(); action.accept(b); });
    }

    private void remove(java.util.function.Predicate<Bot> which) {
        bots.values().removeIf(b -> {
            if (!which.test(b)) return false;
            b.body.remove();
            return true;
        });
    }

    private void hold(Player p, Menu m) {
        List<Bot> squad = bots.values().stream().filter(b -> b.team == m.team).toList();
        for (int i = 0; i < squad.size(); i++) {
            Bot b = squad.get(i);
            b.order = Bot.Order.HOLD;
            b.post = slot(p.getLocation(), m.formation, i, squad.size());
            b.path.clear();
        }
    }

    // ---------- spawning ----------

    private void spawn(Player p, Menu m) {
        List<String> names = getConfig().getStringList("names");
        List<String> skins = getConfig().getStringList("skins");
        var rnd = ThreadLocalRandom.current();
        int count = Math.min(m.amount, MAX_BOTS - bots.size());
        for (int i = 0; i < count; i++) {
            String name = (names.isEmpty() ? "Soldier" : names.get(rnd.nextInt(names.size()))) + "_" + rnd.nextInt(100);
            Location at = slot(p.getLocation().add(p.getLocation().getDirection().setY(0).multiply(4)), m.formation, i, count);
            Mannequin body = p.getWorld().spawn(at, Mannequin.class, e -> {
                e.setPersistent(false);
                e.setImmovable(false);
                e.setDescription(null);
                e.customName(Component.text(name, color(m.team)));
                e.setCustomNameVisible(true);
                if (!skins.isEmpty()) {
                    e.setProfile(ResolvableProfile.resolvableProfile().name(skins.get(rnd.nextInt(skins.size()))).build());
                }
                equip(e, m.kit, m.team);
            });
            bots.put(body.getUniqueId(), new Bot(body, name, m.team, m.kit, m.skill));
            Bukkit.broadcast(Component.text(name + " joined the game", NamedTextColor.YELLOW));
        }
    }

    private void equip(Mannequin body, Bot.Kit kit, Bot.Team team) {
        EntityEquipment eq = body.getEquipment();
        eq.setHelmet(new ItemStack(Material.DIAMOND_HELMET));
        eq.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
        eq.setLeggings(new ItemStack(Material.DIAMOND_LEGGINGS));
        eq.setBoots(new ItemStack(Material.DIAMOND_BOOTS));
        eq.setItemInMainHand(weapon(kit));
        if (kit != Bot.Kit.ARCHER) eq.setItemInOffHand(new ItemStack(Material.SHIELD));
    }

    private static ItemStack weapon(Bot.Kit kit) {
        return new ItemStack(switch (kit) {
            case SWORD -> Material.DIAMOND_SWORD;
            case AXE -> Material.DIAMOND_AXE;
            case ARCHER -> Material.BOW;
        });
    }

    /** Position number i of n, facing the same way as the anchor. */
    private Location slot(Location anchor, Menu.Formation f, int i, int n) {
        double side = 0, back = 0, gap = 1.6;
        switch (f) {
            case LINE -> { side = (i - (n - 1) / 2.0) * gap; back = 0; }
            case SQUARE -> {
                int w = (int) Math.ceil(Math.sqrt(n));
                side = (i % w - (w - 1) / 2.0) * gap; back = (i / w) * gap;
            }
            case WEDGE -> { int row = (i + 1) / 2; side = (i % 2 == 0 ? 1 : -1) * row * gap; back = row * gap; }
            case CIRCLE -> {
                double a = Math.PI * 2 * i / n, r = Math.max(3, n * gap / (Math.PI * 2));
                side = Math.cos(a) * r; back = Math.sin(a) * r;
            }
            case COLUMN -> { side = (i % 2 - 0.5) * gap; back = (i / 2) * gap; }
        }
        double yaw = Math.toRadians(anchor.getYaw());
        Location l = anchor.clone().add(-Math.cos(yaw) * side + Math.sin(yaw) * back, 0,
                                        -Math.sin(yaw) * side - Math.cos(yaw) * back);
        l.setPitch(0);
        return l;
    }

    // ---------- brain ----------

    private void tickAll() {
        tick++;
        pathBudget = 4;
        bots.values().removeIf(b -> !b.body.isValid() || b.body.isDead());
        Map<Bot.Team, List<Bot>> squads = new EnumMap<>(Bot.Team.class);
        for (Bot b : bots.values()) squads.computeIfAbsent(b.team, k -> new ArrayList<>()).add(b);
        squads.forEach((team, list) -> {
            for (int i = 0; i < list.size(); i++) think(list.get(i), i, list.size());
        });
    }

    private void think(Bot b, int index, int size) {
        Mannequin me = b.body;
        if (b.attackWait > 0) b.attackWait--;
        if (me.getNoDamageTicks() > 14) return; // let knockback happen

        if (b.eatTicks > 0) {
            if (b.eatTicks % 4 == 0) me.getWorld().playSound(me.getLocation(), Sound.ENTITY_GENERIC_EAT, 0.7f, 1f);
            if (--b.eatTicks == 0) {
                me.setHealth(Math.min(me.getAttribute(Attribute.MAX_HEALTH).getValue(), me.getHealth() + 10));
                me.getEquipment().setItemInMainHand(weapon(b.kit));
            }
        } else if (b.gapples > 0 && me.getHealth() < 8) {
            b.gapples--;
            b.eatTicks = 32;
            me.getEquipment().setItemInMainHand(new ItemStack(Material.GOLDEN_APPLE));
        }

        if (b.pillarY != null && me.getLocation().getY() >= b.pillarY + 1.0) {
            blocks.place(b, me.getWorld().getBlockAt(me.getLocation().getBlockX(), b.pillarY, me.getLocation().getBlockZ()));
            b.pillarY = null;
        }

        LivingEntity target = target(b);
        if (target != null) {
            if (b.eatTicks == 0 && b.mining == null) me.getEquipment().setItemInMainHand(weapon(b.kit));
            fight(b, target);
            return;
        }
        if (b.order == Bot.Order.WORK) { doJob(b); return; }

        Location goal = null;
        if (b.order == Bot.Order.HOLD) goal = b.post;
        if (b.order == Bot.Order.FOLLOW) {
            Player leader = Bukkit.getPlayer(leaders.get(b.team));
            if (leader != null && leader.getWorld().equals(me.getWorld())) {
                goal = slot(leader.getLocation().add(leader.getLocation().getDirection().setY(0).multiply(-3)),
                            formations.getOrDefault(b.team, Menu.Formation.SQUARE), index, size);
            }
        }
        if (goal != null && goal.getWorld().equals(me.getWorld()) && flat(me.getLocation(), goal) > 0.6) {
            walk(b, goal, flat(me.getLocation(), goal) > 3 ? 0.28 : 0.16);
            return;
        }
        me.setPose(Pose.STANDING);
        if (b.order == Bot.Order.HOLD && goal != null) me.setRotation(goal.getYaw(), 0);
        else idle(me);
    }

    private LivingEntity target(Bot b) {
        if (b.order == Bot.Order.HUNT) {
            Player p = Bukkit.getPlayer(b.hunted);
            return p != null && attackable(b, p) ? p : null;
        }
        Entity current = b.target == null ? null : Bukkit.getEntity(b.target);
        boolean keep = current instanceof LivingEntity l && attackable(b, l);
        if (b.order == Bot.Order.FIGHT && (!keep || tick % 20 == 0)) {
            Bot nearest = null;
            double best = 64 * 64;
            for (Bot o : bots.values()) {
                if (o.team == b.team || !attackable(b, o.body)) continue;
                double d = o.body.getLocation().distanceSquared(b.body.getLocation());
                if (d < best) { best = d; nearest = o; }
            }
            LivingEntity found = nearest == null ? null : nearest.body;
            for (Player pl : Bukkit.getOnlinePlayers()) {
                Bot.Team t = playerTeams.get(pl.getUniqueId());
                if (t == null || t == b.team || !attackable(b, pl)) continue;
                double d = pl.getLocation().distanceSquared(b.body.getLocation());
                if (d < best) { best = d; found = pl; }
            }
            if (found != null) { b.target = found.getUniqueId(); return found; }
        }
        // otherwise only fight back against whoever hit us
        return keep ? (LivingEntity) current : null;
    }

    private boolean attackable(Bot b, LivingEntity e) {
        if (!e.isValid() || e.isDead() || !e.getWorld().equals(b.body.getWorld())) return false;
        if (e instanceof Player p && (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR)) return false;
        if (b.order != Bot.Order.HUNT && teamOf(e) == b.team) return false;
        return e.getLocation().distanceSquared(b.body.getLocation()) < 96 * 96;
    }

    private void fight(Bot b, LivingEntity target) {
        Mannequin me = b.body;
        var rnd = ThreadLocalRandom.current();
        double dist = me.getLocation().distance(target.getLocation());
        boolean sees = me.hasLineOfSight(target);

        if (b.eatTicks > 0) { // run away while eating
            Vector away = me.getLocation().toVector().subtract(target.getLocation().toVector()).setY(0);
            if (away.lengthSquared() > 0.01) move(me, away.normalize().multiply(0.24));
            face(me, target.getEyeLocation());
            return;
        }
        if (b.kit == Bot.Kit.ARCHER && sees && dist > 6 && dist < 32) {
            face(me, target.getEyeLocation());
            move(me, new Vector());
            if (b.attackWait == 0) {
                Vector aim = target.getEyeLocation().toVector().subtract(me.getEyeLocation().toVector());
                aim.setY(aim.getY() + dist * dist * 0.008);
                Arrow arrow = me.launchProjectile(Arrow.class, aim.normalize().multiply(2.2));
                arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                me.getWorld().playSound(me.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1f, 1f);
                b.attackWait = b.skill.cooldown * 2 + rnd.nextInt(8);
            }
            return;
        }
        if (dist > b.skill.reach || !sees) {
            walk(b, target.getLocation(), b.skill.speed);
            return;
        }
        face(me, target.getEyeLocation());
        blocks.stop(b);
        // strafe around the target like a player
        Vector to = target.getLocation().toVector().subtract(me.getLocation().toVector()).setY(0);
        if (to.lengthSquared() > 0.01) {
            to.normalize();
            double dir = ((tick / 25 + me.getEntityId()) % 2 == 0) ? 1 : -1;
            Vector side = new Vector(-to.getZ(), 0, to.getX()).multiply(dir * b.skill.speed * 0.5);
            move(me, side.add(to.multiply(dist > 2.2 ? 0.1 : -0.1)));
        }
        if (b.attackWait == 0) {
            boolean crit = !me.isOnGround() && me.getVelocity().getY() < 0;
            double damage = b.kit == Bot.Kit.AXE ? 9 : b.kit == Bot.Kit.ARCHER ? 2 : 7;
            me.swingMainHand();
            target.damage(crit ? damage * 1.5 : damage, me);
            if (crit) me.getWorld().spawnParticle(Particle.CRIT, target.getEyeLocation(), 12);
            me.getWorld().playSound(me.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 1f, 1f);
            b.attackWait = b.skill.cooldown + (b.kit == Bot.Kit.AXE ? 7 : 0) + rnd.nextInt(3);
            if (me.isOnGround() && rnd.nextDouble() < b.skill.crit) jump(me); // jump for next crit
        }
    }

    // ---------- movement ----------

    private void walk(Bot b, Location goal, double speed) {
        Mannequin me = b.body;
        Location here = me.getLocation();
        if (b.repath > 0) b.repath--;
        while (!b.path.isEmpty() && flat(here, b.path.getFirst()) < 0.5) b.path.removeFirst();
        Vector straight = goal.toVector().subtract(here.toVector()).setY(0);
        if (straight.lengthSquared() < 0.01) return;
        straight.normalize();
        if (b.stuck && blocks.enabled && clearWay(b, goal, straight)) return;
        boolean wall = !here.clone().add(straight).add(0, 1.2, 0).getBlock().isPassable();
        var front = here.clone().add(straight).getBlock();
        boolean gap = front.getRelative(0, -1, 0).isPassable() && front.getRelative(0, -2, 0).isPassable()
            && front.getRelative(0, -3, 0).isPassable();
        boolean high = goal.getY() - here.getY() > 2 && flat(here, goal) < 3;
        if ((wall || gap || high) && b.repath == 0 && pathBudget > 0) {
            pathBudget--;
            b.path = Pathfinder.find(here, goal);
            b.repath = 40;
            b.stuck = b.path.isEmpty() || b.path.getLast().distanceSquared(goal) > 6;
        }
        Location next = b.path.isEmpty() ? goal : b.path.getFirst();
        Vector dir = next.toVector().subtract(here.toVector()).setY(0);
        if (dir.lengthSquared() < 0.01) return;
        dir.normalize();

        // don't stack on top of each other
        for (Entity e : me.getNearbyEntities(0.8, 0.5, 0.8)) {
            if (!bots.containsKey(e.getUniqueId())) continue;
            Vector push = here.toVector().subtract(e.getLocation().toVector()).setY(0);
            if (push.lengthSquared() > 0.001) dir.add(push.normalize().multiply(0.5));
        }
        me.setPose(Pose.STANDING);
        me.setRotation((float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ())), 0);
        me.setBodyYaw(me.getLocation().getYaw());
        move(me, dir.clone().multiply(speed));

        boolean stepUp = !here.clone().add(dir.clone().multiply(0.7)).add(0, 0.2, 0).getBlock().isPassable();
        if (stepUp && me.isOnGround()) jump(me);
    }

    /** No walking route: pillar up, bridge across or dig through. */
    private boolean clearWay(Bot b, Location goal, Vector toward) {
        Mannequin me = b.body;
        var feet = me.getLocation().getBlock();
        boolean xAxis = Math.abs(toward.getX()) > Math.abs(toward.getZ());
        var front = feet.getRelative(xAxis ? (int) Math.signum(toward.getX()) : 0, 0, xAxis ? 0 : (int) Math.signum(toward.getZ()));
        if (goal.getY() - me.getLocation().getY() > 2 && flat(me.getLocation(), goal) < 3) {
            var roof = feet.getRelative(0, 2, 0);
            if (!roof.isPassable()) { move(me, new Vector()); blocks.mine(b, roof); return true; }
            if (me.isOnGround()) {
                me.teleport(feet.getLocation().add(0.5, 0, 0.5).setDirection(toward));
                b.pillarY = feet.getY();
                jump(me);
            }
            return true;
        }
        for (int dy = 1; dy >= 0; dy--) {
            var block = front.getRelative(0, dy, 0);
            // a single block step is jumped, not mined
            if (!block.isPassable() && (dy == 1 || !front.getRelative(0, 1, 0).isPassable())) {
                if (!Blocks.breakable(block)) return false;
                move(me, new Vector());
                face(me, block.getLocation().add(0.5, 0.5, 0.5));
                blocks.mine(b, block);
                return true;
            }
        }
        var floor = front.getRelative(0, -1, 0);
        if (floor.isPassable() && floor.getRelative(0, -1, 0).isPassable() && floor.getRelative(0, -2, 0).isPassable()
                && goal.getY() >= me.getLocation().getY() - 1.5) {
            blocks.place(b, floor);
        }
        return false;
    }

    private void move(Mannequin me, Vector flat) {
        double y = me.isInWater() ? 0.08 : me.getVelocity().getY();
        me.setVelocity(new Vector(flat.getX(), y, flat.getZ()));
    }

    private void jump(Mannequin me) {
        Vector v = me.getVelocity();
        me.setVelocity(new Vector(v.getX(), 0.42, v.getZ()));
    }

    private void face(Mannequin me, Location at) {
        Location look = me.getEyeLocation();
        look.setDirection(at.toVector().subtract(look.toVector()));
        me.setRotation(look.getYaw(), look.getPitch());
        me.setBodyYaw(look.getYaw());
    }

    private void idle(Mannequin me) {
        var rnd = ThreadLocalRandom.current();
        for (Entity e : me.getNearbyEntities(5, 3, 5)) {
            if (e instanceof Player p && p.getGameMode() != GameMode.SPECTATOR) {
                face(me, p.getEyeLocation());
                if (rnd.nextInt(200) == 0) me.setPose(Pose.SNEAKING);
                return;
            }
        }
        if (rnd.nextInt(60) == 0) me.setRotation(me.getLocation().getYaw() + rnd.nextInt(-70, 71), rnd.nextInt(-10, 20));
    }

    private static double flat(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    // ---------- events ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Entity source = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity s ? s : e.getDamager();
        Bot victim = bots.get(e.getEntity().getUniqueId());
        Bot attacker = bots.get(source.getUniqueId());
        Bot.Team a = teamOf(source), v = teamOf(e.getEntity());
        boolean hunting = attacker != null && attacker.order == Bot.Order.HUNT && e.getEntity().getUniqueId().equals(attacker.hunted);
        if (a != null && a == v && !hunting) { e.setCancelled(true); return; }
        if (victim == null) return;
        victim.target = source.getUniqueId();
    }

    @EventHandler public void onDeath(EntityDeathEvent e) {
        Bot b = bots.get(e.getEntity().getUniqueId());
        if (b == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        Entity killer = e.getEntity().getLastDamageCause() instanceof EntityDamageByEntityEvent d ? d.getDamager() : null;
        if (killer instanceof Projectile pr && pr.getShooter() instanceof Entity s) killer = s;
        String by = killer == null ? " died" : " was slain by "
            + (bots.containsKey(killer.getUniqueId()) ? bots.get(killer.getUniqueId()).name : killer.getName());
        Bukkit.broadcast(Component.text(b.name + by));
    }
}
