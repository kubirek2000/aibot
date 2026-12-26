package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.util.Look;
import pl.aibot.util.Sensors;

/** Podchodzenie, krążenie i ciosy z zachowaniem cooldownu. */
public class CombatBehavior implements Behavior {
    private static final double ATTACK_REACH = 2.95;
    private int ticks;

    @Override public BotState state() { return BotState.WALKA; }

    @Override public boolean canRun(BotController bot) { return bot.sensors.target != null; }

    @Override
    public void tick(BotController bot) {
        LivingEntity t = bot.sensors.target;
        bot.breaker.stop(bot);
        bot.inventory.selectWeapon(bot);
        ticks++;

        double dist = Sensors.reachDistance(bot, t);
        if (dist > 5) {
            bot.navigator.goTo(bot, t.getBlockPos(), 2, true);
            return;
        }
        float error = Look.at(bot.player, t.getBoundingBox().getCenter(), 35f);
        boolean ready = bot.player.getAttackCooldownProgress(0.5f) >= 0.95f;

        // Krytyk: podskok, a cios dopiero podczas opadania (bez sprintu)
        boolean canCrit = !bot.player.isTouchingWater() && !bot.player.isClimbing()
                && bot.world.getBlockState(bot.player.getBlockPos().up(2)).isAir();
        boolean falling = !bot.player.isOnGround() && bot.player.getVelocity().y < -0.08;
        if (canCrit && ready && dist <= ATTACK_REACH) {
            bot.player.setSprinting(false);
            if (bot.player.isOnGround()) bot.input.jump = true;
        }

        if (dist <= ATTACK_REACH && ready && (!canCrit || falling) && error < 8f && bot.player.canSee(t)) {
            bot.interaction.attackEntity(bot.player, t);
            bot.player.swingHand(Hand.MAIN_HAND);
        }

        if (t instanceof CreeperEntity && !ready) {
            bot.navigator.fleeFrom(bot, t.getEntityPos());    // hit & run
        } else if (dist > 2.6) {
            bot.navigator.move(bot, t.getEntityPos(), !ready);
        } else if (dist < 1.8) {
            bot.navigator.fleeFrom(bot, t.getEntityPos());
        } else {
            // Uniki: krok w bok, zmiana strony co 1,5 s
            Vec3d to = t.getEntityPos().subtract(bot.player.getEntityPos()).normalize();
            double s = (ticks / 30) % 2 == 0 ? 1 : -1;
            bot.navigator.move(bot, bot.player.getEntityPos().add(-to.z * s * 2, 0, to.x * s * 2), false);
        }
    }
}
