package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.util.Hand;
import net.minecraft.block.Blocks;
import net.minecraft.item.Items;
import net.minecraft.util.math.Direction;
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
    private final Chase chase = new Chase();
    private BlockPos water, trap;   // wylana woda do zebrania; nasza pajęczyna
    private long scoopAt, nextTrap, nextAttack, nextDrift;
    private static final double MISS_CHANCE = 0.15;  // 15% ciosów w powietrze
    private final java.util.Random random = new java.util.Random();
    private Vec3d drift = Vec3d.ZERO;                // chwiejność celowania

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
        if (!bot.config.focus && hit.getType() == HitResult.Type.BLOCK && bot.breaker.inReach(bot, hit.getBlockPos())
                && bot.breaker.tick(bot, hit.getBlockPos())) return;
        bot.breaker.stop(bot);
        if (chase.go(bot, lastSeen)) last = null; // nikogo tu nie ma
    }

    /** Gdy przeciwnik stoi w pajęczynie, celujemy wyżej, ponad nią. */
    private Vec3d aimPoint(BotController bot, LivingEntity t) {
        return bot.world.getBlockState(t.getBlockPos()).isOf(Blocks.COBWEB)
                ? t.getEyePos() : t.getBoundingBox().getCenter();
    }

    private BlockHitResult ray(BotController bot, Vec3d to, RaycastContext.FluidHandling fluids) {
        return bot.world.raycast(new RaycastContext(bot.player.getEyePos(), to,
                RaycastContext.ShapeType.OUTLINE, fluids, bot.player));
    }

    private void pour(BotController bot, BlockHitResult web) {
        if (!SurvivalBehavior.hold(bot, Items.WATER_BUCKET)) return;
        Look.at(bot.player, Vec3d.ofCenter(web.getBlockPos()), 180f);
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        water = web.getBlockPos().offset(web.getSide()).toImmutable();
        scoopAt = bot.world.getTime() + 12;
    }

    private void scoop(BotController bot) {
        if (bot.breaker.inReach(bot, water) && SurvivalBehavior.hold(bot, Items.BUCKET)) {
            Look.at(bot.player, Vec3d.ofCenter(water), 180f);
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        }
        water = null;
    }

    /** Stawia pajęczynę pod nogami przeciwnika, żeby go spowolnić (najwyżej co 5 s). */
    private boolean placeTrap(BotController bot, LivingEntity t) {
        if (bot.world.getTime() < nextTrap || visibleTicks <= REACTION || !t.isOnGround()) return false;
        BlockPos feet = t.getBlockPos();
        BlockPos floor = feet.down();
        Vec3d top = Vec3d.ofBottomCenter(feet);
        if (bot.player.getEyePos().distanceTo(top) > 4.3 || feet.equals(bot.player.getBlockPos())
                || !bot.world.getBlockState(feet).isReplaceable()
                || !bot.world.getBlockState(floor).isSideSolidFullSquare(bot.world, floor, Direction.UP)) return false;
        BlockHitResult seen = ray(bot, top.add(0, -0.05, 0), RaycastContext.FluidHandling.NONE);
        if (seen.getType() == HitResult.Type.BLOCK && !seen.getBlockPos().equals(floor)) return false;
        if (!SurvivalBehavior.hold(bot, Items.COBWEB)) return false;
        Look.at(bot.player, top, 180f);
        bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                new BlockHitResult(top, Direction.UP, floor, false));
        bot.player.swingHand(Hand.MAIN_HAND);
        trap = feet.toImmutable();
        nextTrap = bot.world.getTime() + (long) bot.learning.current[2];
        return true;
    }

    /** Czy celownik naprawdę leży na przeciwniku i nie zasłania go żaden blok. */
    private boolean aimingAt(BotController bot, LivingEntity t) {
        Vec3d eye = bot.player.getEyePos();
        Vec3d end = eye.add(bot.player.getRotationVec(1f).multiply(3.0));
        var point = t.getBoundingBox().raycast(eye, end);
        return point.isPresent() && bot.world.raycast(new RaycastContext(eye, point.get(),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, bot.player))
                .getType() == HitResult.Type.MISS;
    }

    @Override public void stop(BotController bot) { bot.breaker.stop(bot); chase.reset(); }

    @Override
    public void tick(BotController bot) {
        LivingEntity t = bot.sensors.target;
        if (t == null) { search(bot); return; }
        last = t;
        lastSeen = t.getBlockPos();
        seenAt = bot.world.getTime();
        visibleTicks++;
        if (t instanceof net.minecraft.entity.player.PlayerEntity rival) {
            bot.learning.engaged(rival, bot.world.getTime());
        }

        if (water != null && bot.world.getTime() >= scoopAt) { scoop(bot); return; }

        // Pajęczyna zasłania przeciwnika: zmywamy ją wodą (miecz tylko, gdy brak wiadra)
        BlockHitResult cover = ray(bot, aimPoint(bot, t), RaycastContext.FluidHandling.NONE);
        if (cover.getType() == HitResult.Type.BLOCK && !cover.getBlockPos().equals(trap)
                && bot.world.getBlockState(cover.getBlockPos()).isOf(Blocks.COBWEB)
                && bot.breaker.inReach(bot, cover.getBlockPos())) {
            if (water != null) return; // czekamy, aż woda zadziała
            if (SurvivalBehavior.find(bot, Items.WATER_BUCKET) >= 0) { pour(bot, cover); return; }
            if (bot.breaker.tick(bot, cover.getBlockPos())) return;
        }
        if (placeTrap(bot, t)) return;

        // Daleko albo na innej wysokości: gonimy (kopanie i słupek)
        double gap = Sensors.reachDistance(bot, t);
        if (gap > 5 || (gap > ATTACK_REACH && Math.abs(t.getY() - bot.player.getY()) >= 2)) {
            chase.go(bot, t.getBlockPos());
            return;
        }
        chase.reset();
        bot.breaker.stop(bot);
        bot.inventory.selectWeapon(bot);
        ticks++;

        double dist = Sensors.reachDistance(bot, t);
        if (bot.world.getTime() >= nextDrift) {
            drift = new Vec3d(random.nextGaussian() * 0.18, random.nextGaussian() * 0.25,
                    random.nextGaussian() * 0.18);
            nextDrift = bot.world.getTime() + 6 + random.nextInt(6);
        }
        Look.at(bot.player, aimPoint(bot, t).add(drift), 25f);
        boolean ready = bot.player.getAttackCooldownProgress(0.5f) >= 0.95f;

        // Krytyk: podskok, a cios dopiero podczas opadania (bez sprintu)
        boolean canCrit = !bot.player.isTouchingWater() && !bot.player.isClimbing()
                && bot.world.getBlockState(bot.player.getBlockPos().up(2)).isAir();
        boolean falling = !bot.player.isOnGround() && bot.player.getVelocity().y < -0.08;
        if (canCrit && ready && dist <= ATTACK_REACH) {
            bot.player.setSprinting(false);
            if (bot.player.isOnGround()) bot.input.jump = true;
        }

        if (dist <= ATTACK_REACH && ready && (!canCrit || falling) && visibleTicks > REACTION && bot.world.getTime() >= nextAttack && aimingAt(bot, t)) {
            // Czasem pudłuje: macha, ale nie trafia
            if (random.nextDouble() >= MISS_CHANCE) bot.interaction.attackEntity(bot.player, t);
            nextAttack = bot.world.getTime() + 8 + random.nextInt(5);
            bot.player.swingHand(Hand.MAIN_HAND);
        }

        if (t instanceof CreeperEntity && !ready) {
            bot.navigator.fleeFrom(bot, t.getEntityPos());    // hit & run
        } else if (dist > bot.learning.current[1]) {
            bot.navigator.move(bot, t.getEntityPos(), !ready);
        } else if (dist < 1.8) {
            bot.navigator.fleeFrom(bot, t.getEntityPos());
        } else {
            // Uniki: krok w bok, zmiana strony co 1,5 s
            Vec3d to = t.getEntityPos().subtract(bot.player.getEntityPos()).normalize();
            double s = (ticks / (int) bot.learning.current[0]) % 2 == 0 ? 1 : -1;
            bot.navigator.move(bot, bot.player.getEntityPos().add(-to.z * s * 2, 0, to.x * s * 2), false);
        }
    }
}
