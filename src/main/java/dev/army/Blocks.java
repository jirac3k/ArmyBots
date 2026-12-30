package dev.army;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** All block changes by bots go through here, so a scene can be reset for another take. */
final class Blocks {
    record Job(Location at, boolean place) {}

    boolean enabled = true;
    private final Map<Location, BlockData> originals = new LinkedHashMap<>();

    static boolean breakable(Block b) {
        float h = b.getType().getHardness();
        return !b.isEmpty() && !b.isLiquid() && h >= 0 && h < 20 && !(b.getState() instanceof TileState);
    }

    boolean place(Bot bot, Block b) {
        if (!enabled || !(b.isEmpty() || b.isLiquid() || b.isReplaceable())) return false;
        originals.putIfAbsent(b.getLocation(), b.getBlockData());
        Material wool = Material.valueOf(bot.team.name() + "_WOOL");
        bot.body.getEquipment().setItemInMainHand(new ItemStack(wool));
        bot.body.swingMainHand();
        b.setType(wool, false);
        b.getWorld().playSound(b.getLocation(), Sound.BLOCK_WOOL_PLACE, 1f, 1f);
        return true;
    }

    /** Call every tick while mining. Returns true when the bot is done with this block. */
    boolean mine(Bot bot, Block b) {
        if (!enabled || !breakable(b)) { stop(bot); return true; }
        if (!b.equals(bot.mining)) {
            stop(bot);
            bot.mining = b;
            bot.body.getEquipment().setItemInMainHand(new ItemStack(Material.DIAMOND_PICKAXE));
        }
        int needed = Math.max(4, (int) (b.getType().getHardness() * 7));
        bot.mineProgress++;
        if (bot.mineProgress % 5 == 1) {
            bot.body.swingMainHand();
            b.getWorld().playSound(b.getLocation(), b.getBlockData().getSoundGroup().getHitSound(), 0.6f, 1f);
        }
        crack(b, Math.min(1f, bot.mineProgress / (float) needed), bot);
        if (bot.mineProgress < needed) return false;
        originals.putIfAbsent(b.getLocation(), b.getBlockData());
        b.getWorld().playSound(b.getLocation(), b.getBlockData().getSoundGroup().getBreakSound(), 1f, 1f);
        b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 25, b.getBlockData());
        b.setType(Material.AIR, false);
        stop(bot);
        return true;
    }

    void stop(Bot bot) {
        if (bot.mining != null) crack(bot.mining, 0f, bot);
        bot.mining = null;
        bot.mineProgress = 0;
    }

    private void crack(Block b, float amount, Bot bot) {
        for (Player p : b.getWorld().getPlayers()) p.sendBlockDamage(b.getLocation(), amount, bot.body.getEntityId());
    }

    void reset() {
        List<Map.Entry<Location, BlockData>> all = new ArrayList<>(originals.entrySet());
        Collections.reverse(all);
        all.forEach(e -> e.getKey().getBlock().setBlockData(e.getValue(), false));
        originals.clear();
    }
}
