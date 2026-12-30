package dev.army;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class Menu implements InventoryHolder {
    enum Formation { LINE, SQUARE, WEDGE, CIRCLE, COLUMN }

    // per-director settings
    Bot.Team team = Bot.Team.RED;
    Bot.Kit kit = Bot.Kit.SWORD;
    Bot.Skill skill = Bot.Skill.GOOD;
    Formation formation = Formation.SQUARE;
    int amount = 10;
    int targetIndex = 0;
    boolean playerPage = false;
    boolean blocksOn = true;

    private Inventory inv;

    @Override public Inventory getInventory() { return inv; }

    Player target() {
        List<Player> list = List.copyOf(Bukkit.getOnlinePlayers());
        return list.get(Math.floorMod(targetIndex, list.size()));
    }

    void open(Player p) {
        inv = Bukkit.createInventory(this, 54, Component.text(playerPage ? "Click a player to change team" : "Army Bots"));
        draw();
        p.openInventory(inv);
    }

    void draw() {
        set(0, Material.valueOf(team.name() + "_WOOL"), "Squad: " + team);
        set(1, Material.CHEST, "Amount: " + amount);
        set(2, kit == Bot.Kit.ARCHER ? Material.BOW : kit == Bot.Kit.AXE ? Material.DIAMOND_AXE : Material.DIAMOND_SWORD, "Kit: " + kit);
        set(3, Material.EXPERIENCE_BOTTLE, "Skill: " + skill);
        set(4, Material.WHITE_BANNER, "Formation: " + formation);
        set(8, Material.EMERALD_BLOCK, "SPAWN " + amount);

        set(18, Material.LEAD, "Follow me in formation");
        set(19, Material.SHIELD, "Form up here and hold");
        set(20, Material.IRON_SWORD, "Fight the other squad");
        set(21, Material.PLAYER_HEAD, "Target: " + target().getName() + " (click to change)");
        set(22, Material.CROSSBOW, "Hunt " + target().getName());
        set(23, Material.BARRIER, "Stop");
        set(27, Material.NETHER_STAR, "BATTLE: all squads fight");
        set(28, Material.PLAYER_HEAD, "Put real players in teams");
        set(29, Material.GOLDEN_HELMET, "Join this squad yourself");
        set(36, Material.BRICKS, "Build a wall in front of me");
        set(37, Material.DIAMOND_PICKAXE, "Tear down where I look");
        set(38, blocksOn ? Material.LIME_DYE : Material.GRAY_DYE, "Break/place blocks: " + (blocksOn ? "ON" : "OFF"));
        set(44, Material.CLOCK, "RESET blocks (new take)");
        set(34, Material.LAVA_BUCKET, "Remove this squad");
        set(35, Material.TNT, "Remove ALL bots");
    }

    void set(int slot, Material m, String label) {
        ItemStack item = new ItemStack(m);
        item.editMeta(meta -> meta.displayName(
            Component.text(label, NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false)));
        inv.setItem(slot, item);
    }
}
