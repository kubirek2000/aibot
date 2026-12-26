package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.nav.Terrain;
import pl.aibot.util.Look;

/** Najwyższy priorytet: lawa, ogień, tonięcie, duszenie, creeper, ucieczka przy niskim HP. */
public class SurvivalBehavior implements Behavior {
    @Override public BotState state() { return BotState.PRZETRWANIE; }

    @Override
    public boolean canRun(BotController bot) {
        return burning(bot) || drowning(bot) || bot.player.isInsideWall()
                || bot.sensors.fusingCreeper != null || mustRetreat(bot);
    }

    private boolean burning(BotController bot) {
        // Płonący, ale zdrowy bot bez wody w pobliżu walczy dalej (ogień sam zgaśnie)
        return bot.player.isInLava() || (bot.player.isOnFire()
                && (bot.player.getHealth() <= 8 || nearest(bot, true) != null));
    }

    private boolean drowning(BotController bot) {
        return bot.player.isSubmergedInWater() && bot.player.getAir() < 100;
    }

    private boolean mustRetreat(BotController bot) {
        LivingEntity t = bot.sensors.threat;
        return t != null && !bot.inventory.hasHeal(bot) && bot.player.getHealth() <= 8 && bot.player.squaredDistanceTo(t) < 49;
    }

    @Override
    public void tick(BotController bot) {
        if (!bot.player.isInsideWall()) bot.breaker.stop(bot);
        if (bot.sensors.fusingCreeper != null) {
            bot.navigator.fleeFrom(bot, bot.sensors.fusingCreeper.getEntityPos());
        } else if (bot.player.isInsideWall()) {
            BlockPos head = BlockPos.ofFloored(bot.player.getEyePos());
            if (!bot.breaker.tick(bot, head)) bot.input.jump = true;
        } else if (burning(bot)) {
            // Szukamy wody, a w drugiej kolejności suchego gruntu
            BlockPos safe = nearest(bot, true);
            if (safe == null) safe = nearest(bot, false);
            bot.input.jump = true;
            if (safe != null) {
                Vec3d c = Vec3d.ofBottomCenter(safe);
                Look.at(bot.player, new Vec3d(c.x, bot.player.getEyeY(), c.z), 60f);
                bot.input.forward = true;
                bot.input.sprint = true;
            }
        } else if (drowning(bot)) {
            bot.input.jump = true;
            bot.input.forward = bot.world.getBlockState(bot.player.getBlockPos().up(2)).blocksMovement();
        } else {
            bot.navigator.fleeFrom(bot, bot.sensors.threat.getEntityPos());
            Vec3d away = bot.player.getEntityPos().multiply(2).subtract(bot.sensors.threat.getEntityPos());
            Look.at(bot.player, new Vec3d(away.x, bot.player.getEyeY(), away.z), 40f);
        }
    }

    private BlockPos nearest(BotController bot, boolean water) {
        BlockPos origin = bot.player.getBlockPos();
        BlockPos found = null;
        double top = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.iterate(origin.add(-7, -2, -7), origin.add(7, 2, 7))) {
            if (!Terrain.standable(bot.world, p) || (water && !Terrain.isWater(bot.world, p))) continue;
            double d = p.getSquaredDistance(origin);
            if (d > 0 && d < top) { top = d; found = p.toImmutable(); }
        }
        return found;
    }

    @Override public void stop(BotController bot) { bot.breaker.stop(bot); }
}
