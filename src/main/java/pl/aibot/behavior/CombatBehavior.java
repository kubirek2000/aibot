package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.util.Look;
import pl.aibot.util.Sensors;

/** Podchodzenie, krążenie i ciosy z zachowaniem cooldownu. */
public class CombatBehavior implements Behavior {
    private static final double ATTACK_REACH = 2.95;
    private int ticks;
    private static final int REACTION = 5;          // czas reakcji w tickach (0,25 s)
    private static final long MEMORY = 200;         // 10 s szukania po zgubieniu celu
    private LivingEntity last;
    private BlockPos lastSeen;
    private long seenAt;
    private int visibleTicks;

    @Override public BotState state() { return BotState.WALKA; }

    @Override
    public boolean canRun(BotController bot) {
        if (bot.sensors.target != null) return true;
        visibleTicks = 0;
        return last != null && last.isAlive() && !last.isRemoved() && last.getEntityWorld() == bot.world
                && bot.world.getTime() - seenAt < MEMORY;
    }

    /** Cel zniknął za blokami: idziemy tam, gdzie był widziany, i rozkopujemy zasłonę. */
    private void search(BotController bot) {
        Vec3d point = Vec3d.ofBottomCenter(lastSeen).add(0, 1, 0);
        BlockHitResult hit = bot.world.raycast(new RaycastContext(bot.player.getEyePos(), point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot.player));
        if (hit.getType() == HitResult.Type.BLOCK && bot.breaker.inReach(bot, hit.getBlockPos())
                && bot.breaker.tick(bot, hit.getBlockPos())) return;
        bot.breaker.stop(bot);
        if (bot.navigator.goTo(bot, lastSeen, 1.2, true)) last = null; // nikogo tu nie ma
    }

    /** Czy celownik naprawdę leży na przeciwniku i nie zasłania go żaden blok. */
    private boolean aimingAt(BotController bot, LivingEntity t) {
        Vec3d eye = bot.player.getEyePos();
        Vec3d end = eye.add(bot.player.getRotationVec(1f).multiply(3.0));
        var point = t.getBoundingBox().raycast(eye, end);
        return point.isPresent() && bot.world.raycast(new RaycastContext(eye, point.get(),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot.player))
                .getType() == HitResult.Type.MISS;
    }

    @Override public void stop(BotController bot) { bot.breaker.stop(bot); }

    @Override
    public void tick(BotController bot) {
        LivingEntity t = bot.sensors.target;
        if (t == null) { search(bot); return; }
        last = t;
        lastSeen = t.getBlockPos();
        seenAt = bot.world.getTime();
        visibleTicks++;
        bot.breaker.stop(bot);
        bot.inventory.selectWeapon(bot);
        ticks++;

        double dist = Sensors.reachDistance(bot, t);
        if (dist > 5) {
            bot.navigator.goTo(bot, t.getBlockPos(), 2, true);
            return;
        }
        Look.at(bot.player, t.getBoundingBox().getCenter(), 25f);
        boolean ready = bot.player.getAttackCooldownProgress(0.5f) >= 0.95f;

        // Krytyk: podskok, a cios dopiero podczas opadania (bez sprintu)
        boolean canCrit = !bot.player.isTouchingWater() && !bot.player.isClimbing()
                && bot.world.getBlockState(bot.player.getBlockPos().up(2)).isAir();
        boolean falling = !bot.player.isOnGround() && bot.player.getVelocity().y < -0.08;
        if (canCrit && ready && dist <= ATTACK_REACH) {
            bot.player.setSprinting(false);
            if (bot.player.isOnGround()) bot.input.jump = true;
        }

        if (dist <= ATTACK_REACH && ready && (!canCrit || falling) && visibleTicks > REACTION && aimingAt(bot, t)) {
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
