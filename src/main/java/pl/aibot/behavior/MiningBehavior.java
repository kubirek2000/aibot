package pl.aibot.behavior;

import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import pl.aibot.core.*;
import pl.aibot.core.BotConfig.Goal;

import java.util.HashSet;
import java.util.Set;

/** Usuwa przeszkody i realizuje cel "kop <blok> [ile]". */
public class MiningBehavior implements Behavior {
    private static final int RADIUS = 16, HEIGHT = 6;

    private final Set<BlockPos> skipped = new HashSet<>();
    private BlockPos target, pickup;
    private int ticks, pickupTicks, scanDelay;
    private String lastId;

    @Override public BotState state() { return BotState.KOPANIE; }

    @Override
    public boolean canRun(BotController bot) {
        return bot.navigator.obstacle() != null || bot.config.goal == Goal.MINE;
    }

    @Override
    public void tick(BotController bot) {
        BlockPos obstacle = bot.navigator.obstacle();
        if (obstacle != null) {
            if (++ticks > 200 || !bot.breaker.tick(bot, obstacle)) {
                bot.breaker.stop(bot);
                bot.navigator.clearObstacle();
                ticks = 0;
            }
            return;
        }
        BotConfig cfg = bot.config;
        if (!cfg.mineId.equals(lastId)) { lastId = cfg.mineId; target = null; skipped.clear(); }

        if (pickupTicks > 0) { // podejście po wypadnięty przedmiot
            pickupTicks--;
            bot.navigator.goTo(bot, pickup, 0.9, true);
            return;
        }
        if (target != null && !matches(bot, target)) {
            bot.breaker.stop(bot);
            pickup = target;
            pickupTicks = 30;
            target = null;
            if (--cfg.mineRemaining <= 0) {
                cfg.goal = Goal.IDLE;
                BotController.say("Kopanie zakończone");
            }
            return;
        }
        if (target == null) {
            if (scanDelay-- > 0) return;
            scanDelay = 20;
            target = scan(bot);
            ticks = 0;
            if (target == null) {
                skipped.clear();
                BotController.say("Nie widzę tego bloku w pobliżu, kończę kopanie");
                cfg.goal = Goal.IDLE;
                return;
            }
        }
        if (++ticks > 400) { skipped.add(target); target = null; bot.breaker.stop(bot); return; }

        if (bot.breaker.inReach(bot, target)) {
            if (!bot.breaker.tick(bot, target)) { skipped.add(target); target = null; }
        } else {
            bot.breaker.stop(bot);
            bot.navigator.goTo(bot, target, 2.5, true);
        }
    }

    private boolean matches(BotController bot, BlockPos p) {
        return Registries.BLOCK.getId(bot.world.getBlockState(p).getBlock()).toString().equals(bot.config.mineId);
    }

    private BlockPos scan(BotController bot) {
        BlockPos o = bot.player.getBlockPos();
        BlockPos found = null;
        double top = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.iterate(o.add(-RADIUS, -HEIGHT, -RADIUS), o.add(RADIUS, HEIGHT, RADIUS))) {
            double d = p.getSquaredDistance(o);
            if (d >= top || !matches(bot, p) || skipped.contains(p) || !bot.breaker.canBreak(bot, p)) continue;
            top = d;
            found = p.toImmutable();
        }
        return found;
    }

    @Override
    public void stop(BotController bot) {
        bot.breaker.stop(bot);
        ticks = 0;
    }
}
