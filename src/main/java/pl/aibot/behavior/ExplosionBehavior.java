package pl.aibot.behavior;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import pl.aibot.core.*;
import pl.aibot.util.Look;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ochrona przed wybuchami: ścianka 2 bloki wysokości tuż przed botem, od strony zagrożenia,
 * plus tarcza, jeśli jest w drugiej ręce. Gdy nie da się osłonić, zachowanie oddaje
 * sterowanie dalej (np. ucieczce przed creeperem).
 */
public class ExplosionBehavior implements Behavior {
    /** Od najodporniejszych. Bez piasku i żwiru, bo spadają. */
    private static final List<Item> BLOCKS = List.of(Items.OBSIDIAN, Items.CRYING_OBSIDIAN,
            Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.STONE, Items.DEEPSLATE, Items.BLACKSTONE,
            Items.END_STONE, Items.OAK_PLANKS, Items.SPRUCE_PLANKS, Items.BIRCH_PLANKS,
            Items.DIRT, Items.NETHERRACK);
    private static final long IGNORE_TICKS = 200; // bezczynne źródło obsługujemy raz na 10 s

    /** active = zaraz wybuchnie; inaczej tylko może. */
    private record Danger(Vec3d pos, boolean active, Object key, double distance) {}

    private final Map<Object, Long> handled = new HashMap<>();
    private Danger danger;
    private boolean raised;

    @Override public BotState state() { return BotState.OSLONA; }

    @Override public void newWorld() { handled.clear(); danger = null; }

    @Override
    public boolean canRun(BotController bot) {
        danger = null;
        if (!bot.config.blast || bot.player.isInLava()) return false;
        Danger d = scan(bot);
        if (d == null) return false;
        boolean exposed = exposed(bot, d.pos);
        // Za ścianą czekamy tylko na to, co właśnie ma wybuchnąć
        if (!exposed && !d.active) return false;
        if (exposed && nextCell(bot, d.pos) == null && !hasShield(bot)) return false;
        danger = d;
        return true;
    }

    @Override
    public void tick(BotController bot) {
        if (danger == null) return;
        bot.breaker.stop(bot);
        BlockPos cell = exposed(bot, danger.pos) ? nextCell(bot, danger.pos) : null;
        if (cell != null) {
            if (bot.player.isUsingItem()) { // najpierw puszczamy tarczę, łuk lub jedzenie
                bot.interaction.stopUsingItem(bot.player);
                raised = false;
            }
            place(bot, cell);
            if (!danger.active) handled.putIfAbsent(danger.key, bot.world.getTime() + IGNORE_TICKS);
            return;
        }
        if (!danger.active) handled.putIfAbsent(danger.key, bot.world.getTime() + IGNORE_TICKS);
        Look.at(bot.player, danger.pos, 180f);
        if (hasShield(bot)) {
            if (!bot.player.isUsingItem()) bot.interaction.interactItem(bot.player, Hand.OFF_HAND);
            bot.input.use = true;
            raised = true;
        }
    }

    @Override
    public void stop(BotController bot) {
        if (raised && bot.player != null && bot.interaction != null) {
            if (bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
            bot.input.use = false;
        }
        raised = false;
    }

    // ---------- wykrywanie ----------

    /** Najpierw zagrożenia aktywne, w obrębie grupy najbliższe. */
    private Danger scan(BotController bot) {
        long now = bot.world.getTime();
        handled.values().removeIf(until -> until <= now || until > now + IGNORE_TICKS);
        Danger best = null;
        for (Entity e : bot.world.getEntities()) {
            if (e == bot.player || !e.isAlive()) continue;
            EntityType<?> type = e.getType();
            double dist = bot.player.distanceTo(e);
            boolean active;
            double range;
            if (type == EntityType.TNT) { active = true; range = 9; }
            else if (e instanceof CreeperEntity c) {
                active = c.getFuseSpeed() > 0 || c.isIgnited();
                if (!active) continue; // zwykłym creeperem zajmuje się walka (hit & run)
                range = 7;
            } else if (type == EntityType.FIREBALL || type == EntityType.WITHER_SKULL) {
                if (!incoming(bot, e)) continue;
                active = true;
                range = 20;
            } else if (type == EntityType.TNT_MINECART || type == EntityType.END_CRYSTAL) {
                active = false;
                range = 6;
            } else continue;
            if (dist > range) continue;
            Vec3d center = e.getBoundingBox().getCenter();
            best = better(bot, best, new Danger(center, active, e.getId(), dist));
        }
        // Niezapalone bloki TNT tuż obok
        BlockPos origin = bot.player.getBlockPos();
        for (BlockPos p : BlockPos.iterate(origin.add(-4, -1, -4), origin.add(4, 2, 4))) {
            if (!bot.world.getBlockState(p).isOf(Blocks.TNT)) continue;
            Vec3d center = Vec3d.ofCenter(p);
            double dist = bot.player.getEntityPos().distanceTo(center);
            best = better(bot, best, new Danger(center, false, p.toImmutable(), dist));
        }
        return best;
    }

    private Danger better(BotController bot, Danger old, Danger next) {
        // 10 ticków na dokończenie ściany, potem przerwa
        Long until = handled.get(next.key);
        if (!next.active && until != null && until - bot.world.getTime() < IGNORE_TICKS - 10) return old;
        // Zasłonięte bezczynne źródło (np. TNT pod podłogą) nie może przysłonić innych
        if (!next.active && !exposed(bot, next.pos)) return old;
        if (old == null || (next.active && !old.active)) return next;
        return next.active == old.active && next.distance < old.distance ? next : old;
    }

    private static boolean incoming(BotController bot, Entity e) {
        Vec3d v = e.getVelocity();
        if (v.lengthSquared() < 0.01) return false;
        Vec3d toMe = bot.player.getEyePos().subtract(e.getEntityPos());
        return v.normalize().dotProduct(toMe.normalize()) > 0.85;
    }

    /** Czy od źródła wybuchu widać nasze nogi lub głowę. */
    private static boolean exposed(BotController bot, Vec3d source) {
        Vec3d legs = bot.player.getEntityPos().add(0, 0.3, 0);
        return clear(bot, source, legs) || clear(bot, source, bot.player.getEyePos());
    }

    private static boolean clear(BotController bot, Vec3d from, Vec3d to) {
        // Start tuż poza blokiem źródła, żeby blok TNT nie zasłaniał sam siebie
        Vec3d start = from.add(to.subtract(from).normalize().multiply(0.87));
        return from.distanceTo(to) <= 0.87 || bot.world.raycast(new RaycastContext(start, to,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot.player))
                .getType() == HitResult.Type.MISS;
    }

    // ---------- budowanie ----------

    /** Następne wolne miejsce w ściance, na którym da się postawić blok; null, gdy brak. */
    private BlockPos nextCell(BotController bot, Vec3d source) {
        if (blockItem(bot) == null) return null;
        BlockPos feet = bot.player.getBlockPos();
        double dx = source.x - bot.player.getX(), dz = source.z - bot.player.getZ();
        Direction x = dx > 0 ? Direction.EAST : Direction.WEST;
        Direction z = dz > 0 ? Direction.SOUTH : Direction.NORTH;
        boolean xFirst = Math.abs(dx) > Math.abs(dz);
        Direction main = xFirst ? x : z, side = xFirst ? z : x;
        boolean diagonal = Math.min(Math.abs(dx), Math.abs(dz)) > 0.5 * Math.max(Math.abs(dx), Math.abs(dz));
        for (Direction d : diagonal ? new Direction[]{main, side} : new Direction[]{main}) {
            BlockPos low = feet.offset(d);
            if (canPlace(bot, low)) return low;
            if (canPlace(bot, low.up())) return low.up();
        }
        return null;
    }

    private static boolean canPlace(BotController bot, BlockPos p) {
        if (!bot.world.getBlockState(p).isReplaceable()) return false;
        BlockPos below = p.down();
        BlockState support = bot.world.getBlockState(below);
        // Kliknięcie w skrzynię lub piec otworzyłoby okno zamiast postawić blok
        if (support.hasBlockEntity() || support.isOf(Blocks.CRAFTING_TABLE)
                || !support.isSideSolidFullSquare(bot.world, below, Direction.UP)) return false;
        Box space = new Box(p);
        for (Entity e : bot.world.getEntities()) {
            // Przedmioty i pociski nie blokują stawiania, gracze, moby, TNT i wagoniki tak
            if ((e instanceof net.minecraft.entity.LivingEntity || e.getType() == EntityType.TNT
                    || e.getType() == EntityType.TNT_MINECART || e.getType() == EntityType.END_CRYSTAL)
                    && e.getBoundingBox().intersects(space)) return false;
        }
        return true;
    }

    private void place(BotController bot, BlockPos p) {
        Item item = blockItem(bot);
        if (item == null || !SurvivalBehavior.hold(bot, item)) return;
        BlockPos below = p.down();
        Vec3d face = Vec3d.ofBottomCenter(p); // górna ścianka bloku pod spodem
        Look.at(bot.player, face, 180f);
        bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                new BlockHitResult(face, Direction.UP, below, false));
        bot.player.swingHand(Hand.MAIN_HAND);
    }

    private static Item blockItem(BotController bot) {
        for (Item item : BLOCKS) if (SurvivalBehavior.find(bot, item) >= 0) return item;
        return null;
    }

    private static boolean hasShield(BotController bot) {
        ItemStack off = bot.player.getOffHandStack();
        return off.isOf(Items.SHIELD) && !bot.player.getItemCooldownManager().isCoolingDown(off);
    }
}
