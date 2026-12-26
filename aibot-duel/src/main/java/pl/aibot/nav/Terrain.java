package pl.aibot.nav;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/** Ocena bloków pod kątem chodzenia. */
public final class Terrain {
    private Terrain() {}

    public static boolean loaded(World w, BlockPos p) {
        return w.getChunkManager().isChunkLoaded(p.getX() >> 4, p.getZ() >> 4);
    }

    public static boolean isDanger(World w, BlockPos p) {
        BlockState s = w.getBlockState(p);
        return s.getFluidState().isIn(FluidTags.LAVA)
                || s.isOf(Blocks.FIRE) || s.isOf(Blocks.SOUL_FIRE)
                || s.isOf(Blocks.CACTUS) || s.isOf(Blocks.MAGMA_BLOCK)
                || s.isOf(Blocks.CAMPFIRE) || s.isOf(Blocks.SOUL_CAMPFIRE)
                || s.isOf(Blocks.SWEET_BERRY_BUSH) || s.isOf(Blocks.WITHER_ROSE)
                || s.isOf(Blocks.POWDER_SNOW) || s.isOf(Blocks.COBWEB);
    }

    public static boolean isWater(World w, BlockPos p) {
        return w.getBlockState(p).getFluidState().isIn(FluidTags.WATER);
    }

    private static double height(World w, BlockPos p) {
        VoxelShape shape = w.getBlockState(p).getCollisionShape(w, p);
        return shape.isEmpty() ? 0 : shape.getMax(Direction.Axis.Y);
    }

    /** Czy ciało gracza może zająć ten blok (dywany i półbloki są OK). */
    public static boolean passable(World w, BlockPos p) {
        return loaded(w, p) && !isDanger(w, p) && height(w, p) <= 0.5;
    }

    public static boolean standable(World w, BlockPos feet) {
        if (!passable(w, feet) || !passable(w, feet.up())) return false;
        if (isWater(w, feet) || height(w, feet) > 0) return true;
        BlockPos floor = feet.down();
        double h = height(w, floor);
        return !isDanger(w, floor) && h > 0 && h <= 1.0; // płoty i mury mają 1.5
    }

    /** Czy krok w to miejsce nie skończy się w lawie lub przepaści (>3 bloki). */
    public static boolean safeToStep(World w, BlockPos feet) {
        if (!loaded(w, feet) || isDanger(w, feet)) return false;
        for (int i = 0; i <= 4; i++) {
            BlockPos p = feet.down(i);
            if (isDanger(w, p)) return false;
            if (isWater(w, p) || height(w, p) > 0) return true;
        }
        return false;
    }
}
