package dev.army;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Mannequin;

final class Bot {
    enum Team { RED, BLUE, GREEN, YELLOW }
    enum Order { IDLE, HOLD, FOLLOW, FIGHT, HUNT, WORK }
    enum Kit { SWORD, AXE, ARCHER }
    enum Skill {
        NOOB(18, 2.6, 0.20, 0.05), GOOD(13, 2.9, 0.25, 0.30), PRO(11, 3.0, 0.28, 0.70);
        final int cooldown; final double reach, speed, crit;
        Skill(int c, double r, double s, double cr) { cooldown = c; reach = r; speed = s; crit = cr; }
    }

    final Mannequin body;
    final String name;
    final Team team;
    final Kit kit;
    final Skill skill;
    Order order = Order.IDLE;
    Location post;            // where to stand when holding
    java.util.UUID target;
    java.util.UUID hunted;
    List<Location> path = new ArrayList<>();
    org.bukkit.block.Block mining;
    int mineProgress;
    boolean stuck;
    Integer pillarY;
    Blocks.Job job;
    int jobTime;
    int attackWait, eatTicks, gapples = 2, repath;

    Bot(Mannequin body, String name, Team team, Kit kit, Skill skill) {
        this.body = body; this.name = name; this.team = team; this.kit = kit; this.skill = skill;
    }
}
