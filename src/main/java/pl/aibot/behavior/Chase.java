package pl.aibot.behavior;

import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.BotController;
import pl.aibot.nav.Terrain;

/** Pościg: chodzi, przekopuje się i podbudowuje, żeby dojść do celu. */
final class Chase {
    private Vec3d lastPos;
    private BlockPos digging;
    private int stuck, baseY;

    /** Zwraca true, gdy jesteśmy na miejscu. */
    boolean go(BotController bot, BlockPos dest) {
        if (bot.config.focus) return bot.navigator.goTo(bot, dest, 1.5, true);
        BlockPos feet = bot.player.getBlockPos();
        if (bot.player.isOnGround()) baseY = feet.getY();
        int up = dest.getY() - baseY;
        double flat = Math.hypot(dest.getX() - feet.getX(), dest.getZ() - feet.getZ());

        // Dokańczamy zaczęty blok
        if (digging != null) {
            if (!Terrain.passable(bot.world, digging) && bot.breaker.tick(bot, digging)) return false;
            digging = null;
            bot.breaker.stop(bot);
            stuck = 0;
        }

        if (up >= 2 && flat <= 2.5) { pillar(bot); return false; }   // cel nad nami
        if (up <= -2 && flat <= 1.5) { dig(bot, feet.down()); return false; } // cel pod nami

        Vec3d pos = bot.player.getEntityPos();
        stuck = lastPos != null && pos.squaredDistanceTo(lastPos) < 0.003 ? stuck + 1 : 0;
        lastPos = pos;
        if (stuck > 8) {
            int dx = dest.getX() - feet.getX(), dz = dest.getZ() - feet.getZ();
            Direction d = Math.abs(dx) > Math.abs(dz)
                    ? (dx > 0 ? Direction.EAST : Direction.WEST)
                    : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
            BlockPos front = feet.offset(d);
            BlockPos[] blocks = up > 0
                    ? new BlockPos[]{feet.up(2), front.up(2), front.up()}
                    : new BlockPos[]{feet.up(), front.up(), front};
            for (BlockPos p : blocks) {
                if (!Terrain.passable(bot.world, p) && bot.breaker.canBreak(bot, p)) {
                    dig(bot, p);
                    return false;
                }
            }
        }
        return bot.navigator.goTo(bot, dest, 1.5, true);
    }

    private void dig(BotController bot, BlockPos p) {
        if (bot.breaker.tick(bot, p)) digging = p.toImmutable();
    }

    /** Słupek: wykop nad głową, podskocz, postaw blok pod sobą. */
    private void pillar(BotController bot) {
        BlockPos base = new BlockPos(bot.player.getBlockX(), baseY, bot.player.getBlockZ());
        if (!Terrain.passable(bot.world, base.up(2))) { dig(bot, base.up(2)); return; }
        Vec3d center = Vec3d.ofBottomCenter(base);
        if (bot.player.isOnGround()
                && Math.hypot(center.x - bot.player.getX(), center.z - bot.player.getZ()) > 0.25) {
            bot.navigator.move(bot, center, false);
            return;
        }
        for (int i = 0; i < 36; i++) {
            if (!filler(bot.player.getInventory().getStack(i))) continue;
            if (i >= 9) {
                bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, i, 8,
                        SlotActionType.SWAP, bot.player);
                return;
            }
            bot.player.getInventory().setSelectedSlot(i);
            bot.player.setPitch(90f);
            bot.input.jump = true;
            if (bot.player.getY() >= baseY + 1.0 && bot.world.getBlockState(base).isReplaceable()) {
                bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                        new BlockHitResult(center, Direction.UP, base.down(), false));
                bot.player.swingHand(Hand.MAIN_HAND);
            }
            return;
        }
    }

    private static boolean filler(ItemStack s) {
        return s.isOf(Items.COBBLESTONE) || s.isOf(Items.COBBLED_DEEPSLATE) || s.isOf(Items.DIRT)
                || s.isOf(Items.STONE) || s.isOf(Items.NETHERRACK) || s.isOf(Items.OAK_PLANKS);
    }

    void reset() {
        digging = null;
        lastPos = null;
        stuck = 0;
    }
}
