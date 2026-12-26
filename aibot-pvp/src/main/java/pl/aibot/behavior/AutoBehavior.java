package pl.aibot.behavior;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import pl.aibot.core.*;
import pl.aibot.core.BotConfig.Goal;
import pl.aibot.nav.Terrain;
import pl.aibot.util.Look;
import pl.aibot.util.Sensors;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/** Samodzielny postęp: drewno -> stół -> drewniany kilof -> kamień -> kamienne narzędzia. */
public class AutoBehavior implements Behavior {
    private static final Predicate<ItemStack> LOG = s -> s.isIn(ItemTags.LOGS);
    private static final Predicate<ItemStack> PLANK = s -> s.isIn(ItemTags.PLANKS);
    private static final Predicate<ItemStack> STICK = s -> s.isOf(Items.STICK);
    private static final Predicate<ItemStack> STONE = s -> s.isIn(ItemTags.STONE_TOOL_MATERIALS);
    private static final Predicate<ItemStack> TABLE = s -> s.isOf(Items.CRAFTING_TABLE);

    private final Random random = new Random();
    private final Set<BlockPos> skipped = new HashSet<>();
    private BlockPos table, target, pickup, wander, step;
    private Direction digDir = Direction.NORTH;
    private int wait, targetTicks, pickupTicks, walkTicks, stepTicks, digFails;
    private boolean awaitingResult, openedTable;
    private String lastMessage = "";
    private boolean climbing;
    private int baseY;
    private static final Predicate<ItemStack> FILLER = s -> s.isOf(Items.COBBLESTONE)
            || s.isOf(Items.COBBLED_DEEPSLATE) || s.isOf(Items.DIRT) || s.isOf(Items.ANDESITE)
            || s.isOf(Items.DIORITE) || s.isOf(Items.GRANITE) || s.isOf(Items.NETHERRACK);

    @Override public BotState state() { return BotState.AUTO; }

    @Override
    public boolean canRun(BotController bot) {
        return bot.config.goal == Goal.AUTO && bot.config.follow == null;
    }

    /** Trwa układanie składników: nie wolno w tym czasie porządkować ekwipunku. */
    public boolean isCrafting() { return awaitingResult || openedTable; }

    /** Czy otwarty ekran stołu należy do bota. */
    public boolean ownsScreen() { return openedTable; }

    @Override
    public void tick(BotController bot) {
        if (wait > 0) { wait--; return; }
        if (awaitingResult) { takeResult(bot); return; }

        if (pickupTicks > 0) {
            pickupTicks--;
            bot.navigator.goTo(bot, pickup, 0.7, true);
            return;
        }

        if (climbing) { climb(bot); return; }

        LivingEntity prey = needsFood(bot) && !underground(bot) ? findPrey(bot) : null;
        if (prey != null) { hunt(bot, prey); return; }

        boolean anyPick = count(bot, s -> s.isIn(ItemTags.PICKAXES)) > 0;
        boolean goodPick = count(bot, s -> s.isIn(ItemTags.PICKAXES) && !s.isOf(Items.WOODEN_PICKAXE)
                && !s.isOf(Items.GOLDEN_PICKAXE)) > 0;

        if (!anyPick) {
            make(bot, "drewniany kilof", PLANK, 3, 2, new int[]{1, 2, 3}, new int[]{5, 8});
        } else if (!goodPick) {
            make(bot, "kamienny kilof", STONE, 3, 2, new int[]{1, 2, 3}, new int[]{5, 8});
        } else if (count(bot, s -> s.isIn(ItemTags.SWORDS)) == 0) {
            make(bot, "kamienny miecz", STONE, 2, 1, new int[]{2, 5}, new int[]{8});
        } else if (count(bot, s -> s.isIn(ItemTags.AXES)) == 0) {
            make(bot, "kamienną siekierę", STONE, 3, 2, new int[]{1, 2, 4}, new int[]{5, 8});
        } else {
            close(bot);
            if (underground(bot)) { climb(bot); return; }
            announce("Mam kamienne narzędzia. Teraz eksploruję.");
            wander(bot);
        }
    }

    /** Robi jeden brakujący krok w stronę przedmiotu. */
    private void make(BotController bot, String name, Predicate<ItemStack> material, int amount, int sticks,
                      int[] materialCells, int[] stickCells) {
        if (table != null && Terrain.loaded(bot.world, table)
                && (!bot.world.getBlockState(table).isOf(Blocks.CRAFTING_TABLE)
                || table.getSquaredDistance(bot.player.getBlockPos()) > 32 * 32)) table = null;

        boolean hasTable = table != null || count(bot, TABLE) > 0;
        boolean wood = material == PLANK;
        int planksNeeded = (wood ? amount : 0) + (count(bot, STICK) < sticks ? 2 : 0) + (hasTable ? 0 : 4);
        int planks = count(bot, PLANK);

        if (planks + 4 * count(bot, LOG) < planksNeeded) {
            close(bot);
            if (underground(bot)) { climb(bot); return; }
            announce("Zbieram drewno (cel: " + name + ")");
            gather(bot, s -> s.isIn(BlockTags.LOGS), false);
        } else if (!wood && count(bot, material) < amount) {
            close(bot);
            announce("Szukam kamienia (cel: " + name + ")");
            gather(bot, s -> s.isOf(Blocks.STONE) || s.isOf(Blocks.COBBLESTONE), true);
        } else if (planks < planksNeeded) {
            close(bot);
            craft(bot, new int[]{1}, LOG, null, null);
        } else if (count(bot, STICK) < sticks) {
            close(bot);
            craft(bot, new int[]{1, 3}, PLANK, null, null);
        } else if (!hasTable) {
            craft(bot, new int[]{1, 2, 3, 4}, PLANK, null, null);
        } else if (table == null) {
            placeTable(bot);
        } else if (openedTable && bot.player.currentScreenHandler instanceof CraftingScreenHandler) {
            announce("Robię: " + name);
            craft(bot, materialCells, material, stickCells, STICK);
        } else {
            openTable(bot);
        }
    }

    // ---------- polowanie ----------

    private boolean needsFood(BotController bot) {
        boolean armed = count(bot, st -> st.isIn(ItemTags.SWORDS)) > 0;
        boolean hungry = bot.player.getHungerManager().getFoodLevel() <= 14;
        return (armed || hungry)
                && count(bot, st -> st.contains(DataComponentTypes.FOOD) && !st.isOf(Items.ROTTEN_FLESH)) < 4;
    }

    /** Tylko dorosłe krowy, świnie i owce w promieniu 32 kratek. */
    private LivingEntity findPrey(BotController bot) {
        LivingEntity found = null;
        double top = 32 * 32;
        for (Entity e : bot.world.getEntities()) {
            if (!(e instanceof LivingEntity animal) || !animal.isAlive() || animal.isBaby()) continue;
            EntityType<?> type = animal.getType();
            if (type != EntityType.COW && type != EntityType.PIG && type != EntityType.SHEEP) continue;
            double d = bot.player.squaredDistanceTo(animal);
            if (d < top) { top = d; found = animal; }
        }
        return found;
    }

    private void hunt(BotController bot, LivingEntity prey) {
        close(bot);
        announce("Poluję na jedzenie");
        bot.breaker.stop(bot);
        if (Sensors.reachDistance(bot, prey) > 2.7 || !bot.player.canSee(prey)) {
            bot.navigator.goTo(bot, prey.getBlockPos(), 1.5, true);
            return;
        }
        bot.inventory.selectWeapon(bot);
        float error = Look.at(bot.player, prey.getBoundingBox().getCenter(), 35f);
        if (error < 8f && bot.player.getAttackCooldownProgress(0.5f) >= 0.95f) {
            bot.interaction.attackEntity(bot.player, prey);
            bot.player.swingHand(Hand.MAIN_HAND);
            pickup = prey.getBlockPos(); // po zabiciu podchodzimy po mięso
            pickupTicks = 30;
        }
    }

    // ---------- wychodzenie na powierzchnię ----------

    private int surfaceY(BotController bot) {
        BlockPos p = bot.player.getBlockPos();
        return bot.world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ());
    }

    private boolean underground(BotController bot) {
        return surfaceY(bot) - bot.player.getBlockY() > 4;
    }

    /** Słupek: wykop nad głową, podskocz, postaw blok pod sobą. */
    private void climb(BotController bot) {
        if (!climbing) {
            climbing = true;
            baseY = bot.player.getBlockY();
            announce("Wychodzę na powierzchnię");
        }
        if (bot.player.isOnGround()) {
            if (bot.player.getBlockY() >= surfaceY(bot)) { climbing = false; bot.breaker.stop(bot); return; }
            baseY = bot.player.getBlockY();
        }

        if (count(bot, FILLER) == 0) { // najpierw zdobądź materiał ze ścian
            gather(bot, st -> st.isOf(Blocks.STONE) || st.isOf(Blocks.DIRT) || st.isOf(Blocks.DEEPSLATE), false);
            return;
        }

        BlockPos base = new BlockPos(bot.player.getBlockX(), baseY, bot.player.getBlockZ());
        for (BlockPos p : new BlockPos[]{base.up(2), base.up(3)}) {
            if (!bot.world.getBlockState(p).getFluidState().isEmpty()) { // woda lub lawa: inne miejsce
                climbing = false;
                wander(bot);
                return;
            }
            if (!Terrain.passable(bot.world, p)) {
                if (!bot.breaker.tick(bot, p)) { climbing = false; wander(bot); }
                return;
            }
        }
        bot.breaker.stop(bot);

        Vec3d center = Vec3d.ofBottomCenter(base);
        if (bot.player.isOnGround()
                && Math.hypot(center.x - bot.player.getX(), center.z - bot.player.getZ()) > 0.25) {
            bot.navigator.move(bot, center, false);
            return;
        }
        if (!selectFiller(bot)) return;
        bot.player.setPitch(90f);
        bot.input.jump = true;
        if (bot.player.getY() >= baseY + 1.0 && bot.world.getBlockState(base).isReplaceable()) {
            BlockPos floor = base.down();
            bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                    new BlockHitResult(Vec3d.ofBottomCenter(base), Direction.UP, floor, false));
            bot.player.swingHand(Hand.MAIN_HAND);
        }
    }

    private boolean selectFiller(BotController bot) {
        for (int i = 0; i < 36; i++) {
            if (!FILLER.test(bot.player.getInventory().getStack(i))) continue;
            if (i >= 9) {
                click(bot, i, 8, SlotActionType.SWAP);
                wait = 5;
                return false;
            }
            bot.player.getInventory().setSelectedSlot(i);
            return true;
        }
        return false;
    }

    // ---------- crafting ----------

    private void craft(BotController bot, int[] cellsA, Predicate<ItemStack> a, int[] cellsB, Predicate<ItemStack> b) {
        if (!bot.player.currentScreenHandler.getCursorStack().isEmpty()) { close(bot); wait = 10; return; }
        fill(bot, cellsA, a);
        if (cellsB != null) fill(bot, cellsB, b);
        awaitingResult = true;
        wait = 8; // wynik przychodzi z serwera
    }

    private void fill(BotController bot, int[] cells, Predicate<ItemStack> item) {
        boolean big = bot.player.currentScreenHandler instanceof CraftingScreenHandler;
        for (int cell : cells) {
            for (int i = 0; i < 36; i++) {
                if (!item.test(bot.player.getInventory().getStack(i))) continue;
                int from = big ? (i < 9 ? 37 + i : i + 1) : (i < 9 ? 36 + i : i);
                click(bot, from, 0, SlotActionType.PICKUP); // bierzemy stos
                click(bot, cell, 1, SlotActionType.PICKUP); // jedna sztuka na siatkę
                click(bot, from, 0, SlotActionType.PICKUP); // reszta wraca
                break;
            }
        }
    }

    private void takeResult(BotController bot) {
        awaitingResult = false;
        if (bot.player.currentScreenHandler.getSlot(0).hasStack()) {
            click(bot, 0, 0, SlotActionType.QUICK_MOVE);
        } else {
            bot.player.closeHandledScreen(); // nic nie wyszło: składniki wracają
            openedTable = false;
        }
        wait = 6;
    }

    private void click(BotController bot, int slot, int button, SlotActionType type) {
        bot.interaction.clickSlot(bot.player.currentScreenHandler.syncId, slot, button, type, bot.player);
    }

    private void placeTable(BotController bot) {
        int slot = -1;
        for (int i = 0; i < 36; i++) {
            if (TABLE.test(bot.player.getInventory().getStack(i))) { slot = i; break; }
        }
        if (slot < 0) return;
        if (slot >= 9) {
            click(bot, slot, 8, SlotActionType.SWAP);
            slot = 8;
            wait = 5;
        }
        bot.player.getInventory().setSelectedSlot(slot);

        BlockPos feet = bot.player.getBlockPos();
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos spot = feet.offset(d);
            BlockPos floor = spot.down();
            if (!bot.world.getBlockState(spot).isReplaceable()
                    || !bot.world.getBlockState(spot).getFluidState().isEmpty()
                    || !bot.world.getBlockState(floor).isSideSolidFullSquare(bot.world, floor, Direction.UP)) continue;
            Vec3d hit = Vec3d.ofBottomCenter(spot);
            Look.at(bot.player, hit, 180f);
            bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                    new BlockHitResult(hit, Direction.UP, floor, false));
            table = spot.toImmutable();
            wait = 10;
            return;
        }
        wander(bot); // brak miejsca na stół, odchodzimy kawałek
    }

    private void openTable(BotController bot) {
        openedTable = false;
        if (bot.player.getEyePos().distanceTo(Vec3d.ofCenter(table)) > 4) {
            if (++walkTicks > 300) { table = null; walkTicks = 0; return; }
            bot.navigator.goTo(bot, table, 2, true);
            return;
        }
        walkTicks = 0;
        Vec3d center = Vec3d.ofCenter(table);
        Look.at(bot.player, center, 180f);
        bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                new BlockHitResult(center, Direction.UP, table, false));
        openedTable = true;
        wait = 10;
    }

    private void close(BotController bot) {
        if (openedTable && bot.player != null) bot.player.closeHandledScreen();
        openedTable = false;
    }

    // ---------- zbieranie ----------

    private void gather(BotController bot, Predicate<BlockState> wanted, boolean digIfMissing) {
        if (target != null && !wanted.test(bot.world.getBlockState(target))) {
            bot.breaker.stop(bot);
            pickup = target;
            while (pickup.getY() > bot.player.getBlockY() - 3 && Terrain.passable(bot.world, pickup.down())
                    && bot.world.getBlockState(pickup.down()).getFluidState().isEmpty()) pickup = pickup.down();
            pickupTicks = 30;
            target = null;
            return;
        }
        if (target == null) {
            target = scan(bot, wanted, digIfMissing);
            targetTicks = 0;
            if (target == null) {
                if (digIfMissing) digDown(bot);
                else wander(bot);
                return;
            }
        }
        if (++targetTicks > 300) { skipped.add(target); target = null; bot.breaker.stop(bot); return; }

        if (bot.breaker.inReach(bot, target)) {
            if (!bot.breaker.tick(bot, target)) { skipped.add(target); target = null; }
        } else {
            bot.breaker.stop(bot);
            bot.navigator.goTo(bot, target, 2.5, true);
        }
    }

    private BlockPos scan(BotController bot, Predicate<BlockState> wanted, boolean onlyExposed) {
        BlockPos o = bot.player.getBlockPos();
        BlockPos found = null;
        double top = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.iterate(o.add(-24, -5, -24), o.add(24, 8, 24))) {
            double d = p.getSquaredDistance(o);
            if (d >= top || !wanted.test(bot.world.getBlockState(p)) || skipped.contains(p)
                    || !bot.breaker.canBreak(bot, p) || (onlyExposed && !exposed(bot, p))) continue;
            top = d;
            found = p.toImmutable();
        }
        return found;
    }

    private boolean exposed(BotController bot, BlockPos p) {
        for (Direction d : Direction.values()) {
            if (bot.world.getBlockState(p.offset(d)).isAir()) return true;
        }
        return false;
    }

    /** Kopie schodki w dół, aż trafi na kamień. Omija wodę, lawę i dziury. */
    private void digDown(BotController bot) {
        if (step != null) {
            if (bot.player.getBlockPos().equals(step) || ++stepTicks > 40) step = null;
            else { bot.navigator.move(bot, Vec3d.ofBottomCenter(step), false); return; }
        }
        BlockPos front = bot.player.getBlockPos().offset(digDir);
        BlockPos next = front.down();
        boolean safe = !bot.world.getBlockState(next.down()).isAir();
        for (BlockPos p : new BlockPos[]{front.up(), front, next, next.down()}) {
            if (!bot.world.getBlockState(p).getFluidState().isEmpty()) safe = false;
        }
        if (safe) {
            for (BlockPos p : new BlockPos[]{front.up(), front, next}) {
                if (Terrain.passable(bot.world, p)) continue;
                if (bot.breaker.tick(bot, p)) return;
                safe = false;
                break;
            }
        }
        if (!safe) {
            digDir = digDir.rotateYClockwise();
            if (++digFails >= 4) { digFails = 0; wander(bot); }
            return;
        }
        digFails = 0;
        step = next;
        stepTicks = 0;
    }

    private void wander(BotController bot) {
        if (wander != null && ++walkTicks < 200 && !bot.navigator.goTo(bot, wander, 2, true)) return;
        walkTicks = 0;
        wander = null;
        BlockPos o = bot.player.getBlockPos();
        for (int i = 0; i < 20 && wander == null; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            BlockPos base = o.add((int) (Math.cos(angle) * 18), 0, (int) (Math.sin(angle) * 18));
            for (int dy = 8; dy >= -8; dy--) {
                if (Terrain.standable(bot.world, base.up(dy))) { wander = base.up(dy); break; }
            }
        }
    }

    private int count(BotController bot, Predicate<ItemStack> item) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = bot.player.getInventory().getStack(i);
            if (!s.isEmpty() && item.test(s)) n += s.getCount();
        }
        return n;
    }

    private void announce(String message) {
        if (!message.equals(lastMessage)) BotController.say(message);
        lastMessage = message;
    }

    @Override
    public void stop(BotController bot) {
        bot.breaker.stop(bot);
        close(bot);
        awaitingResult = false;
        wait = 0;
        climbing = false;
        step = null;
        target = null;
        wander = null;
    }
}
