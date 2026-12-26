package pl.aibot.util;

import net.minecraft.block.BlockState;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import pl.aibot.core.BotController;
import pl.aibot.nav.Terrain;

/** Kopanie bloku najlepszym narzędziem. */
public class BlockBreaker {
    private static final double REACH = 4.4;
    private BlockPos current;

    public boolean isBreaking() { return current != null; }

    /** Nie ruszamy powietrza, bedrocka, bloków z zawartością ani sąsiadujących z lawą. */
    public boolean canBreak(BotController bot, BlockPos pos) {
        BlockState s = bot.world.getBlockState(pos);
        if (s.isAir() || !s.getFluidState().isEmpty()) return false;
        if (s.getHardness(bot.world, pos) < 0 || bot.world.getBlockEntity(pos) != null) return false;
        for (Direction d : Direction.values()) {
            if (d != Direction.DOWN && bot.world.getBlockState(pos.offset(d)).getFluidState()
                    .isIn(net.minecraft.registry.tag.FluidTags.LAVA)) return false;
        }
        return true;
    }

    public boolean inReach(BotController bot, BlockPos pos) {
        return bot.player.getEyePos().distanceTo(Vec3d.ofCenter(pos)) <= REACH;
    }

    /** Jeden tick kopania. Zwraca false, gdy bloku nie da się teraz kopać. */
    public boolean tick(BotController bot, BlockPos pos) {
        if (!inReach(bot, pos) || !canBreak(bot, pos)) { stop(bot); return false; }

        BlockHitResult hit = bot.world.raycast(new RaycastContext(bot.player.getEyePos(), Vec3d.ofCenter(pos),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, bot.player));
        BlockPos actual = pos;
        Direction side = Direction.UP;
        if (hit.getType() == HitResult.Type.BLOCK) {
            actual = hit.getBlockPos(); // najpierw to, co zasłania
            side = hit.getSide();
        }
        // Nie kopiemy bloku, na którym stoimy, jeśli pod nim nie ma bezpiecznego gruntu
        boolean underFeet = actual.equals(bot.player.getBlockPos().down());
        if (!canBreak(bot, actual) || (underFeet && !Terrain.safeToStep(bot.world, actual.down()))) {
            stop(bot);
            return false;
        }
        bot.inventory.selectTool(bot, bot.world.getBlockState(actual));
        if (Look.at(bot.player, Vec3d.ofCenter(actual), 30f) > 5f) return true;

        if (current != null && !current.equals(actual)) bot.interaction.cancelBlockBreaking();
        current = actual.toImmutable();
        bot.interaction.updateBlockBreakingProgress(actual, side);
        bot.player.swingHand(Hand.MAIN_HAND);
        return true;
    }

    public void stop(BotController bot) {
        if (current != null && bot.interaction != null) bot.interaction.cancelBlockBreaking();
        current = null;
    }
}
