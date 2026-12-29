package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import pl.aibot.core.BotController;
import pl.aibot.util.Look;

/**
 * Płynne wylewanie wody: obok siebie (po stronie dalszej od przeciwnika),
 * a po chwili zebranie jej z powrotem do wiadra.
 */
final class WaterPlacer {
    private static final float TURN = 40f;       // stopni na tick
    private static final int WAIT = 12;          // woda dopływa obok po 5 tickach

    private enum Phase { IDLE, POUR, WAIT, SCOOP }

    private Phase phase = Phase.IDLE;
    private BlockPos spot;          // gdzie ma się pojawić woda
    private Vec3d aim;
    private boolean underSelf;      // pod siebie: pajęczyna albo brak miejsca obok
    private int ticks;
    private long lastStart = -100;

    boolean busy() { return phase != Phase.IDLE; }

    void reset() {
        phase = Phase.IDLE;
        lastStart = -100;
    }

    void start(BotController bot, boolean inWeb) {
        long now = bot.world.getTime();
        // Poprzednia próba nie pomogła: tym razem prosto pod nogi
        boolean retry = now >= lastStart && now - lastStart < 40;
        lastStart = now;
        BlockPos beside = inWeb || retry ? null : pickSide(bot);
        underSelf = beside == null;
        spot = underSelf ? bot.player.getBlockPos().up(inWeb ? 1 : 0) : beside;
        aim = underSelf ? Vec3d.ofBottomCenter(spot) : Vec3d.ofBottomCenter(beside);
        phase = Phase.POUR;
        ticks = 0;
    }

    void tick(BotController bot) {
        if (bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
        switch (phase) {
            case POUR -> pour(bot);
            case WAIT -> {
                if (++ticks >= WAIT) { phase = Phase.SCOOP; ticks = 0; }
            }
            case SCOOP -> scoop(bot);
            default -> {}
        }
    }

    private void pour(BotController bot) {
        if (!SurvivalBehavior.hold(bot, Items.WATER_BUCKET)) { phase = Phase.IDLE; return; }
        Look.at(bot.player, aim, TURN);
        BlockHitResult hit = look(bot, RaycastContext.FluidHandling.NONE);
        // Wylewamy dopiero, gdy celownik naprawdę wskazuje właściwe miejsce
        boolean onTarget = hit.getType() == HitResult.Type.BLOCK
                && hit.getBlockPos().offset(hit.getSide()).equals(spot);
        if (!onTarget && ++ticks < 14) return;
        if (!onTarget) { // nie da się wycelować: po staremu, pod siebie
            bot.player.setPitch(90f);
            spot = bot.player.getBlockPos();
            BlockHitResult down = look(bot, RaycastContext.FluidHandling.NONE);
            if (down.getType() == HitResult.Type.BLOCK) spot = down.getBlockPos().offset(down.getSide());
        }
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        spot = spot.toImmutable();
        phase = Phase.WAIT;
        ticks = 0;
    }

    private void scoop(BotController bot) {
        if (!SurvivalBehavior.hold(bot, Items.BUCKET) || ++ticks > 20) { phase = Phase.IDLE; return; }
        Look.at(bot.player, Vec3d.ofCenter(spot), TURN);
        BlockHitResult hit = look(bot, RaycastContext.FluidHandling.SOURCE_ONLY);
        if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(spot)) {
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            phase = Phase.IDLE;
        }
    }

    private static BlockHitResult look(BotController bot, RaycastContext.FluidHandling fluids) {
        Vec3d eye = bot.player.getEyePos();
        Vec3d end = eye.add(bot.player.getRotationVec(1f).multiply(4.5));
        return bot.world.raycast(new RaycastContext(eye, end,
                RaycastContext.ShapeType.OUTLINE, fluids, bot.player));
    }

    /** Wolna kratka obok nas, jak najdalej od przeciwnika; null, gdy żadna się nie nadaje. */
    private static BlockPos pickSide(BotController bot) {
        BlockPos feet = bot.player.getBlockPos();
        LivingEntity t = bot.sensors.threat;
        BlockPos best = null;
        double top = -1;
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos p = feet.offset(d);
            BlockPos floor = p.down();
            var state = bot.world.getBlockState(p);
            if (!state.isReplaceable() || !state.getFluidState().isEmpty()
                    || !bot.world.getBlockState(floor).isSideSolidFullSquare(bot.world, floor, Direction.UP)) continue;
            Vec3d surface = Vec3d.ofBottomCenter(p);
            BlockHitResult seen = bot.world.raycast(new RaycastContext(bot.player.getEyePos(),
                    surface.add(0, -0.05, 0), RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE, bot.player));
            if (seen.getType() == HitResult.Type.BLOCK && !seen.getBlockPos().equals(floor)) continue;
            double score = t == null ? 0 : t.squaredDistanceTo(surface);
            if (score > top) { top = score; best = p; }
        }
        return best;
    }
}
