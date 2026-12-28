package pl.aibot.behavior;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import pl.aibot.core.*;
import pl.aibot.core.BotConfig.Goal;
import pl.aibot.nav.Terrain;

import java.util.Random;

/** Najniższy priorytet: podążanie za graczem, marsz do punktu, eksploracja. */
public class FollowBehavior implements Behavior {
    private final Random random = new Random();
    private BlockPos wander;
    private int wanderTicks;

    @Override public BotState state() { return BotState.PODAZANIE; }

    @Override
    public boolean canRun(BotController bot) {
        return bot.config.follow != null || bot.config.goal == Goal.GOTO || bot.config.goal == Goal.EXPLORE;
    }

    @Override
    public void tick(BotController bot) {
        BotConfig cfg = bot.config;
        if (cfg.follow != null) {
            for (PlayerEntity p : bot.world.getPlayers()) {
                if (p != bot.player && p.getName().getString().equalsIgnoreCase(cfg.follow)) {
                    bot.navigator.goTo(bot, p.getBlockPos(), 3, true);
                    return;
                }
            }
            return; // gracz poza zasięgiem: czekamy
        }
        if (cfg.goal == Goal.GOTO) {
            if (bot.navigator.goTo(bot, cfg.gotoPos, 1.5, true)) {
                cfg.goal = Goal.IDLE;
                BotController.say("Dotarłem na miejsce");
            }
            return;
        }
        if (wander == null || ++wanderTicks > 200 || bot.navigator.goTo(bot, wander, 2, true)) {
            wander = pick(bot);
            wanderTicks = 0;
        }
    }

    private BlockPos pick(BotController bot) {
        BlockPos o = bot.player.getBlockPos();
        for (int i = 0; i < 20; i++) {
            double angle = Math.toRadians(bot.player.getYaw() + 90 + random.nextInt(181) - 90);
            int dist = 12 + random.nextInt(12);
            BlockPos base = o.add((int) (Math.cos(angle) * dist), 0, (int) (Math.sin(angle) * dist));
            for (int dy = 6; dy >= -6; dy--) {
                BlockPos p = base.up(dy);
                if (Terrain.standable(bot.world, p)) return p;
            }
        }
        bot.player.setYaw(bot.player.getYaw() + 12); // ślepy zaułek: powoli się rozglądamy
        return null;
    }

    @Override public void stop(BotController bot) { wander = null; }
}
