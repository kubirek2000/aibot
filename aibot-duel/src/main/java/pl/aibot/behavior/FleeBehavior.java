package pl.aibot.behavior;

import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.util.Look;

/** Ucieczka: przy trzech lub więcej wrogach oraz przez chwilę po leczeniu. */
public class FleeBehavior implements Behavior {
    @Override public BotState state() { return BotState.UCIECZKA; }

    @Override
    public boolean canRun(BotController bot) {
        if (bot.config.pvp || bot.sensors.threat == null) return false;
        if (bot.sensors.target instanceof net.minecraft.entity.player.PlayerEntity) return false;
        if (bot.sensors.enemies >= 3) bot.retreatUntil = bot.world.getTime() + 60;
        long left = bot.retreatUntil - bot.world.getTime();
        return left > 0 && left <= 200; // limit chroni po zmianie świata
    }

    @Override
    public void tick(BotController bot) {
        bot.breaker.stop(bot);
        Vec3d danger = bot.sensors.threat.getEntityPos();
        Vec3d away = bot.player.getEntityPos().multiply(2).subtract(danger);
        Look.at(bot.player, new Vec3d(away.x, bot.player.getEyeY(), away.z), 25f);
        bot.navigator.fleeFrom(bot, danger);
    }
}
