package pl.aibot.behavior;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.AbstractFurnaceScreenHandler;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.screen.EnchantmentScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.LightType;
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
    private BlockPos furnace;
    private boolean openedFurnace;
    private static final int MIN_LEVEL = 8;   // bez biblioteczek stół daje najwyżej poziom 8
    private BlockPos enchantTable;
    private boolean openedEnchant, enchanting, enchanted;
    private long enchantRetry, nextTableScan;
    private static final Predicate<ItemStack> LAPIS = s -> s.isOf(Items.LAPIS_LAZULI);
    private static final Predicate<ItemStack> CANE = s -> s.isOf(Items.SUGAR_CANE);
    private static final Predicate<ItemStack> PAPER = s -> s.isOf(Items.PAPER);
    private static final Predicate<ItemStack> LEATHER = s -> s.isOf(Items.LEATHER);
    private static final Predicate<ItemStack> BOOK = s -> s.isOf(Items.BOOK);
    private static final Predicate<ItemStack> OBSIDIAN = s -> s.isOf(Items.OBSIDIAN);
    private int floorY = Integer.MIN_VALUE; // poziom, na którym zamiast schodów kopiemy tunel
    private static final Predicate<ItemStack> IRON = s -> s.isOf(Items.IRON_INGOT);
    private static final Predicate<ItemStack> DIAMOND = s -> s.isOf(Items.DIAMOND);
    private static final Predicate<ItemStack> RAW_IRON = s -> s.isOf(Items.RAW_IRON);
    private static final Predicate<ItemStack> RAW_MEAT = s -> s.isOf(Items.BEEF) || s.isOf(Items.PORKCHOP)
            || s.isOf(Items.MUTTON);
    private static final Predicate<ItemStack> FUEL = s -> s.isOf(Items.COAL) || s.isOf(Items.CHARCOAL)
            || s.isIn(ItemTags.PLANKS);
    private static final Predicate<ItemStack> FILLER = s -> s.isOf(Items.COBBLESTONE)
            || s.isOf(Items.COBBLED_DEEPSLATE) || s.isOf(Items.DIRT) || s.isOf(Items.ANDESITE)
            || s.isOf(Items.DIORITE) || s.isOf(Items.GRANITE) || s.isOf(Items.NETHERRACK);

    @Override public BotState state() { return BotState.AUTO; }

    private static final int IDLE_LIMIT = 200;      // 10 s w jednym miejscu bez efektu
    private static final int BARREN_LIMIT = 2400;   // 2 min bez nowych przedmiotów
    private Vec3d anchor;
    private int idleTicks, barrenTicks, relocateTicks, lastItems = -1;
    private BlockPos cave, death;
    private int caveTicks;
    private long nextCaveScan, deathUntil;
    private net.minecraft.registry.RegistryKey<net.minecraft.world.World> deathWorld;
    private final Set<BlockPos> visitedCaves = new HashSet<>();

    /** Po śmierci w trybie progresu: wróć po rzeczy, zanim znikną (5 min). */
    public void died(BotController bot) {
        BlockPos p = bot.player.getBlockPos();
        death = bot.player.isInLava() || p.getY() < bot.world.getBottomY() ? null : p; // z lawy i pustki nie ma czego zbierać
        deathWorld = bot.world.getRegistryKey();
        deathUntil = bot.world.getTime() + 6000;
    }

    private boolean recover(BotController bot) {
        if (death == null) return false;
        if (bot.world.getRegistryKey() != deathWorld) return false;
        if (bot.world.getTime() > deathUntil || bot.navigator.goTo(bot, death, 1.5, true)) {
            death = null;
            return false;
        }
        announce("Wracam po rzeczy");
        return true;
    }

    /**
     * Strażnik zacięć: gdy stoimy w miejscu i nic nie kopiemy, porzucamy cel i idziemy gdzie indziej.
     * Zwraca true, gdy przejął sterowanie.
     */
    private boolean unstick(BotController bot) {
        if (relocateTicks > 0) {
            relocateTicks--;
            wander(bot);
            return true;
        }
        int items = count(bot, s -> true);
        barrenTicks = items != lastItems ? 0 : barrenTicks + 1;
        lastItems = items;
        Vec3d pos = bot.player.getEntityPos();
        // Otwarty stół i piec (przetapianie) to nie jest zacięcie
        boolean working = isCrafting() || bot.breaker.isBreaking();
        if (anchor == null || working || pos.squaredDistanceTo(anchor) > 4) {
            anchor = pos;
            idleTicks = 0;
        } else {
            idleTicks++;
        }
        if (idleTicks < IDLE_LIMIT && (barrenTicks < BARREN_LIMIT || isCrafting())) return false;
        relocateTicks = barrenTicks >= BARREN_LIMIT ? 400 : 120;
        if (target != null) skipped.add(target);
        close(bot);
        bot.breaker.stop(bot);
        bot.navigator.reset();
        target = step = wander = cave = null;
        climbing = false;
        pickupTicks = 0;
        digDir = digDir.rotateYClockwise();
        anchor = null;
        idleTicks = barrenTicks = 0;
        lastMessage = "";
        announce("Utknąłem, zmieniam miejsce");
        return true;
    }

    /** Idziemy do nowej, ciemnej jaskini w okolicy; false, gdy żadnej nie widać. */
    private boolean explore(BotController bot) {
        if (cave == null) {
            if (bot.world.getTime() < nextCaveScan) return false;
            nextCaveScan = bot.world.getTime() + 100;
            BlockPos o = bot.player.getBlockPos();
            double top = Double.MAX_VALUE;
            for (BlockPos p : BlockPos.iterate(o.add(-24, -16, -24), o.add(24, 4, 24))) {
                double d = p.getSquaredDistance(o);
                if (d >= top || d < 64 || bot.world.getLightLevel(LightType.SKY, p) > 0
                        || !Terrain.standable(bot.world, p)
                        || visitedCaves.contains(new BlockPos(p.getX() >> 3, p.getY() >> 3, p.getZ() >> 3))) continue;
                top = d;
                cave = p.toImmutable();
            }
            caveTicks = 0;
            if (cave == null) return false;
        }
        if (++caveTicks > 200 || bot.navigator.goTo(bot, cave, 2, true)) {
            visitedCaves.add(new BlockPos(cave.getX() >> 3, cave.getY() >> 3, cave.getZ() >> 3));
            cave = null;
        }
        return true;
    }

    @Override
    public boolean canRun(BotController bot) {
        return bot.config.goal == Goal.AUTO && bot.config.follow == null;
    }

    /** Trwa układanie składników: nie wolno w tym czasie porządkować ekwipunku. */
    public boolean isCrafting() { return awaitingResult || openedTable || openedFurnace || openedEnchant || enchanting; }

    /** Czy otwarty ekran stołu należy do bota. */
    public boolean ownsScreen() { return openedTable || openedFurnace || openedEnchant; }

    @Override
    public void tick(BotController bot) {
        if (wait > 0) { wait--; return; }
        if (awaitingResult) { takeResult(bot); return; }
        if (unstick(bot) || recover(bot)) return;
        floorY = Integer.MIN_VALUE;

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
            if (bot.config.progress) { progress(bot); return; }
            close(bot);
            if (underground(bot)) { climb(bot); return; }
            announce("Mam kamienne narzędzia. Teraz eksploruję.");
            wander(bot);
        }
    }

    // ---------- progres: żelazo i diamenty ----------

    private void progress(BotController bot) {
        boolean ironPick = owns(bot, Items.IRON_PICKAXE) || owns(bot, Items.DIAMOND_PICKAXE)
                || owns(bot, Items.NETHERITE_PICKAXE);
        if (!ironPick) {
            ingots(bot, "żelazny kilof", Items.IRON_PICKAXE, 3, new int[]{1, 2, 3}, 2, new int[]{5, 8});
        } else if (!owns(bot, Items.SHIELD)) {
            if (count(bot, IRON) < 1) smeltIron(bot, 1);
            else if (wood(bot, 6)) {
                if (count(bot, PLANK) < 6) planks(bot);
                else tableCraft(bot, "tarczę", new int[]{2}, IRON, new int[]{1, 3, 4, 5, 6, 8}, PLANK);
            }
        } else if (!sword(bot)) {
            gems(bot, "diamentowy miecz", 2, new int[]{2, 5}, 1, new int[]{8});
        } else if (!owns(bot, Items.DIAMOND_PICKAXE) && !owns(bot, Items.NETHERITE_PICKAXE)) {
            gems(bot, "diamentowy kilof", 3, new int[]{1, 2, 3}, 2, new int[]{5, 8});
        } else if (!owns(bot, Items.DIAMOND_CHESTPLATE) && !owns(bot, Items.NETHERITE_CHESTPLATE)) {
            gems(bot, "diamentowy napierśnik", 8, new int[]{1, 3, 4, 5, 6, 7, 8, 9}, 0, null);
        } else if (!owns(bot, Items.DIAMOND_LEGGINGS) && !owns(bot, Items.NETHERITE_LEGGINGS)) {
            gems(bot, "diamentowe spodnie", 7, new int[]{1, 2, 3, 4, 6, 7, 9}, 0, null);
        } else if (!owns(bot, Items.DIAMOND_HELMET) && !owns(bot, Items.NETHERITE_HELMET)) {
            gems(bot, "diamentowy hełm", 5, new int[]{1, 2, 3, 4, 6}, 0, null);
        } else if (!owns(bot, Items.DIAMOND_BOOTS) && !owns(bot, Items.NETHERITE_BOOTS)) {
            gems(bot, "diamentowe buty", 4, new int[]{4, 6, 7, 9}, 0, null);
        } else if (!owns(bot, Items.DIAMOND_AXE) && !owns(bot, Items.NETHERITE_AXE)) {
            gems(bot, "diamentową siekierę", 3, new int[]{1, 2, 4}, 2, new int[]{5, 8});
        } else if (!enchant(bot)) {
            close(bot);
            if (underground(bot)) { climb(bot); return; }
            announce("Mam pełny sprzęt. Możesz włączyć ./aipvp");
            wander(bot);
        }
    }

    private boolean sword(BotController bot) {
        return owns(bot, Items.DIAMOND_SWORD) || owns(bot, Items.NETHERITE_SWORD);
    }

    /** W ekwipunku, na sobie albo w drugiej ręce. */
    private boolean owns(BotController bot, Item item) {
        if (count(bot, s -> s.isOf(item)) > 0 || bot.player.getOffHandStack().isOf(item)) return true;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            if (bot.player.getEquippedStack(slot).isOf(item)) return true;
        }
        return false;
    }

    /** Czy mamy zapas drewna (w deskach); jeśli nie, idziemy je zebrać. */
    private boolean wood(BotController bot, int planks) {
        if (count(bot, PLANK) + 4 * count(bot, LOG) >= planks) return true;
        close(bot);
        if (underground(bot)) { climb(bot); return false; }
        announce("Zbieram drewno na zapas");
        gather(bot, s -> s.isIn(BlockTags.LOGS), false);
        return false;
    }

    private void planks(BotController bot) {
        close(bot);
        craft(bot, new int[]{1}, LOG, null, null);
    }

    private void ingots(BotController bot, String name, Item result, int amount, int[] cells,
                        int sticks, int[] stickCells) {
        if (count(bot, IRON) < amount) { smeltIron(bot, amount); return; }
        if (sticks(bot, sticks)) tableCraft(bot, name, cells, IRON, stickCells, STICK);
    }

    private void gems(BotController bot, String name, int amount, int[] cells, int sticks, int[] stickCells) {
        if (count(bot, DIAMOND) < amount) {
            close(bot);
            // Przed zejściem pod ziemię: zapas drewna na stół i patyki
            if (!underground(bot) && !wood(bot, 24)) return;
            announce("Kopię diamenty (cel: " + name + ")");
            floorY = -54;
            gather(bot, s -> s.isOf(Blocks.DIAMOND_ORE) || s.isOf(Blocks.DEEPSLATE_DIAMOND_ORE), true);
            return;
        }
        if (sticks == 0 || sticks(bot, sticks)) {
            tableCraft(bot, name, cells, DIAMOND, stickCells, stickCells == null ? null : STICK);
        }
    }

    private boolean sticks(BotController bot, int amount) {
        if (count(bot, STICK) >= amount) return true;
        if (!wood(bot, 2)) return false;
        if (count(bot, PLANK) < 2) planks(bot);
        else { close(bot); craft(bot, new int[]{1, 3}, PLANK, null, null); }
        return false;
    }

    /** Dba o stół, stawia go, otwiera i układa przepis. */
    private void tableCraft(BotController bot, String name, int[] cellsA, Predicate<ItemStack> a,
                            int[] cellsB, Predicate<ItemStack> b) {
        if (table != null && Terrain.loaded(bot.world, table)
                && (!bot.world.getBlockState(table).isOf(Blocks.CRAFTING_TABLE)
                || table.getSquaredDistance(bot.player.getBlockPos()) > 32 * 32)) table = null;
        if (table == null && count(bot, TABLE) == 0) {
            if (!wood(bot, 4)) return;
            if (count(bot, PLANK) < 4) planks(bot);
            else { close(bot); craft(bot, new int[]{1, 2, 3, 4}, PLANK, null, null); }
        } else if (table == null) {
            placeTable(bot);
        } else if (openedTable && bot.player.currentScreenHandler instanceof CraftingScreenHandler) {
            announce("Robię: " + name);
            craft(bot, cellsA, a, cellsB, b);
        } else {
            openTable(bot);
        }
    }

    private void smeltIron(BotController bot, int amount) {
        boolean inFurnace = openedFurnace && bot.player.currentScreenHandler instanceof AbstractFurnaceScreenHandler;
        boolean busy = inFurnace && (bot.player.currentScreenHandler.getSlot(0).hasStack()
                || bot.player.currentScreenHandler.getSlot(2).hasStack());
        if (!busy && count(bot, IRON) + count(bot, RAW_IRON) < amount) {
            close(bot);
            announce("Szukam żelaza");
            floorY = 16;
            gather(bot, s -> s.isOf(Blocks.IRON_ORE) || s.isOf(Blocks.DEEPSLATE_IRON_ORE)
                    || s.isOf(Blocks.COAL_ORE) && count(bot, FUEL) < 8, true);
            return;
        }
        if (count(bot, FUEL) < 4 && !busy) {
            if (!wood(bot, 4)) return;
            planks(bot);
            return;
        }
        if (furnace != null && Terrain.loaded(bot.world, furnace)
                && (!bot.world.getBlockState(furnace).isOf(Blocks.FURNACE)
                && !bot.world.getBlockState(furnace).isOf(Blocks.BLAST_FURNACE)
                || furnace.getSquaredDistance(bot.player.getBlockPos()) > 32 * 32)) furnace = null;

        if (furnace == null && count(bot, s -> s.isOf(Items.FURNACE)) == 0) {
            if (count(bot, s -> s.isOf(Items.COBBLESTONE) || s.isOf(Items.COBBLED_DEEPSLATE)) < 8) {
                close(bot);
                announce("Kopię kamień na piec");
                gather(bot, s -> s.isOf(Blocks.STONE) || s.isOf(Blocks.DEEPSLATE), true);
            } else {
                tableCraft(bot, "piec", new int[]{1, 2, 3, 4, 6, 7, 8, 9},
                        s -> s.isOf(Items.COBBLESTONE) || s.isOf(Items.COBBLED_DEEPSLATE), null, null);
            }
        } else if (furnace == null) {
            close(bot);
            furnace = placeBlock(bot, s -> s.isOf(Items.FURNACE));
        } else if (!inFurnace) {
            close(bot);
            if (bot.player.getEyePos().distanceTo(Vec3d.ofCenter(furnace)) > 4) {
                bot.navigator.goTo(bot, furnace, 2, true);
                return;
            }
            Vec3d center = Vec3d.ofCenter(furnace);
            Look.at(bot.player, center, 180f);
            bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                    new BlockHitResult(center, Direction.UP, furnace, false));
            openedFurnace = true;
            wait = 10;
        } else {
            announce("Przetapiam żelazo");
            tendFurnace(bot);
        }
    }

    // ---------- enchanting ----------

    /** Zwraca false, gdy nie ma już czego enchantować. */
    private boolean enchant(BotController bot) {
        if (openedEnchant && bot.player.currentScreenHandler instanceof EnchantmentScreenHandler handler) {
            useTable(bot, handler);
            return true;
        }
        openedEnchant = false;
        int armor = -1;   // slot zbroi na sobie (5-8), jeśli to ją enchantujemy
        int item = find(bot, s -> enchantable(s));
        if (item < 0) {
            for (int slot = 5; slot <= 8; slot++) {
                if (enchantable(bot.player.playerScreenHandler.getSlot(slot).getStack())) { armor = slot; break; }
            }
            if (armor < 0) { enchanting = false; return false; }
        }

        // Stół: zapamiętany, znaleziony w pobliżu (np. w wiosce z biblioteczkami) albo własny
        if (enchantTable != null && Terrain.loaded(bot.world, enchantTable)
                && !bot.world.getBlockState(enchantTable).isOf(Blocks.ENCHANTING_TABLE)) enchantTable = null;
        if (enchantTable == null && bot.world.getTime() >= nextTableScan) {
            nextTableScan = bot.world.getTime() + 100;
            BlockPos o = bot.player.getBlockPos();
            for (BlockPos p : BlockPos.iterate(o.add(-16, -4, -16), o.add(16, 6, 16))) {
                if (bot.world.getBlockState(p).isOf(Blocks.ENCHANTING_TABLE)) { enchantTable = p.toImmutable(); break; }
            }
        }
        if (enchantTable == null) {
            if (count(bot, s -> s.isOf(Items.ENCHANTING_TABLE)) == 0) { makeEnchantingTable(bot); return true; }
        }

        if (count(bot, LAPIS) < 3) {
            enchanting = false; // zbroja może wrócić na czas kopania
            mine(bot, "lapis", -20, s -> s.isOf(Blocks.LAPIS_ORE) || s.isOf(Blocks.DEEPSLATE_LAPIS_ORE));
            return true;
        }
        if (bot.player.experienceLevel < MIN_LEVEL || bot.world.getTime() < enchantRetry) {
            // XP z rud (lapis, diamenty, węgiel)
            enchanting = false;
            announce("Zdobywam poziom do enchantu");
            mine(bot, "XP", -20, s -> s.isOf(Blocks.COAL_ORE) || s.isOf(Blocks.LAPIS_ORE)
                    || s.isOf(Blocks.DEEPSLATE_LAPIS_ORE) || s.isOf(Blocks.REDSTONE_ORE)
                    || s.isOf(Blocks.DEEPSLATE_REDSTONE_ORE) || s.isOf(Blocks.DEEPSLATE_DIAMOND_ORE));
            return true;
        }
        if (enchantTable == null) {
            close(bot);
            enchantTable = placeBlock(bot, s -> s.isOf(Items.ENCHANTING_TABLE));
            return true;
        }
        if (bot.player.getEyePos().distanceTo(Vec3d.ofCenter(enchantTable)) > 4) {
            close(bot);
            bot.navigator.goTo(bot, enchantTable, 2, true);
            return true;
        }
        if (armor >= 0) { // zdejmujemy zbroję; porządkowanie ekwipunku jest wtedy wstrzymane
            close(bot);
            enchanting = true;
            click(bot, armor, 0, SlotActionType.QUICK_MOVE);
            wait = 6;
            return true;
        }
        close(bot);
        enchanting = true;
        Vec3d center = Vec3d.ofCenter(enchantTable);
        Look.at(bot.player, center, 180f);
        bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                new BlockHitResult(center, Direction.UP, enchantTable, false));
        openedEnchant = true;
        enchanted = false;
        wait = 10;
        return true;
    }

    /** Sloty stołu: 0 przedmiot, 1 lapis, 2-28 plecak, 29-37 pasek. */
    private void useTable(BotController bot, EnchantmentScreenHandler handler) {
        if (enchanted) { // zabieramy gotowy przedmiot
            click(bot, 0, 0, SlotActionType.QUICK_MOVE);
            finishEnchant(bot);
            return;
        }
        if (!handler.getSlot(0).hasStack()) {
            int i = find(bot, s -> enchantable(s));
            if (i < 0) { finishEnchant(bot); return; }
            click(bot, i < 9 ? 29 + i : i - 7, 0, SlotActionType.QUICK_MOVE);
            wait = 5;
            return;
        }
        if (!handler.getSlot(1).hasStack()) {
            int i = find(bot, LAPIS);
            if (i < 0) { finishEnchant(bot); return; }
            click(bot, i < 9 ? 29 + i : i - 7, 0, SlotActionType.QUICK_MOVE);
            wait = 10; // oferty przychodzą z serwera
            return;
        }
        for (int option = 2; option >= 0; option--) {
            int needed = handler.enchantmentPower[option];
            if (needed <= 0 || bot.player.experienceLevel < needed
                    || handler.getSlot(1).getStack().getCount() < option + 1) continue;
            bot.interaction.clickButton(handler.syncId, option);
            announce("Enchantuję: " + handler.getSlot(0).getStack().getName().getString());
            enchanted = true;
            wait = 10;
            return;
        }
        enchantRetry = bot.world.getTime() + 1200; // za mało poziomów: wrócimy za minutę
        finishEnchant(bot);
    }

    private void finishEnchant(BotController bot) {
        close(bot);
        enchanting = enchanted = false;
        lastMessage = "";
        wait = 10;
    }

    private static boolean enchantable(ItemStack s) {
        return s.getEnchantments().getSize() == 0 && (s.isOf(Items.DIAMOND_SWORD) || s.isOf(Items.DIAMOND_CHESTPLATE)
                || s.isOf(Items.DIAMOND_LEGGINGS) || s.isOf(Items.DIAMOND_HELMET) || s.isOf(Items.DIAMOND_BOOTS)
                || s.isOf(Items.DIAMOND_PICKAXE) || s.isOf(Items.DIAMOND_AXE));
    }

    /** Stół = książka + 2 diamenty + 4 obsydiany; książka = 3 papiery (z trzciny) + skóra (z krów). */
    private void makeEnchantingTable(BotController bot) {
        if (count(bot, BOOK) == 0) {
            if (count(bot, LEATHER) == 0) {
                close(bot);
                if (underground(bot)) { climb(bot); return; }
                announce("Szukam krów (skóra na książkę)");
                LivingEntity cow = findPrey(bot);
                if (cow != null && cow.getType() == EntityType.COW) hunt(bot, cow);
                else {
                    LivingEntity any = findCow(bot);
                    if (any != null) hunt(bot, any);
                    else wander(bot);
                }
            } else if (count(bot, PAPER) < 3) {
                if (count(bot, CANE) < 3) {
                    close(bot);
                    if (underground(bot)) { climb(bot); return; }
                    announce("Szukam trzciny cukrowej");
                    gather(bot, s -> s.isOf(Blocks.SUGAR_CANE), false);
                } else {
                    tableCraft(bot, "papier", new int[]{1, 2, 3}, CANE, null, null);
                }
            } else {
                close(bot);
                craft(bot, new int[]{1, 2, 3}, PAPER, new int[]{4}, LEATHER);
            }
        } else if (count(bot, DIAMOND) < 2) {
            mine(bot, "diamenty na stół", -54,
                    s -> s.isOf(Blocks.DIAMOND_ORE) || s.isOf(Blocks.DEEPSLATE_DIAMOND_ORE));
        } else if (count(bot, OBSIDIAN) < 4) {
            mine(bot, "obsydian", -54, s -> s.isOf(Blocks.OBSIDIAN));
        } else if (openedTable && bot.player.currentScreenHandler instanceof CraftingScreenHandler
                && bot.player.currentScreenHandler.getCursorStack().isEmpty()) {
            fill(bot, new int[]{2}, BOOK);
            craft(bot, new int[]{4, 6}, DIAMOND, new int[]{5, 7, 8, 9}, OBSIDIAN);
        } else {
            tableCraft(bot, "stół do enchantowania", new int[0], BOOK, null, null);
        }
    }

    private void mine(BotController bot, String what, int level, Predicate<BlockState> ore) {
        close(bot);
        announce("Kopię: " + what);
        floorY = level;
        gather(bot, ore, true);
    }

    private LivingEntity findCow(BotController bot) {
        LivingEntity found = null;
        double top = 48 * 48;
        for (Entity e : bot.world.getEntities()) {
            if (!(e instanceof LivingEntity cow) || cow.getType() != EntityType.COW || !cow.isAlive()
                    || cow.isBaby()) continue;
            double d = bot.player.squaredDistanceTo(cow);
            if (d < top) { top = d; found = cow; }
        }
        return found;
    }

    private int find(BotController bot, Predicate<ItemStack> item) {
        for (int i = 0; i < 36; i++) if (item.test(bot.player.getInventory().getStack(i))) return i;
        return -1;
    }

    /** Sloty pieca: 0 wsad, 1 paliwo, 2 wynik, dalej ekwipunek gracza. */
    private void tendFurnace(BotController bot) {
        var handler = bot.player.currentScreenHandler;
        if (handler.getSlot(2).hasStack()) click(bot, 2, 0, SlotActionType.QUICK_MOVE);
        if (!handler.getSlot(0).hasStack()) {
            if (!move(bot, RAW_IRON, 0)) move(bot, RAW_MEAT, 0); // przy okazji pieczemy mięso
        }
        if (!handler.getSlot(1).hasStack()) move(bot, FUEL, 1);
        wait = 40;
    }

    private boolean move(BotController bot, Predicate<ItemStack> item, int slot) {
        for (int i = 0; i < 36; i++) {
            if (!item.test(bot.player.getInventory().getStack(i))) continue;
            int from = i < 9 ? 30 + i : i - 6;
            click(bot, from, 0, SlotActionType.PICKUP);
            click(bot, slot, 0, SlotActionType.PICKUP);
            click(bot, from, 0, SlotActionType.PICKUP);
            return true;
        }
        return false;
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
                && count(bot, st -> st.contains(DataComponentTypes.FOOD) && !st.isOf(Items.ROTTEN_FLESH)) < (bot.config.progress ? 16 : 4);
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
        BlockPos placed = placeBlock(bot, TABLE);
        if (placed != null) table = placed;
    }

    /** Stawia blok z ekwipunku obok nas; zwraca jego pozycję albo null. */
    private BlockPos placeBlock(BotController bot, Predicate<ItemStack> item) {
        int slot = -1;
        for (int i = 0; i < 36; i++) {
            if (item.test(bot.player.getInventory().getStack(i))) { slot = i; break; }
        }
        if (slot < 0) return null;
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
            wait = 10;
            return spot.toImmutable();
        }
        wander(bot); // brak miejsca, odchodzimy kawałek
        return null;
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
        if ((openedTable || openedFurnace || openedEnchant) && bot.player != null) bot.player.closeHandledScreen();
        openedTable = openedFurnace = openedEnchant = false;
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
                if (digIfMissing && explore(bot)) return; // najpierw jaskinie, potem kopanie
                if (digIfMissing && bot.player.getBlockY() <= floorY) tunnel(bot);
                else if (digIfMissing) digDown(bot);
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

    /** Prosty tunel 1x2 na poziomie rudy; przy wodzie, lawie i dziurach skręca. */
    private void tunnel(BotController bot) {
        if (step != null) {
            if (bot.player.getBlockPos().equals(step) || ++stepTicks > 40) step = null;
            else { bot.navigator.move(bot, Vec3d.ofBottomCenter(step), false); return; }
        }
        BlockPos front = bot.player.getBlockPos().offset(digDir);
        boolean safe = !bot.world.getBlockState(front.down()).isAir();
        for (BlockPos p : new BlockPos[]{front, front.up(), front.down(), front.up(2),
                front.offset(digDir), front.offset(digDir).up()}) {
            if (!bot.world.getBlockState(p).getFluidState().isEmpty()) safe = false;
        }
        if (safe) {
            for (BlockPos p : new BlockPos[]{front.up(), front}) {
                if (Terrain.passable(bot.world, p)) continue;
                if (bot.breaker.tick(bot, p)) return;
                safe = false;
                break;
            }
        }
        if (!safe) { digDir = digDir.rotateYClockwise(); return; }
        step = front;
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
        enchanting = enchanted = false; // zdjęta zbroja wróci na miejsce
        step = null;
        target = null;
        wander = cave = null;
        anchor = null;
        idleTicks = 0;
    }

    @Override
    public void newWorld() {
        skipped.clear();
        visitedCaves.clear();
        table = furnace = enchantTable = target = null;
        relocateTicks = barrenTicks = 0;
        nextCaveScan = 0;
    }
}
